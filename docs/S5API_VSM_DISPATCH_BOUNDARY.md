# VSM / S5API dispatch boundary

Date: 2026-12-04

## Purpose

This note separates three different native structures that share overlapping
numeric offsets in the Windows x64 build:

1. the VSM `SequenceManager` C++ vtable;
2. a VSM `Sequence` interface object's C++ vtable;
3. the inline S5API function-pointer array stored inside a per-sequence owner.

A memory operand such as `CALL [RAX + 0x218]` is not enough to identify which
structure it accesses. The base pointer must be traced first.

All observations below come from static Ghidra analysis of the supplied
Windows binaries. No target code is executed.

## Confirmed per-sequence S5API owner setup

The observed setup path is:

- `VIS_VSM_CreateManager` calls `FUN_180031800`.
- `FUN_180031800` allocates a `0x590`-byte per-sequence owner and calls
  `FUN_180039a80` to construct it.
- `FUN_180039a80` initializes the SequenceManager vtable at the owner base
  and initializes the embedded S5API owner fields.
- `FUN_18003b380(owner, ...)` loads `S5API.dll`. The module handle is stored
  at `owner + 0x238`.
- On successful load, it calls
  `FUN_180086750(owner + 0x150, owner + 0x238)`.
- `FUN_180086750` resolves 28 exports in recovered `GetProcAddress` order
  and writes the resulting function pointers into the inline table beginning
  at `owner + 0x150`. Slot 1 is at `owner + 0x158`; slot 28 is at
  `owner + 0x230`.

The resolver order and offsets are now represented once in
`tools/ghidra/ExportVsmAnalysis.java`. The resolved table-relative offset is
`ownerRelativeOffset - 0x150`; for example, slot 10
(`Func_417eec3e`) is table-relative `+0x50` and owner-relative `+0x1A0`.

## Sequence wrapper allocation is a separate structure

The earlier displacement-only interpretation of `FUN_18003f670` is
withdrawn. Raw x64 disassembly of the complete function shows that it does
**not** copy the 28 resolved S5API function pointers.

`FUN_18003b100` first RTTI-checks its input as a VSM `Sequence`, then calls:

```c
FUN_18003f670(local_res10, param_1, sequencePointer);
```

The first argument is an output pointer. The vftable's Complete Object Locator at `0x18035B720` points to the
MSVC TypeDescriptor name `.?AVClipboard@VSM@VOCALOID@Yamaha@@`, identifying
the class as `Yamaha::VOCALOID::VSM::Clipboard`. `FUN_18003f670` allocates a
`0x2C0`-byte object, sets its vftable pointer to `0x18035B728`, stores the
Sequence pointer at object `+0x08`, stores its third argument at `+0x10`,
and zero-initializes the remainder of the object through `+0x2B8`. In
particular, the qwords at `+0x158..+0x230` are written from a register that
was explicitly cleared to zero at function entry. The function then stores
the new object through its output pointer and returns that output pointer.

`FUN_18003b100` inserts the Clipboard object into its per-sequence collection.
Its cleanup path invokes `FUN_18000E9D0` on 28 repeated member locations:
`+0x20, +0x38, +0x50, ... , +0x2A8`, i.e. a `0x18`-byte stride. The Clipboard class contains 28 repeated 0x18-byte member locations;
the exact C++ member type is not named here. It is not the S5API function
table. Some member addresses happen to equal S5API owner-slot displacements
(e.g. `+0x158`, `+0x170`, `+0x188`), which explains several earlier
false-positive displacement matches.

Accordingly, the writes at `FUN_18003F670` and destructor calls in
`FUN_18003B100` are now classified as Clipboard-object initialization and
cleanup, not S5API pointer initialization or dispatch. This does not
rule out other real accesses to the S5API owner; those still require base
pointer provenance.

## Distinct C++ interface vtables

The VSM exported wrapper `VIS_VSM_WIVSMSequence_startAsyncRendering` first
checks the object RTTI against the Sequence type at `0x1803f9350`, then
dispatches through the first qword of the Sequence object:

```c
(**(code **)(*param_1 + 0x140))(param_1);
```

Likewise, `VIS_VSM_WIVSMSequence_canUndo` performs the same Sequence RTTI
check and dispatches through:

```c
(**(code **)(*param_1 + 0x218))(param_1);
```

Here `*param_1` is the Sequence object's first qword, i.e. its C++ vtable
pointer. These are virtual-interface calls. They are not evidence that
`param_1` is the per-sequence S5API owner, nor that `*param_1` is the
S5API table base.

The SequenceManager has a separate recovered 54-entry vtable at
`0x18035b358`. Its entries also contain methods whose instructions mention
displacements that numerically match the S5API owner offsets. Such hits remain
unclassified until the instruction's base register is proven to be the
S5API owner.

