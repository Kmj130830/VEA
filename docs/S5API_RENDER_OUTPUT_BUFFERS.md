# S5API render output-buffer boundary

Date: 2026-11-21

## Higher-level render chain

The supplied S5API static trace identifies the following call sequence:

Func_92864e29 -> FUN_180126c20 -> FUN_1800aec40 -> FUN_1800c7ad0

After the forward-dispatch call returns, the render routine invokes two
separate output accessors:

- FUN_180126e30, which forwards through FUN_1800aed70;
- FUN_180126d40, which forwards through FUN_1800aea60.

Both wrappers validate the engine context and output pointer, then copy a
float array whose element count is read from the engine object's field at
byte offset +0x0c.

## Observed output storage

The copy helpers read different engine-object offsets:

| Public wrapper | Copy helper | Source byte offset | Copy size |
|---|---|---:|---:|
| FUN_180126e30 | FUN_1800aed70 | +0xA0 | field +0x0C floats |
| FUN_180126d40 | FUN_1800aea60 | +0xB8 | field +0x0C floats |

A third wrapper, FUN_180127330, forwards to FUN_1800aeea0, which writes a
caller-supplied 32-bit value to engine-object offset +0x3678. This is a
cursor/state update and is separate from copying either float buffer.

## Confirmed producer for +0xB8

The +0xB8 producer is now resolved by the per-frame S5API call path:

1. `FUN_1800C7AD0` calls `FUN_18012B150` on the excitation-transform state.
2. `FUN_18012B150` invokes `FUN_18012AD70`, which generates the current
   excitation hop and writes its float32 samples to the transform-state
   buffer at byte offset `+0x1480` (integer-word offset `+0x520`).
3. `FUN_18012B450` copies `count * 4` bytes from that buffer into the
   render object's `+0xB8` vector.
4. The subsequent `FUN_180126D40` / `FUN_1800AEA60` accessor copies that
   same vector to the caller.

For the supplied AI Megpoid V7 setup, the count is 320. Thus the `+0xB8`
buffer is **one 320-element float32 excitation block per render frame**.
It is not the 1,024-sample FFT window, not the 513-bin complex spectrum,
and not evidence of the final speaker waveform. The normal Megpoid FFT gate
may skip excitation windowing/FFT while this hop is still generated and copied.

## Confirmed producer and signal meaning for +0xA0

The `+0xA0` accessor copies a second float array from the same transform
state as the `+0xB8` excitation output. Its per-frame copy call is
`FUN_18012B470`, issued by `FUN_1800C7AD0` after the excitation transform
call. The recovered helper body is:

```c
memcpy(destination,
       *(void **)(*stateHandle + 0x1400),
       (longlong)*(int *)(*stateHandle + 0x40) << 2);
```

At the callsite, `stateHandle` is the root's `+0x78` handle and
`destination` is the root's `+0xA0` vector. The count at state
`+0x40` is the hop count of the nested excitation-generator state. For
the supplied AI Megpoid V7 setup, that count is 320.

The producer and meaning of `+0x1400` are now resolved:

1. `FUN_180128C40` invokes `FUN_180127A40` with the nested-state address
   `transformState + 0x40`. Inside `FUN_180127A40`, the member at nested
   offset `+0x4F0` is therefore transform-state offset `+0x1400`.
2. `FUN_180127A40` prepares a three-pointer float-array allocation at
   `+0x1400`, allocates `hopCount * 4` bytes through
   `FUN_18007A3C0`, and zero-fills that allocation. It prepares a second
   same-sized array at `+0x1418`.
3. `FUN_18012AD70` receives the nested state and writes one cumulative
   phase value per sample into the `+0x1400` array. It then reads those
   phase values to calculate the current excitation samples in its output
   argument.
4. `FUN_18012B150` calls `FUN_18012AD70` with a frame-local output
   buffer, then copies the generated excitation samples into the separate
   state array at `+0x1480`.
5. `FUN_18012B470` copies the phase array at `+0x1400` to render-root
   `+0xA0`; `FUN_18012B450` copies the generated excitation hop at
   `+0x1480` to render-root `+0xB8`.

Thus the two public buffers are now distinguished:

