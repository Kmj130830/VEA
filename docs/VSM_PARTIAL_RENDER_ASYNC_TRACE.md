# VSM partial-render async path trace

Date: 2026-12-04

## Scope and evidence

This note follows the exported VSM partial-render wrapper into its async
request setup and a related worker-processing path. The evidence is static
Ghidra/PE disassembly of the supplied Windows x64 `VSM.dll`. No target code
is executed.

The trace deliberately distinguishes the following:
- the VSM async request/session machinery;
- a later worker callback and its local request structures;
- the S5API export table owned by the VSM per-sequence owner.

The first two are visible in this trace. A call from this worker path through
the third structure has not yet been established.

## Wrapper: `VIS_VSM_WIVSMMidiPart_renderPartiallyAsync`

Export address: `0x1800247E0`.

The wrapper checks `param_1` and `param_7`. If the last argument is null,
it writes status value `2` to `part + 0x18`. Otherwise it loads a related
object pointer from `part + 0x20`. If that pointer is null, it writes
`0x40` to `part + 0x18` and returns.

When the related object has a non-null pointer at `+0x3A0`, the wrapper
calls:

```c
FUN_180074880(
    *(longlong *)(relatedObject + 0x3A0),
    &localStart,
    &localEnd,
    &localFlag,
    part,
    &param_5,
    &param_6,
    param_7
);
```

The values are copied to stack locals before the call. The object at
`relatedObject + 0x3A0` is the first argument to the async setup function;
the decompilation does not identify it as the S5API per-sequence owner.

## Public RendererObserver API (separate callback surface)

The exported observer API is a distinct VSM object lifecycle. Static
disassembly of the exported wrappers shows:

- `VIS_VSM_RendererObserver_create` at `0x180030330` allocates
  `0x38` bytes, installs the vftable pointer `0x18035A5C0`, and zeros
  the following 0x30-byte context area.
- `VIS_VSM_RendererObserver_setContext` at `0x1800303B0` copies exactly
  0x30 bytes from its second argument to observer-relative `+0x08`.
  The six qwords/three 16-byte chunks are opaque callback context; their
  individual meanings have not been recovered.
- `VIS_VSM_RendererObserver_destroy` checks the supplied object against
  the `IRendererObserver` runtime type and then calls its deleting
  destructor through vtable offset `+0x28`.
- `VIS_VSM_WIVSMSequence_addRendererObserver` checks both the sequence
  interface and `IRendererObserver`, then dispatches the sequence vtable
  slot `+0x1C8` with the observer pointer.
- `removeRendererObserver` dispatches sequence slot `+0x1D0`;
  `canInvokeRendererObservers` dispatches `+0x1D8`;
  `invokeRendererObservers` dispatches `+0x1E0`.

This establishes a public VSM observer registration/context/invocation
surface. It is a separate API from the partial-render seventh argument:
the latter is passed to `FUN_180074A30` as a pointer to a
`std::function` wrapper, and that wrapper's own `+0x38` field stores
its callable implementation pointer. No evidence currently identifies
that callback wrapper as an `IRendererObserver` object.

The VSM module also contains RTTI names `IRendererObserver` and
`ConcreteRendererObserver`, plus a decorated
`Renderer::renderPartiallyAsync` callable signature containing a
`std::function` callback type. These names show that several callback
abstractions coexist in the module; they must not be collapsed into one
interface based only on the word "callback."

## Sequence partial-render session lifetime

The exported sequence methods provide a separate lifecycle around the partial
renderer context:

- `VIS_VSM_WIVSMSequence_createPartialRenderer` at `0x18002F800`
  checks the concrete sequence RTTI and allocates a 0x60-byte object only
  when sequence +0x3A0 is null. Its first qword points to sequence +0x1E8;
  the constructor clears the following state/shared-pointer fields, stores
  the new object at sequence +0x3A0, and calls `FUN_180077C40`. The result
  is stored as a status at sequence +0x10; a zero result is reported as
  successful creation.