## Public VSM interface wrappers also use the same displacements

The exported VSM interface wrappers perform their own RTTI checks and then
dispatch through the first qword of the supplied interface object. For
example, `VIS_VSM_WIVSMSequence_rendererConcurrency` checks the Sequence RTTI
and calls `(*param_1 + 0x158)`; the adjacent Sequence wrappers use
`+0x160`, `+0x168`, and further offsets for renderer-concurrency and block
rendering properties. These are Sequence C++ vtable entries, not S5API export
slots.

The same pattern occurs in the VSM Clipboard wrappers
(`VIS_VSM_WIVSMClipboard_*`) and MidiTrack/MidiPart wrappers. Their
`CALL [RAX + displacement]` instructions are virtual interface dispatch
after the wrapper has resolved the interface object's vftable. The matching
number in the S5API owner-slot map is incidental.

This gives three independently observed collision sources:

1. the Sequence and SequenceManager C++ vtables;
2. the Clipboard object's own class layout and its repeated members;
3. the MidiTrack object's MIDI-Part vector fields.

A displacement-only search is therefore useful only for collecting leads.
It cannot establish an S5API dispatch path, even when the instruction is an
indirect `CALL`.

## Async partial-render worker and stack-local displacement collisions

The exported `VIS_VSM_WIVSMMidiPart_renderPartiallyAsync` wrapper at
`0x1800247E0` checks the MIDI-part object and retrieves a worker/session
pointer from `*(part + 0x20) + 0x3A0`. If this pointer is non-null, it calls
`FUN_180074880` with the session pointer, local copies of the requested
range/flags, the MIDI-part pointer and the remaining request arguments.

`FUN_180074880` is a separate function beginning at `0x180074880` and
ending at `0x180074A26`. Its observed path:

1. Uses a dynamic-cast/helper path on the MIDI-part's associated object.
2. Resets session flags at `session + 0x40` and `session + 0x41`.
3. Creates a request/work object through `FUN_1800780D0`, passing local
   request state and the session-related context.
4. Uses `FUN_18007D000` to move a shared-ownership handle into
   `session + 0x30`. That helper decrements any previous control-block
   reference count, transfers the pointer and state byte, and clears the
   source pointer. It is a shared-pointer ownership helper, not the renderer
   dispatch function.

`FUN_180074D20` begins at `0x180074D20` and is a distinct worker/callback
function; it is not part of `FUN_180074880`. Its prologue establishes a
stack frame with `RBP = RSP - 0x210` and reserves a further `0x310` bytes.
Consequently, accesses such as `[RBP + 0x158]`, `[RBP + 0x1A0]`,
`[RBP + 0x200]`, and `[RBP + 0x208]` are stack-local state, not S5API
owner fields. It obtains a context-like pointer from `[RSI + 0x10]` and
passes `context + 0x150` to internal helpers
`FUN_180143560`, `FUN_180143760` and `FUN_1801439D0`. These are direct
internal calls; no S5API function-table indirect call is established by
those instructions.

`FUN_1800647F0` establishes its stack frame through the compiler pattern
`MOV RAX,RSP; LEA RBP,[RAX - 0x3D8]` and reserves `0x498) bytes. Its
many accesses at `[RBP + 0x158..0x238]` are local request/descriptor
temporaries. `FUN_180065460` reserves `0x310) bytes directly from RSP;
its many `[RSP + 0x158..0x230]` accesses are also stack workspace, not
owner-relative S5API pointers.

The Ghidra scanner now excludes these two proven stack-address forms from
the broad displacement candidate tables:
- RBP only when the function prologue establishes it from RSP, directly or
  through the compiler's initial RAX copy of RSP;
- RSP only when the displacement lies within a fixed `SUB RSP, immediate`
  frame allocation detected near the function entry.

This is a conservative static filter. Unrecognized stack prologues and
register transformations remain candidates and require manual review.

## Evidence classification

| Evidence | What it establishes | What it does not establish |
|---|---|---|
| `LoadLibraryExW("S5API.dll")` and owner field writes | Per-sequence S5API module load | That a render request calls a particular export |
| `FUN_180086750(owner+0x150, owner+0x238)` | 28 export pointers are resolved into the owner table | That a specific wrapper reaches the table |
| `CALL [RAX + 0x218]` after Sequence RTTI check | Sequence C++ virtual dispatch at that vtable offset | S5API slot 25 call |
| Any register-relative operand matching `+0x158..+0x230` | A numeric displacement collision candidate | The base register is the S5API owner |
| `LEA reg,[owner+0x150]` followed by `CALL [reg+tableOffset]` | A positively traced table-base call, subject to the scanner's register-flow limits | Calls that use unsupported pointer transformations |