| Render-root offset | Content | Default length |
|---|---|---:|
| `+0xA0` | Per-sample cumulative phase trajectory (float32) | 320 |
| `+0xB8` | Generated excitation waveform hop (float32) | 320 |

The `+0xA0` payload is **not PCM and not the generated excitation
waveform**. It is the phase trajectory used to generate that waveform.
The `+0x1480` buffer is the generated excitation hop; it is still not the
final neural spectrum or speaker waveform.

The adjacent `+0x1418` allocation is initialized to
`hopCount * 4` zero bytes by `FUN_180127A40`. In nested-state-relative
byte offsets it is the vector at `+0x13D8`; `+0x1400` is the vector at
`+0x13C0`. The nested destructor `FUN_180129540` frees both allocations,
clearing their begin/end/capacity pointers. Thus both arrays are owned by
the nested excitation state.

The follow-up whole-module scan now checks nested-state-relative
operands at `+0x13C0/+0x13C8/+0x13D0` and
`+0x13D8/+0x13E0/+0x13E8`, rather than relying only on absolute
transform-root offsets. In the excitation-state functions, it confirms:

- `FUN_180127A40` initializes both three-pointer vector descriptors,
  allocating and zero-filling `hopCount * 4` bytes for each.
- `FUN_18012AD70` takes the address of the first vector at nested
  `+0x13C0` and writes/reads its cumulative phase samples. It has no
  corresponding reference to the second vector at `+0x13D8`.
- `FUN_180129540` reads, frees, and clears both vector descriptors.
- The state copy helper `FUN_18012AC30` copies both vector ranges through
  the generic float-vector copy helper `FUN_18001A840`.

The complete scan found no excitation-generator read/write of the second
vector's data pointer or elements. The copy operation proves that the vector
participates in state copying, but does not establish what produces or
consumes its sample values. Keep it classified as an owned, hop-sized
auxiliary float vector with unresolved semantics; do not alias it to the
phase trajectory or excitation waveform.

The scan also reports similarly shaped offsets in unrelated functions
`FUN_180013410` and `FUN_180018F00`. Those hits are not evidence that
those functions operate on the nested excitation state; the object base
must be confirmed at each callsite before assigning ownership or meaning.

Do not confuse the `+0x1400` field in the separate
`FUN_180128A50` carrier-state object, where it is initialized to
`0xFFFFFFFF`, with this transform-state phase array.

## What this does and does not establish

The two accessors expose different per-frame float buffers, but that does
not make them left/right channels. The `+0xA0` payload is the phase
trajectory; the `+0xB8` payload is the generated excitation hop. Neither
buffer has been shown to be final interleaved PCM or the final speaker
waveform.

VEA therefore must keep these streams semantically separate. The Android
renderer still needs the complete model-to-output mapping, a verified
output-domain conversion, sample-rate handling, channel layout, and a
verified WAV export path before an end-to-end vocal render can be claimed.

## Porting note

Preserve the accessor streams as two separately named float payloads:
`phaseTrajectory` for `+0xA0`, and `excitationHop` for `+0xB8`.
Do not interleave them as audio channels or substitute one for the other.
The auxiliary `+0x1418` allocation must remain separate until its use is
identified.

## VSM sampling-rate boundary

The VSM wrapper exports sequence sampling-rate accessors separately from
the S5API float-buffer accessors:

- `VIS_VSM_WIVSMSequence_samplingRate` checks the sequence runtime type and
  dispatches through its vtable at byte offset `+0xE0`. For a null receiver
  or a receiver of a different runtime type, the wrapper returns `0xAC44`
  (44,100 Hz).
- `VIS_VSM_WIVSMSequence_setSamplingRate` performs the same type check and
  dispatches the requested 32-bit value through vtable byte offset `+0xE8`.

This confirms the VSM sequence's default fallback rate and its configurable
rate boundary. It does not establish that every S5API model runs natively
at 44.1 kHz, nor does it prove the conversion ratio used between the
model-frame rate and the VSM sequence rate. VEA's current 44.1 kHz render
schedule is consistent with the VSM fallback but still needs an explicit
model-output resampling stage before a final audio export can be claimed.