- `VIS_VSM_WIVSMSequence_destroyPartialRenderer` at `0x18002F900`
  sets a close/cancel flag at partial-render object +0x40, calls
  `FUN_180150EB0(object + 0x30, 1)`, clears object +0x20, releases the
  shared-pointer fields at +0x28 and +0x18, clears +0x10/+0x18, removes
  sequence +0x3A0, and releases/frees the 0x60-byte object through
  `FUN_180074580`.

This confirms that the sequence API owns a distinct partial-render session
object with explicit create/stop/destroy behavior. The exported MIDI-part
wrapper also follows a related-object pointer and reads +0x3A0 before calling
`FUN_180074880`; this matching field use makes the session lifecycle a
relevant trace target, but the current static evidence does not yet prove
that the wrapper's related object is the exact sequence object passed to
the create/destroy exports. That pointer identity remains open.

## Async setup: `FUN_180074880`

Function range from disassembly: `0x180074880..0x180074A26`.
The next function begins at `0x180074A30`; `FUN_180074D20` is another
separate function and is not part of this body.

Observed actions:

1. It saves the first argument in `RSI` (the session/worker pointer.
2. It checks an associated object from a stack argument using
   `FUN_1802C0234`, a type/cast helper, and returns through cleanup when the
   result is null.
3. It calls `FUN_180150EB0` with `session + 0x30`, then clears bytes at
   `session + 0x41` and `session + 0x40`.
4. It follows an interface pointer from the checked object and calls its
   first virtual method to obtain a status-like value. The result is compared
   with `2`; the underlying interface type is not resolved here.
5. It calls `FUN_1801294D0` with the checked object and a local request
   record.
6. It builds a further object/handle through `FUN_1800780D0`. That helper
   allocates `0x120` bytes, initializes an object whose vftable pointer is
   `0x18035E638`, copies the supplied scalar/pointer request fields, and
   returns an owning handle in the caller-provided output pair. The class
   name and full semantic role of this object remain unresolved.
7. It invokes `FUN_18007D000` with destination `session + 0x30` and the
   temporary owning-handle pair. The helper releases the old shared control
   block when required, moves the pointer and state byte into the destination,
   and clears the source pointer. Thus this call is shared-ownership transfer,
   not the actual renderer or S5API function dispatch.

The setup function also inspects the resulting handle and a state byte at
`session + 0x38`, and returns a boolean-like result. The exact async
scheduler/thread boundary still needs to be traced through the object created
by `FUN_1800780D0` and its vtable.

## Recovered async task-state RTTI and vftable

A focused Ghidra pass against the same supplied Windows x64 VSM.dll recovered
the complete-object locator for the vftable installed by FUN_1800780D0.
The RTTI TypeDescriptor name is:

```
.?AV?$_Task_async_state@X@std@@
```

This is MSVC's `std::_Task_async_state<void>` implementation type. The
complete-object offset is zero. The bounded vftable scan recovered these
executable entries before the first non-executable pointer:

| Slot | Offset | Target |
|---:|---:|---|
| 0 | +0x00 | FUN_1800794C0 |
| 1 | +0x08 | FUN_1800791B0 |
| 2 | +0x10 | FUN_180079060 |
| 3 | +0x18 | FUN_180078320 |
| 4 | +0x20 | _guard_check_icall |
| 5 | +0x28 | FUN_1800782E0 |

The recovered method bodies show task-state synchronization and lifetime
handling. In particular, FUN_180079060 locks a mutex-like field, checks an
exception state, waits on a condition variable while the completion field at
+0xBC remains zero, and returns a result subobject at +0x0C. Its code also
contains an indirect virtual call at vtable displacement +0x20; the Ghidra
target is the CFG guard helper, so the actual guarded callable target is not
resolved by this vftable listing alone. FUN_1800782E0 sets completion-related
state and either broadcasts the condition variable at +0x70 or registers
state for thread-exit completion. These observations support an asynchronous
task-state interpretation; they do not identify the rendering callable.

The task vftable is referenced in FUN_180077DB0, FUN_180077F40,
FUN_18007E930, FUN_18007EAC0 and FUN_1800780D0. The constructor/factory
FUN_1800780D0 is called from FUN_180074880. The latter is called by
VIS_VSM_WIVSMMidiPart_renderPartiallyAsync, and also has direct callsites in
FUN_18011ED50 and FUN_180129130.

The candidate worker links remain separate:
- FUN_180074D20 is directly called by FUN_1800647F0 and FUN_180081310.
- FUN_1800647F0 is directly called by FUN_18007A170.
- No direct call/xref in this pass proves that the task object created in
  FUN_180074880 stores either of those worker routines as its callable.

The detailed bounded vftable and method decompilation is retained in the
workflow artifact `VSM_ASYNC_REQUEST_VTABLE.md`. This is static evidence
only; no VSM code was executed.

## Recovered task-state callable construction sites

The expanded Ghidra report identifies four distinct callable adapters that
are embedded in MSVC task-state objects by separate helper functions:

| Task-state constructor | Captured callable type | Callable vftable |
|---|---|---:|
| `FUN_180077DB0` | `Renderer::start(MidiPart const&)::lambda_1` | `0x18035E540` |
| `FUN_180077F40` | `Renderer::start(MidiPart const&)::lambda_2` | `0x18035E888` |
| `FUN_18007E930` | `RendererManager::addRequest(...)::lambda_1` | `0x18035EA00` |
| `FUN_18007EAC0` | `RendererManager::startAsyncRendering()::lambda_1` | `0x18035EA38` |

The constructor instructions show the common task-object layout for these
sites: the callable adapter vftable is written at task-relative `+0xD0`,
the captured pointer at `+0xD8`, and the task's callable-subobject pointer
at `+0x108` points back to the adapter object. This is concrete evidence
that the task-state object owns a callable adapter and capture; it is not a
plain parameter-only request record.

These four sites are separate call paths with separate captured lambda
types. In particular, their existence does not yet prove that any one of
them is the callable supplied by the `FUN_180074880` partial-render setup.
That function calls the generic task factory `FUN_1800780D0`, which
constructs the task through `FUN_180079670` using a local argument record.
The factory's callable-construction path therefore remains a separate
trace target.

A new static pass dumps the RTTI and executable slots of all four callable
adapter vftables and decompiles their recovered methods. The complete
results are in the workflow artifact `VSM_ASYNC_REQUEST_VTABLE.md`.
No callable is assigned to the partial-render worker path until its
invocation body and capture dataflow are recovered.

## Concrete partial-render callable and callback edge

The partial-render async factory path is now resolved one level beyond the
generic task-state type. The important distinction is that the task-state
created by `FUN_1800780D0` does **not** use the four unrelated
`Renderer::start` / `RendererManager` lambda adapters listed above.
It constructs its own callable adapter through `FUN_180079670`.

### Callable construction: `FUN_180079670`

The callsite in `FUN_1800780D0` passes its local 0x50-byte request record
to `FUN_180079670`. The constructor:

1. Calls the task base initializer `FUN_180078570`.
2. Installs the task base vftable at the task object.
3. Allocates a 0x58-byte callable adapter and installs vftable
   `0x18035E600`.
4. Copies fields from the request record into the adapter:
   source `+0x00 -> adapter +0x08` (byte),
   `+0x08 -> +0x10` (float64),
   `+0x10 -> +0x18` (uint32),
   `+0x18 -> +0x20` and `+0x20 -> +0x28` (pointers),
   `+0x28 -> +0x30` (byte),
   `+0x30 -> +0x38` and `+0x38 -> +0x40` (uint32),
   and the 16-byte block at source `+0x40` to adapter `+0x48`.
5. Clears the two transferred source pointer fields and stores the allocated
   adapter pointer in the callable-subobject field of the task state.

The adapter vftable is at `0x18035E600`; its complete-object locator is
at `0x180380890`. The executable entries are:

| Slot | Offset | Target |
|---:|---:|---|
| 0 | +0x00 | `FUN_18007A150` |
| 1 | +0x08 | `FUN_18000DFD0` |
| 2 | +0x10 | `FUN_18007A0E0` |
| 3 | +0x18 | `FUN_18007A0D0` |
| 4 | +0x20 | `FUN_18007A050` |
| 5 | +0x28 | `FUN_180079220` |

The task-state method `FUN_180079060` is a wait/completion path, not
the callable invocation body. It checks the task state through
`FUN_180073A80`, waits while the completion field remains unset, performs
the task-state synchronization/notification path and returns its result
subobject. Its disassembly does not directly call `FUN_18007A0E0`.

### Stored-callable invocation body: `FUN_180079810`

`FUN_180079810` loads the stored callable pointer from task-relative
`+0x108`), dereferences the callable object's vftable and calls slot
`+0x10`). For the adapter installed by `FUN_180079670`, that slot resolves
to `FUN_18007A0E0`), which unpacks the captured request fields and directly
calls `FUN_180074A30`.