The Ghidra report therefore keeps three result classes separate:

- positively traced calls through a LEA-derived S5API table base;
- unclassified call/access candidates that only match a numeric owner offset;
- instructions containing those constants, which are cross-reference hints only.

The positive scanner now covers all 28 resolver slots. It follows only simple
`LEA reg,[owner+0x150]`, table-relative memory-indirect calls, and
`MOV reg,[trackedTable+slot]` followed by `CALL reg`. It does not yet
track every possible direct owner-relative access or arbitrary register
transformations. An empty positive table is therefore a limit of current
coverage, not proof that VSM never calls S5API.

## Relevant export-side work paths

The S5API exports below are confirmed in the resolver table and decompiled
independently inside S5API:

- Slot 6 / `Func_5fd62874` (`owner +0x180`): constructs a
  `0xD00`-byte context, writes its phone-feature descriptor at
  `context +0xD0`, initializes nested context objects, and returns the
  context pointer. This is a concrete descriptor-writer owner, but its
  returned pointer is not yet proven to be the context supplied to slot 10.
- Slot 10 / `Func_417eec3e` (`owner +0x1A0`): converts caller phone-event
  records into internal event and working rows, then invokes
  `FUN_18003ab70` through a descriptor at its own `param_1 +0xD0`.
- Slot 21 / `Func_133d38ab` (`owner +0x1F8`): a second timed-phone
  event-builder entry. Its callsite uses a separate descriptor expression
  `RBX +0x288`; do not assume it shares slot 6's `+0xD0) context.
- Slot 22 / `Func_6b47c126` (`owner +0x200`): creates a large runtime
  context from a render/configuration descriptor and input buffers.
- Slot 25 / `Func_92864e29` (`owner +0x218`): performs a frame/model-side
  processing path and calls internal frame/model helpers.

These exports should not be assumed to form one simple linear pipeline only
because they occupy adjacent or similarly named slots. Their caller-side
pointer handoff and descriptor construction still need to be traced.

## Next proof required

Before replacing the Android render stub with a VSM-compatible S5API call
sequence, the remaining static/dynamic evidence must identify:

1. the exact object pointer passed as the S5API owner at render time;
2. the path from the Sequence render request into the owner or its table;
3. the actual export call and argument registers/stack values;
4. the creation path and field semantics for the phone-event records and
   descriptor used by that call;
5. the relationship between generated features, frame/model state, and the
   spectral output buffers.

The independent `Pcm16WavEncoder` is only a PCM container writer. It does not
supply any of these missing synthesis-stage calls and does not make the
VOCALOID adapter render-ready.


## Focused owner-slot scan results — 2026-12-05

A focused Ghidra scan of the supplied VSM image examined instructions that
use the offsets associated with S5API resolver slot 6 and slot 10:

- slot 6 / `Func_5fd62874`: owner-relative `+0x180`, table-relative `+0x30`;
- slot 10 / `Func_417eec3e`: owner-relative `+0x1A0`, table-relative `+0x50`.

The first focused report recorded 140 offset-based indirect-call candidates
across 58 functions. It found **no call proven through an LEA-derived
`owner + 0x150` table base** at the corresponding `+0x30` or `+0x50`
slot displacement. This is a bounded static result, not proof that no such
call exists: the scanner does not follow arbitrary pointer arithmetic,
complex register transformations, or every memory-indirect call pattern.

Several candidate clusters were resolved as unrelated C++ objects:

- `FUN_1800fb170` reads the begin/end pointers at `param_1 + 0x1A0` and
  `param_1 + 0x1A8` for a 0x10-byte-stride object array. It loads each
  element's vtable and calls element methods at `+0x28`, `+0x30` and
  `+0x38`. The candidate call sites are methods on array elements, not
  S5API slot 10.
- `FUN_18012d380` reads an object vector from `param_1 + 0x438` through
  `+0x440`, then calls `+0x180` on each individual object vtable. The
  receiver is the vector element, not the per-sequence S5API owner.
- `FUN_1801bcf10` retrieves a memory allocator object from
  `param_1 + 0x180` and invokes that allocator's vtable at `+0x18` to
  release allocations.
- `FUN_1801bd0a0` retrieves a Xerces memory manager from
  `param_1 + 0x180`; the decompiled body constructs a
  `BaseRefVectorOf<XMLAttr>` and uses the manager's allocation vtable.
- `FUN_180202e60` likewise uses `param_1 + 0x180` as the Xerces memory
  manager while constructing `BaseRefVectorOf<XMLElementDecl>` and
  related parser tables.
