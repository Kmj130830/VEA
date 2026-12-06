# VAE partial-render callback and AudioEngine buffer path

Date: 2026-12-06

## Scope and evidence

This note follows the relevant exports and internal functions in the supplied
Windows x64 `VAE.dll` from the Editor package. The analysis is static
PE/disassembly/RTTI inspection; the DLL was not executed.

The inspected module's SHA-256 is
`201d46d5041f87c9ef278b3600a075925277eba99092731012dd3393b0d0519c`.
The image base is `0x180000000`.

## Callback accessor returns the AudioEngine std::function object

Export `VAEPartialRendererCallback` begins at `0x18007A5D0`. It reads the
global engine pointer at `0x1800F2288`; when non-null it branches to
`0x180067650`, which returns:

```asm
lea rax, [rcx + 0x2918]
ret
```

Consequently, the export returns the address of the callback member at
`AudioEngine + 0x2918`. The implementation pointer for this
`std::function` object is stored at `AudioEngine + 0x2950`, corresponding
to function-object-relative `+0x38`.

The RTTI type descriptor recovered for the active implementation is:

```
.?AV?$_Func_impl_no_alloc@V<lambda_1>@?1??setupGuideSound@AudioEngine@VAudioEngine@VOCALOID@Yamaha@@QEAAXXZ@XAEBIAEBNAEB_KPEBMPEBM@std@@
```

This identifies a MSVC
`std::_Func_impl_no_alloc` for the callback signature:

```cpp
void(const unsigned int&, const double&, const unsigned __int64&, float*, float*)
```

The callable is the `setupGuideSound` lambda stored in
`AudioEngine + 0x2918`. Its implementation vftable is at
`0x180085320`. The executable slots recovered from its table are:

| Slot | Offset | Target | Observed role |
|---:|---:|---:|---|
| 0 | +0x00 | `FUN_180064FE0` | copy/construct helper |
| 1 | +0x08 | `FUN_180064FE0` | copy/construct helper |
| 2 | +0x10 | `FUN_1800650C0` | call/invoke adapter |
| 3 | +0x18 | `FUN_180065150` | implementation-specific helper |
| 4 | +0x20 | `FUN_180065080` | dispose/destroy |
| 5 | +0x28 | `FUN_18001F830` | implementation-specific helper |

The implementation constructor installs the vftable and captures the
`AudioEngine*` in the lambda object at object-relative `+0x08`.
The engine's `std::function` owner keeps the implementation pointer at
`+0x38`. During setup/replacement, the implementation is copied/moved or
destroyed through the recovered `_Func_base` virtual operations.

## ABI match with the VSM partial-render callback

VSM `FUN_180074A30` receives its callback argument as a pointer to a
`std::function` object. It loads the implementation pointer from wrapper
`+0x38`, obtains the implementation vftable, and calls slot `+0x10`.
The VSM decorated type is the same five-parameter signature shown above.

That call shape matches the VAE accessor result:

1. `VAEPartialRendererCallback` returns `AudioEngine + 0x2918`.
2. VSM loads the function implementation pointer from that object at
   `+0x38`.
3. VSM dispatches the implementation's virtual `+0x10) call slot.
4. The VAE implementation vftable at `0x180085320) maps that slot to
   `FUN_1800650C0`.

This is strong static evidence that the VAE callback accessor and VSM
partial-render callback use the same MSVC `std::function` ABI, with a
matching RTTI implementation type and matching invoke-slot contract.

The actual VAE getter-to-VSM wrapper argument handoff in the application
host has not yet been recovered. Thus the module-level ABI match is
established, but the precise host callsite that passes the accessor's
returned pointer as the seventh argument to
`VIS_VSM_WIVSMMidiPart_renderPartiallyAsync` remains an open proof target.

## Public VAESetGuideSound uses the same callback object

Export `VAESetGuideSound` at `0x18007A990` is a second concrete caller
of the AudioEngine callback object. Its machine code:

1. Reads the initialized AudioEngine pointer from the global slot
   `0x1800F2288` and checks the required pointer arguments.
2. Calls the same internal getter target `0x180067650`, which returns
   `AudioEngine + 0x2918`.
3. Loads the implementation pointer from callback-wrapper `+0x38).
4. Calls the implementation vtable slot `+0x10`, passing addresses of
   local metadata values and the two supplied buffer-pointer temporaries.