The thunk `FUN_18007AAE0` loads a task pointer from its closure-relative
`+0x08` and tail-calls `FUN_180079810`. Its vftable at
`0x18035E698) is directly installed by `FUN_18007A320) while preparing
the PPL task procedure; the table's `+0x10`) slot is
`FUN_18007AAE0`. This is no longer just a nearby candidate vftable.

### PPL task-handle dispatch back to the exact partial-render task

The exact task-state pointer identity is visible from factory construction
through the scheduled work item and into the stored callable:

1. `FUN_1800780D0` allocates the 0x120-byte MSVC
   `std::_Task_async_state<void>` object. It stores the partial-render
   callable adapter at task-relative `+0x108`), then calls
   `FUN_180072FF0` to obtain the shared Concurrency continuation-context
   state.
2. `FUN_1800780D0` initializes the third qword of the 3-qword state passed
   to `FUN_180079730` as zero (`local_d8 = 0`). The first two qwords
   retain the shared context pointer/control block returned by
   `FUN_180072FF0`.
3. `FUN_180079730` forwards that state to `FUN_180079D70`.
   `FUN_180079D70` passes the same three qwords through
   `FUN_180078620` and `FUN_180079F90`) into
   `FUN_1800737E0`. The base initializer stores the first two qwords
   at task-implementation `+0x120/+0x128`), and stores the third qword at
   `+0x130`). For this `renderPartiallyAsync` instance, that third qword
   is the explicitly initialized zero, so task-implementation `+0x130`
   is null.