- Other matching offsets appear in exported VSM interface wrappers and
  Xerces DOM/parser helpers. They are virtual dispatch or allocator fields,
  not S5API table calls.

The first report's register-indirect labels were intentionally treated as
candidates because it did not retain the loaded memory operand's base-object
provenance. The follow-up scanner now records that source register and only
labels a call as table-derived when the table base itself was formed from an
`LEA [owner + 0x150]` in the same function. An object-relative offset match
without that provenance remains explicitly unproven.

### Current conclusion

The VSM-to-S5API handoff connecting the return value of
`Func_5fd62874` to the first argument of `Func_417eec3e` is **not yet
established**. The new scan has not produced a positively traced slot-6 or
slot-10 call through the resolved export table. Keep the two descriptor
owners separate in Android and do not activate a shared phone-feature
context based only on matching `+0xD0` subobject offsets.

Evidence: GitHub Actions artifact `VEA-VSM-S5API-owner-slots`, run #3
(`47496952790`), and the follow-up owner-base-aware scan in run #4
(`47497343895`). The original native binaries were analyzed statically;
no VSM or S5API code was executed.


## Correction: previous slot-2 table-call candidate is a Xerces allocator vtable

The earlier broad VSM report listed one apparently positive call through
`owner + 0x150` at `FUN_1801fc0b0 + 0x32A` (image address
`0x1801fc3DA`), where the call instruction is `CALL [RAX + 0x10]`.
Rechecking the exact instructions and the containing function's data flow
shows that this is **not** a call through the resolved S5API export table:

1. `FUN_1801fc0b0` is the Xerces `ReaderMgr` parsing path. Its native
   source file string identifies
   `xercesc/internal/ReaderMgr.cpp`.
2. The function reads `local_a0 = *(param_1 + 0x48)`, which is a memory
   manager object, and calls its vtable to allocate a 0x800-byte buffer.
3. At `0x1801fc3D2` it executes `MOV RAX,[RCX]`, where RCX is that
   memory-manager pointer. At `0x1801fc3DA` it executes
   `CALL [RAX+0x10]` with `EDX=0x800`.
4. The receiver is therefore the allocator's vtable, and the operation is
   the allocator's allocation method. The instruction is unrelated to the
   S5API function pointer at owner +0x160 / table +0x10.

The previous broad report's single row under “Calls through the resolved
S5API function-table base” is withdrawn. This correction is based on the
instruction-level register provenance and the containing function's
allocation data flow, not merely on the function's Xerces-associated name.

Combined with the focused slot-6/slot-10 scan, the current VSM evidence has
**zero positively established calls** to those two S5API exports. This does
not rule out call patterns outside the scanners' bounded register-flow
coverage; it means the current candidates do not establish the required
cross-export handoff.


### Owner identity from the SequenceManager factory and loader

The VSM factory trace now pins down the containing object for the S5API
resolver. `FUN_180031800` allocates a 0x590-byte object, passes it to
`FUN_180039a80`, and stores the returned pointer in the SequenceManager's
per-sequence collection. The recovered SequenceManager vftable is at
`0x18035b358` and has 54 entries; its slot 24 (`+0xC0`) is
`FUN_18003b380`, the S5API loader.

Inside `FUN_18003b380`, the register `RSI` is the SequenceManager object.
The function checks its module-handle field at `RSI + 0x238`, and on the
uninitialized path executes:

```asm
LEA RCX,[RSI + 0x150]
LEA RDX,[RSI + 0x238]
CALL FUN_180086750
```

This is the concrete initialization of the inline S5API export table and
module-handle field on the SequenceManager object. The table base used by
subsequent calls must therefore be derived from that same SequenceManager
instance, not from an arbitrary object whose address happens to be followed
by `+0x150` or `+0x180`.

The SequenceManager vtable scan produced 18 instructions whose numeric
offsets overlap resolved owner slots, but their local data flow does not
make them S5API calls:

- `FUN_18003a1b0` uses the `+0x1A0/+0x1A8` pair as the begin/end storage
  of a 0x10-byte-stride pointer collection while preparing Sequence data.
- `FUN_18003b100` creates and later destroys a Clipboard object whose
  repeated 0x18-byte member locations include `+0x1A0`; its cleanup calls
  member destructors and releases the Clipboard object.
- `FUN_180039f30` calls `+0x1A8` on each object in a separate shared-object
  collection while updating that collection; the receiver is the element's
  own vtable, not the SequenceManager's inline S5API table.

Thus the SequenceManager owner is known and the loader's table setup is
proven, but the two rendering-export callsites are still missing. The next
static search must start from this concrete `RSI` object provenance and
follow only values derived from `RSI + 0x150`, including supported pointer
copies and table-slot loads, rather than treating an arbitrary matching
register displacement as the owner.