This is a direct callsite proving that VAE's public guide-sound setter uses
the same `std::function` object, implementation pointer field and invoke
slot identified by the VSM callback. It also corroborates that the callback
is intended to populate the guide-sound record collection managed by
`AudioEngine`.

The VSM call sequence uses the same wrapper-relative `+0x38) lookup and
implementation vtable `+0x10) dispatch. The signature and RTTI match
described above therefore have an in-module VAE callsite as well as the
cross-module VSM match. This still does not prove that the application host
passes the pointer returned by the exported
`VAEPartialRendererCallback` into VSM's seventh argument; the host bridge
is not present in the inspected VAE/VSM caller graph.

## VAE invoke adapter and captured callback implementation

The vftable's invoke entry `FUN_1800650C0` uses the lambda's captured
`AudioEngine*` (the object at callable-relative `+0x08`) and forwards to
`FUN_1800630B0`. Before the tail call it dereferences the two stack-passed
pointer values and replaces those stack arguments with the resulting
pointers. That pointer indirection is visible in machine code and must be
preserved when reproducing the ABI; it should not be simplified to direct
buffer pointers without confirming the caller-side temporary representation.

`FUN_1800630B0` allocates and zero-initializes a 0x48-byte record. It then
calls `FUN_180077600` to populate the record from the three reference-like
metadata arguments and the two float-buffer arguments. The observed record
layout is:

| Record offset | Observed data |
|---:|---|
| `+0x00` | 32-bit value copied from the first metadata argument |
| `+0x08` | 64-bit double copied from the second metadata pointer |
| `+0x10` | initialized null |
| `+0x18` | 64-bit value copied from the third metadata pointer; also used as the buffer element count |
| `+0x20` | first owned float-buffer allocation |
| `+0x28` | second owned float-buffer allocation |
| `+0x30..+0x47` | 0x18-byte time/range metadata produced by `FUN_180077AC0` |

When the count and both buffer pointers are nonzero, `FUN_180077600`
allocates two separate buffers of `count * 4` bytes and copies that many
bytes from the two supplied float pointers. The code establishes two
32-bit-element buffers, but it does not establish their channel semantics,
units, sample rate, or whether they are final PCM samples.

The record is appended to an AudioEngine-owned pointer vector. The
collection is protected by a lock at `AudioEngine + 0x2958`; the vector
uses begin/end/capacity storage around `+0x29A8/+0x29B0/+0x29B8).
If capacity is exhausted, `FUN_1800632F0` grows the vector. The record is
released and its two owned buffers cleaned up if insertion fails.

This identifies a concrete callback-result capture path inside VAE:
callback invocation -> 0x48 record preparation -> two owned
32-bit-element buffers -> AudioEngine-owned record vector.

## Callback-record vector lifecycle

The vector has two keyed/bulk maintenance helpers, but their behavior must
be distinguished from the public guide-sound "clear" exports:

- `FUN_180065920` acquires the lock at `AudioEngine + 0x2958` and scans
  records between vector begin `+0x29A8` and end `+0x29B0`. It compares
  the record's leading 32-bit field with a caller-supplied key. When its
  mode byte (`R8B`) is nonzero, it removes matching entries, shifts later
  pointers left, destroys the matching 0x48-byte record through
  `FUN_1800776E0`, frees it, and reduces the vector end. When the mode
  byte is zero, it calls `FUN_180077A40` for each matching record instead.
- `FUN_180065A80` is the bulk analogue. A nonzero mode byte in `DL`
  destroys/frees all records and resets vector end to begin. A zero mode
  byte invokes `FUN_180077A40` for each existing record without removing
  the vector entries.
- Crucially, public export `VAEClearGuideSound` at `0x1800799A0`
  passes `R8D = 0` to `FUN_180065920`; public export
  `VAEClearGuideSoundAll` at `0x1800799C0` passes `EDX = 0` to
  `FUN_180065A80`. They therefore take the helper/update branch, not the
  internal remove/free branch. `FUN_180077A40` rewrites record timing
  metadata, including setting its `+0x08` double field to approximately
  0.001 seconds and recalculating the `+0x30..+0x47) time/range block.
  This is consistent with shortening/expiring a guide-sound record; it is
  not evidence that the record is immediately deleted.