4. `FUN_180079D70` constructs the PPL
   `_PPLTaskHandle<unsigned char, _InitialTaskHandle<...>>` object with
   vftable `0x18035E4F8`). It stores the shared task-implementation pair
   in handle `+0x08/+0x10`), and stores the original 0x120-byte async
   task-state pointer in handle `+0x18`).
5. `FUN_180073C20` receives the task-implementation object and the PPL
   handle. It checks task-implementation `+0x130`; because this field
   is null for this instance, it takes the fallback branch and calls
   `FUN_180072F30(&local, FUN_180073420, handle)`.
6. `FUN_180072F30` allocates a 0x28-byte
   `_Threadpool_chore` record, stores `FUN_180072EF0` as its trampoline,
   stores `FUN_180073420` as the chore callback and the PPL handle as
   its callback context, then calls the imported
   `Concurrency::details::_Schedule_chore`. A nonzero return triggers
   cleanup and a scheduling exception; the normal path returns after
   registration.
7. The runtime trampoline `FUN_180072EF0` invokes the stored callback
   with the stored context, then releases and frees the chore record.
   `FUN_180073420(handle)` invokes handle vtable slot `+0x08`
   (`FUN_18007A320`) followed by slot `+0x00`
   (`FUN_18007A8D0`).
8. `FUN_18007A320` checks the task state with `FUN_18007AA40`.
   For the ready task, it captures handle `+0x18`) — the original async
   task-state pointer — in the `TaskProcHandle` closure, wraps the
   closure with `FUN_1800741C0`), and invokes its function object through
   vtable slot `+0x10`).
9. The closure implementation's invoke slot resolves to
   `FUN_18007AAE0`), which extracts the captured original task pointer
   and tail-calls `FUN_180079810`). That wrapper loads task
   `+0x108`), invokes the partial-render adapter `FUN_18007A0E0`),
   and the adapter directly calls `FUN_180074A30`).

The per-instance call chain is therefore:

