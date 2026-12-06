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

1. It saves the first argument in `RSI` (the session/worker pointer`.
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
`0x180065CD8` (vtable displacement `+0xB8``. The returned object is then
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

The RTTI/vftable identity at `0x18035E638` is now recovered as
`std::_Task_async_state<void>`. Its six executable vftable entries and
task-state synchronization methods are documented above. The remaining
callback edge is not yet proven.

1. Trace the callable/function object passed through the task-state
   construction helpers and determine which target is invoked through the
   guarded indirect-call slot at vtable displacement `+0x20`.
2. Establish whether that callable reaches `FUN_180074D20`,
   `FUN_1800647F0`, another worker, or an independent scheduler.
3. Recover the class/interface returned by the `+0xB8` call in
   `FUN_180065460`, including the contracts for
   `+0x20/+0x30/+0x10/+0x38/+0x40/+0x58`.
4. Trace the handoff from VSM phone/event records and per-frame control
   buffers into the S5API frame/model entry points; only after that identify
   the final VSM audio-buffer format and export boundary.

Until those edges and input-buffer contracts are recovered, the Android
adapter must not fabricate the missing callback or label the independently
implemented PCM16 WAV writer as a working voice-render backend.