- The state-transition path around `FUN_180068F0F` separately locks the
  collection, destroys all remaining records, resets vector end to begin,
  and then updates AudioEngine render-mode state through `FUN_180069670`.

The public API names and these control branches show that the vector is a
guide-sound result collection with key-based and bulk lifecycle operations.
The functions inspected so far expose insertion, timing updates and
cleanup, not the final consumer that reads the two float arrays and renders
or mixes them. The collection should be described as a guide-sound callback
record vector, not as a confirmed PCM output ring.

## Direct access scan of the AudioEngine callback-record vector

A module-wide disassembly search for the AudioEngine-owned vector fields
`+0x29A8), `+0x29B0), and `+0x29B8) found the following categories of
direct access:

- `FUN_1800630B0): append a newly prepared 0x48-byte callback record,
  growing the vector when needed.
- AudioEngine initialization around `FUN_180063C51): zero the three
  begin/end/capacity pointers.
- Callback replacement/engine reset around `FUN_180064A20): clear or
  replace the `std::function` implementation at `+0x2950), adjacent to
  the callback wrapper.
- `FUN_180065920` / `FUN_180065A80): keyed and bulk record timing-update
  or internal remove/free paths, selected by a mode byte.
- `FUN_180068F0F): render-mode state transition and bulk record cleanup.
- `FUN_1800692A8): engine state reset. It locks the engine state, copies
  record pointers from the old vector to a newly allocated vector when
  capacity is insufficient, frees the old pointer array, resets/replaces
  the guide-sound callback function object at `+0x2918/+0x2950), and
  reinitializes adjacent AudioEngine state.

In `FUN_1800692A8`, the vector elements are copied as 8-byte record
pointers. The inspected code does not dereference each record's `+0x20)
or `+0x28) float-buffer members to consume sample data. Therefore this
function is vector relocation/reinitialization, not an audio-record
consumer. Across the direct vector-field references recovered so far, no
function has yet been shown to iterate the records and read the two float
buffers for playback or mixdown.

This is a bounded static disassembly result, not proof that no consumer
exists elsewhere: an indirect accessor, copied vector handle, or separate
AudioEngine subsystem could hide that relationship. The final float-array
consumer remains open.

## Other VAE audio exports: current separation

The nearby VAE exports do not yet prove the final wave/PCM boundary for
these callback records:

- `VAERenderWaveDataParams` dispatches through another engine member at
  `AudioEngine + 0x28), using that interface's vtable slot `+0x28).
  It is not the callback function object at `+0x2918).
- `VAEMixdownToFile` reaches `FUN_180066CD0`. That routine recognizes
  sample-rate values 44100, 48000, 96000 and 192000, but the inspected
  evidence does not yet show that its inputs are the records accumulated
  by `FUN_1800630B0).
- `VAECreateAudioBufferList` and `VAEAddAudioBuffer` manage 0x18-byte
  buffer-descriptor records. Those APIs alone do not specify the payload
  format of the two float arrays above.

Do not merge these paths or label the callback buffers as audio samples
until the consumer/callsite chain proves their relationship.

## Next evidence targets

1. Trace the actual Editor/VOCALOID host callsite that obtains the result
   of `VAEPartialRendererCallback` and passes it to the VSM partial-render
   wrapper's seventh argument.
2. Trace the consumers of the AudioEngine record vector
   `+0x29A8/+0x29B0/+0x29B8` and determine how its two float arrays are
   interpreted.
3. Establish whether `FUN_180066CD0` or another VAE output path consumes
   those records; then recover channel layout, rate, sample format and
   conversion.
4. Keep the independent VSM callback-to-S5API/Megpoid frame/model handoff
   trace separate until pointer identity and call dataflow prove the
   connection.

No complete Megpoid voice render or final PCM output is claimed by this
module-level callback trace.