```text
VIS_VSM_WIVSMMidiPart_renderPartiallyAsync
  -> FUN_180074880
  -> FUN_1800780D0
       task state +0x108 = partial-render callable adapter
       continuation state third qword = 0
  -> FUN_180079730
  -> FUN_180079D70
       PPL handle +0x18 = original task-state pointer
  -> FUN_180073C20
       task implementation +0x130 == 0
  -> FUN_180072F30
       Concurrency::details::_Schedule_chore
       callback = FUN_180073420, context = PPL handle
  -> FUN_180072EF0
  -> FUN_180073420
  -> PPL handle vtable +0x08 = FUN_18007A320
  -> FUN_1800741C0 (wrap TaskProcHandle closure)
  -> std::function invoke slot +0x10
  -> FUN_18007AAE0
  -> FUN_180079810 (loads original task +0x108)
  -> FUN_18007A0E0
  -> FUN_180074A30
  -> callback std::function invoke
```

This closes the task-instance identity and the Windows Concurrency
registration path down to the VSM partial-render callback. The
`FUN_180073C20` non-null scheduler-object virtual-call branch remains a
separate generic path used when task-implementation `+0x130` is supplied;
it is **not** the branch taken by this particular task, whose
`+0x130` value is zero.

### Captured callback arguments and owned render context

The adapter's call setup at `FUN_18007A0E0` also fixes the native argument
placement for `FUN_180074A30`. The callback receives:

| Callback argument | Adapter source | Observed use |
|---|---|---|
| arg 1 (RCX) | address of the 16-byte block copied from request source `+0x40` to adapter `+0x48` | qword 0 is the partial-render session object; qword 1 is the caller-supplied seventh argument to the exported MIDI-part wrapper |
| arg 2 (RDX) | request source `+0x40` dword copied to adapter `+0x40` | frame-range start; saved as the start index |
| arg 3 (R8D) | request source `+0x38` dword copied to adapter `+0x38` | frame count; non-positive values exit early |
| arg 4 (R9B) | request source `+0x30` byte copied to adapter `+0x30` | mode/control byte forwarded into frame preparation |
| arg 5 (stack) | address of the two-pointer shared-ownership pair copied from the return value of `FUN_1801294D0` | shared ownership of the 0xD90-byte per-render context; callback uses its object pointer and releases the control block |
| arg 6 (stack) | request source `+0x10` dword copied to adapter `+0x18` | forwarded as a scalar to the callback/service path |
| arg 7 (stack) | request source `+0x08` float64 copied to adapter `+0x10` | forwarded as a floating-point value to the callback/service path |

The register/stack mapping above is directly visible in the adapter's
argument setup and the callback's entry loads. It deliberately retains
opaque source offsets rather than assigning vendor semantic names to the
last two scalar controls.

The callback distinguishes these object roles:

1. The shared object from arg 5 is the 0xD90-byte render context created by
   `FUN_1801294D0`. The setup call passes that function's returned
   two-qword shared-pointer pair through `FUN_1800780D0`; the task adapter
   retains it at adapter `+0x20/+0x28`, and `FUN_18007A0E0` passes the
   pair's address as callback arg 5. The callback writes callback arg 6's
   low byte to render-context `+0x7D`, sets render-context flag
   `+0x618`, iterates the collection at `+0x438/+0x440`), and later
   releases the shared ownership.
2. The first qword in arg 1 points to the partial-render session object.
   The callback reads its descriptor pointer at `+0x48`, checks its state
   byte at `+0x40`, and sets its completion byte at `+0x41`.
3. The second qword in arg 1 is the caller-supplied seventh argument to
   `VIS_VSM_WIVSMMidiPart_renderPartiallyAsync`. It points directly to the
   callback `std::function` wrapper. The callback reads the callable
   implementation pointer from wrapper-relative `+0x38` and dispatches
   the implementation's vtable slot `+0x10`. The wrapper is the callback
   object, not an outer service owner with an inner interface.

These roles explain why the callback touches several objects; the offsets
belong to different owners and must not be combined into one structure.
The concrete class identity for the partial-render session remains
unresolved. The callback wrapper's layout and invocation ABI match the VAE
`AudioEngine + 0x2918` function object, although the host's actual pointer
handoff remains unproven.

