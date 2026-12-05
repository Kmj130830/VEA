# VSM SequenceManager owner-pointer flow

Date: 2026-12-05

## Question

Does the concrete VSM SequenceManager instance that owns the resolved
S5API function table pass its own pointer, or a pointer derived from its
embedded S5API table, into a call to slot 6
(`Func_5fd62874`) or slot 10 (`Func_417eec3e`)?

The scan starts from the 54 recovered entries in the SequenceManager
vtable at `0x18035b358`, with Windows x64 `RCX` initialized to the
SequenceManager `this` pointer. It also seeds the known table loader
`FUN_18003b380`.

## Result

The Ghidra run resolved all 54 vtable entries and followed owner-derived
arguments through direct calls:

| Measure | Result |
|---|---:|
| SequenceManager vtable entries enumerated | 54 / 54 |
| Owner-carrying function states | 102 |
| Distinct functions reached | 88 |
| Direct-call owner argument edges | 64 |
| Positively owner-derived slot 6 / slot 10 calls | 0 |

The traversal follows simple `LEA`, `MOV`, `ADD`, and `SUB`
register provenance inside a function. It propagates known owner-derived
values in the Windows x64 integer argument registers `RCX`, `RDX`,
`R8`, and `R9` across direct calls. It clears volatile register state
after calls.

**No direct slot-6 or slot-10 call was recovered in this bounded
owner-provenance slice.** This is stronger than matching a numeric offset
in an arbitrary function, but it is not proof that no indirect call exists
elsewhere.

## Important owner-derived helper edge

The destructor entry `FUN_180039d90` receives the SequenceManager
`this` pointer and calls:

```c
FUN_18009ad70(param_1 + 0x2a);
```

Because `param_1` is a pointer to 64-bit elements, `+0x2a` is
`+0x150` bytes. This confirms that the pointer at the embedded
`+0x150` subobject is also passed to an internal helper during
SequenceManager teardown.

That call alone is **not** a render-time S5API call. The helper's own
memory accesses must be interpreted relative to its argument, and the
call occurs in the SequenceManager destructor. The S5API export table
resolver independently receives `owner + 0x150` in
`FUN_18003b380` to initialize the embedded table. Do not conflate a
teardown helper call with a call through one of the export pointers.

## Confirmed table owner

The factory/loader path remains:

```text
FUN_180031800
  -> allocate 0x590-byte SequenceManager object
  -> FUN_180039a80 (construct object and vtable)
  -> store object in manager's per-sequence collection

SequenceManager vtable slot 24 (+0xC0)
  -> FUN_18003b380
       -> RSI = SequenceManager this
       -> LEA RCX, [RSI + 0x150]
       -> LEA RDX, [RSI + 0x238]
       -> FUN_180086750 (resolve 28 S5API exports)
```

The resolver places the module handle at owner `+0x238` and the
28-entry function table starting at owner `+0x158`. Slot 6 is owner
`+0x180`; slot 10 is owner `+0x1A0`.

## Coverage limits

The current owner-flow scanner does not yet follow:

- stack spills and reloads;
- indirect helper-call targets;
- arbitrary pointer arithmetic and indexed addressing;
- pointers loaded from object fields and then passed through multiple
  object layers;
- asynchronous callbacks or work items whose ownership is carried by
  heap objects rather than direct function arguments.

A zero candidate count therefore means only that the scanner did not
find a direct, register-proven owner-derived slot-6/slot-10 call in the
covered call graph. It does not justify merging the
`Func_5fd62874` descriptor context with the independent
`Func_417eec3e` event-builder context.

## Android porting consequence

Keep `S5ApiPhoneDescriptorWriterSource` as a standalone value snapshot
for the descriptor writer path. Do not use it as the live context for
`Func_417eec3e`, and do not serialize a private VSM/S5API pointer-bearing
record from the editor's note model.

Next work should trace the Sequence render object's vtable and its
asynchronous render/session handoff, then inspect the public G2P service
and Note phoneme-position APIs as a separate upstream data path.

## Evidence

- Ghidra artifact: `VEA-VSM-S5API-owner-slots`
- Workflow run: [#9](https://github.com/Kmj130830/VEA/actions/runs/47498364394)
- Artifact SHA-256: `fc1cd1983361a886b94163a5dbeaf1c4724c26e6c083c7620c498ee865671adb`
- Branch: `work/megpoid-runtime-integration`
- Static decompilation only; no VSM or S5API native code was executed.