`FUN_1801294D0` allocates a 0xD90-byte context, installs its vftable and
initializes nested frame/model subobjects. It retains the selected source
object at root-relative `+0x7A8` and stores the selected source subobject
pointer at root `+0x38`. It builds the event/frame collection later
consumed through root `+0x438/+0x440`). At function exit it writes the
object pointer and control-block pointer to its shared-pointer output pair
and returns the address of that pair. The caller at `FUN_180074880`
passes this returned pair into `FUN_1800780D0`, establishing its exact
ownership path into callback arg 5.

### VSM-to-VAE callback ABI bridge

The supplied VAE module contains a matching concrete callback implementation.
Its export `VAEPartialRendererCallback` returns the address
`AudioEngine + 0x2918`). That member is a 0x40-byte MSVC
`std::function` object whose implementation pointer is at function-object
offset `+0x38`).

The VAE RTTI names the active implementation as
`std::_Func_impl_no_alloc` for:

```cpp
void(const unsigned int&, const double&, const unsigned __int64&, float*, float*)
```

The VSM decorated callback type has the same five-parameter signature.
This is corroborated by the actual dispatch sequence in
`FUN_180074A30`: it reads the callback wrapper pointer from the second
qword of callback arg 1, loads the implementation pointer from wrapper
`+0x38`), reads the implementation vftable, and invokes slot `+0x10`).

In VAE, the matching implementation vftable is at `0x180085320`), and
its slot `+0x10`) resolves to `FUN_1800650C0`. That adapter unwraps the
two stack-passed pointer values and tail-calls `FUN_1800630B0` with the
captured AudioEngine pointer. The RTTI, calling signature, wrapper offset,
and vtable slot therefore match across the supplied VSM and VAE modules.

The VAE side has a second concrete callsite: export
`VAESetGuideSound` calls the same internal getter target
`0x180067650`, loads the resulting function object's implementation
pointer at `+0x38`), and invokes vtable slot `+0x10`). This proves the
same callback object is actively used by VAE's guide-sound setter and is
connected to the VAE guide-sound record collection. It is not merely an
unreferenced exported accessor.

This closes the **module-level callback ABI boundary**: VSM's
`renderPartiallyAsync` callback object layout and call contract match the
callback object exposed by VAE. It does not yet prove the application host
actually passes the pointer returned by `VAEPartialRendererCallback` as
the seventh argument to `VIS_VSM_WIVSMMidiPart_renderPartiallyAsync`.
That host callsite remains a distinct evidence target.

VAE's concrete callback body then allocates a 0x48-byte record, copies two
separate `count * 4`-byte float buffers into owned storage, adds time/range
metadata, and appends the record to an AudioEngine-owned pointer vector
around `+0x29A8/+0x29B0/+0x29B8`). The observed buffer count and 32-bit
element width are established; channel meaning, sample units, sample rate,
and final PCM interpretation are not. The detailed VAE-side evidence and
disassembly targets are recorded in
`docs/VAE_PARTIAL_RENDER_CALLBACK_TRACE.md`.

### Output-vector contract and two-plane aliasing

The two request-preparation branches now have a separate output-buffer
trace in `docs/VSM_PARTIAL_RENDER_OUTPUT_BUFFERS.md`. Both return a
three-qword `std::vector<float>`-shaped descriptor. Before invoking the
callback `std::function`, `FUN_180074A30` computes the element count as
`(end - begin) / 4`, then assigns both callback float-pointer arguments
from the same vector begin pointer:

```cpp
planeA = vector.begin;
planeB = vector.begin;
elementCount = (vector.end - vector.begin) / sizeof(float);
```

Thus the VSM callsite passes `planeA == planeB`. VAE later copies that
same source sequence into two separately owned float arrays. This is not
evidence of independent left/right channels or final stereo PCM.

For the 44.1 kHz path, `FUN_18006A0D0` builds its float vector from
256-sample blocks returned by a VSM voice-engine vtable `+0x78`), with
16-bit sample values converted to float using `sample / 32767.0f`.
That branch is not yet mapped to the active Megpoid S5API forward graph.
The alternate `FUN_18008CC10` returns the same vector-shaped result, but
its sample-population helpers and model relationship remain under analysis.

### Separate S5Renderer region-render worker path

A separate worker path has now been traced from
`FUN_180081310` through `FUN_180082380` into
`S5Renderer::renderAsyncRegion` (`FUN_18009E3C0` /
`FUN_18009FEF0`). It prepares a descriptor with `FUN_180074D20),
constructs its own render context with `FUN_1801294D0), sets root flag
`+0x618), and invokes the region coordinator twice with distinct local
range records. The coordinator resolves voice/runtime/model state and calls
the region renderer, which streams 32 kHz float blocks to 44.1 kHz mono
PCM16.

This is **not** asserted to be the same async task or callback object as the
exported `renderPartiallyAsync` path documented above. It is a separate
region-render worker chain that shares VSM render-context construction and
some downstream render services. Its descriptor, captured array inputs and
the connection to active Megpoid S5API weights remain unresolved. See
`docs/VSM_REGION_RENDER_WORKER_TRACE.md` and the region callback section
in `docs/VSM_PARTIAL_RENDER_OUTPUT_BUFFERS.md` for the separate evidence.

### What the callback itself does

The callback body at `FUN_180074A30` first checks the shared render-context
pointer from arg 5 and a positive frame-count argument. It writes callback
arg 6's low byte into render-context `+0x7D`, sets a flag at render-context
`+0x618`, and walks a 16-byte-stride collection at root-relative
`+0x438/+0x440`. The collection entries are invoked through their own
virtual methods at `+0x48`; a second `+0x58` call is used in the
range-adjustment branch.

The callback then selects between two request-preparation paths:
- when the render-context control byte at `+0x7D` is zero and the referenced
  descriptor pointer at `+0x48` is present, it calls
  `FUN_18006A0D0`;
- when that control byte is nonzero, it calls
  `FUN_18008CC10`.

After preparing the local descriptor/owned pointer triple, the callback
loads the second qword from callback arg 1. That pointer addresses the
callback `std::function` wrapper. It reads the implementation pointer at
wrapper-relative `+0x38`, dereferences the implementation vftable and
invokes slot `+0x10`. The callback then atomically sets the session
completion/active byte at `+0x41` and releases its retained shared state.

These are observed control-flow and pointer operations. The semantic names
of the two request builders and the collection interface remain unresolved.
The callback wrapper layout and invoke sequence now match the VAE
`setupGuideSound` function object. The host's actual assignment of the VAE
getter result to the exported VSM wrapper's seventh argument is still not
proven. This trace also does **not** prove a call through the S5API
per-sequence 28-slot function table or prove that the callback directly
enters the AI Megpoid `FUN_1800C7AD0` spectral renderer.

The expanded Ghidra pass now reports the adapter vftable and decompiles
`FUN_180079670`, `FUN_180079060`, `FUN_18007A0E0`,
`FUN_180074A30`, both request-preparation branches and the downstream
helper candidates. Its report is retained as `VSM_ASYNC_REQUEST_VTABLE.md`
in the Editor analysis artifact.

## Related callback: `FUN_1800647F0`

This is a distinct large worker function. Its entry sequence is:

```asm
mov  rax, rsp
push rbp
...
lea  rbp, [rax - 0x3d8]
sub  rsp, 0x498
```

It first calls `FUN_180074D20` at `0x180064830`, passing the object stored
at `[worker + 0x00]` and a pointer to a local record at `RBP + 0x70`.
It then examines local status fields and performs additional request and
buffer preparation. It calls `FUN_180065460` at two separate call sites,
including `0x180064B85` and `0x180064F4D`, passing the worker/context and
addresses of local input/output records.

The current evidence does not yet prove that `FUN_1800647F0` is invoked by
the particular `FUN_1800780D0` object created by the exported
`renderPartiallyAsync` wrapper. Treat them as a related VSM worker path
until the vtable/callback edge is recovered.

## Worker callback: `FUN_180074D20`

Function start: `0x180074D20`.

The function establishes a stack frame with
`RBP = RSP - 0x210`, then reserves a further `0x310` bytes. It stores a
stack cookie at `RBP + 0x208`. Consequently, its matching operands at
`RBP + 0x158`, `+0x160`, `+0x180`, `+0x1A0`, `+0x200`, and
`+0x208` are stack-local request/temporary fields, not S5API owner slots.

It retains its first argument in `RSI`, reads a context-like pointer from
`[RSI + 0x10]`, and accesses a collection through `[RSI + 0x20]`. The
collection's begin/end pointers are read from offsets `+0x438` and
`+0x440`; the element stride is 16 bytes. Elements are checked and invoked
through their own virtual interfaces.

For a state-selected branch it passes `context + 0x150` to direct internal
helpers `FUN_180143560` or `FUN_180143760`; another path calls
`FUN_1801439D0` on that subobject. The instructions are direct calls to
known internal addresses, not an indirect call through the S5API 28-entry
function table. The data type at `context + 0x150` remains unresolved.

## Buffer/service processing: `FUN_180065460`

The function reserves `0x310` bytes with `SUB RSP, 0x310`. Its many
accesses at `[RSP + 0x158..0x230]` are therefore local workspace and are
not S5API owner-relative references.

A service/interface object is obtained through an indirect virtual call at
`0x180065CD8` (vtable displacement `+0xB8`). The returned object is then
used through virtual methods at displacements `+0x20`, `+0x30`,
`+0x10`, `+0x38`, `+0x40`, and later `+0x58`. The code builds a
descriptor-like structure in local memory and passes it to those methods.

The function iterates over records with a 64-byte stride. For each record it
copies several 32-bit fields, derives a count from a pair of pointers using
a 4-byte element stride, copies a 64-bit value at record offset `+0x28`,
and invokes the interface's `+0x40` method with the converted descriptor.
It also makes a separate `+0x38` call with a computed record count and
constant `0xC0F`.

This is evidence of a VSM service/buffer handoff and record conversion. It
does **not** by itself establish that the records are final audio samples,
that the `+0x38/+0x40` methods are PCM writers, or that this function
performs the Megpoid neural inference stage.

## S5API dispatch conclusion

This trace has not recovered a call of the form:

- a base register proven to be the per-sequence S5API owner, followed by
  `CALL [owner + 0x158..0x230]`; or
- a table-base register proven to be `owner + 0x150`, followed by a
  call through one of the 28 table-relative slots.

The `+0x150` access in `FUN_180074D20` is passed to internal helper
functions; the `+0x158..0x230` references in `FUN_180074D20`,
`FUN_1800647F0`, and `FUN_180065460` are stack locals. Similar numeric
collisions in C++ vtables, Clipboard members and MidiTrack vector fields
are documented in `S5API_VSM_DISPATCH_BOUNDARY.md`.

## Updated next evidence targets

The Windows Concurrency execution path for this partial-render task is
now statically connected to `FUN_180074A30`. The task implementation's
`+0x130`) field is zero for this instance, and
`FUN_180073C20` therefore uses the
`Concurrency::details::_Schedule_chore` fallback. The exact PPL handle
then runs the stored async-state callable and enters the VSM callback.

1. Decompile both callback request builders `FUN_18006A0D0` and
   `FUN_18008CC10`. Recover their three-pointer result ownership,
   descriptor contents, data lengths and which pointers become the two
   float-array arguments passed to the callback `std::function`.
2. Trace the callback buffers on the VAE side. VAE's guide-sound callback
   stores two owned float buffers in a 0x48-byte record, but the direct
   vector access scan so far found insertion, timing updates, relocation
   and cleanup — not the sample-buffer consumer.
3. Find the application-host callsite that passes the pointer returned by
   `VAEPartialRendererCallback` to the VSM export's seventh argument.
   The VSM/VAE callback ABI match is established at module level; the
   host pointer assignment itself remains unproven.
4. Follow the request buffers and their frame metadata into the S5API
   per-sequence owner and the active AI Megpoid model input. Do not assume
   the two float buffers are final PCM or left/right channels.
5. Only after the model-frame handoff is recovered, establish final audio
   buffer format, sample-rate conversion and WAV/PCM export semantics.

The Android adapter must continue to reject incomplete renderer inputs and
must not label the independently implemented WAV capture writer as a
working voice-render backend until the callback-to-model and audio-output
boundaries are validated.
