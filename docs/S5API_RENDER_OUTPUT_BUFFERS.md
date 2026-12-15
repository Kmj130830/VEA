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

## Remaining producer question for +0xA0

The `+0xA0` accessor is separate and has the same declared element count.
Its per-frame copy call is `FUN_18012B470`, issued from
`FUN_1800C7AD0` alongside the excitation generation and `+0xB8` copy.
The recovered helper body is:

```c
memcpy(destination,
       *(void **)(*stateHandle + 0x1400),
       (longlong)*(int *)(*stateHandle + 0x40) << 2);
```

At the callsite, `stateHandle` is the root's `+0x78` handle and
`destination` is the root's `+0xA0` vector. The count at state
`+0x40` is the first integer of the nested excitation generator state
constructed at that same byte offset; its constructor receives the native
hop count. For the supplied AI Megpoid V7 setup, that count is 320.

The `+0x1400` address is the start of a 24-byte dynamic-array member
in this transform-state object. This is supported by the copy routine
`FUN_18012AC30`: it passes source and destination addresses at
`+0x1400` to `FUN_18001A840`, whose implementation copies 4-byte
elements using the three-pointer begin/end/capacity layout of an
MSVC-style vector. The same copy routine handles adjacent vector-like
members at `+0x1418`, `+0x1450`, and `+0x1480`.

The constructor `FUN_180128C40` explicitly zeroes the three pointer words
of the `+0x1450`, `+0x1468` and `+0x1480` members. The access scan
therefore also tracks `+0x1468` as an auxiliary vector-layout candidate.
Unlike the other four offsets, `+0x1468` is not copied by
`FUN_18012AC30`; its producer and purpose remain open. The constructor
does not directly initialize `+0x1400` or `+0x1418` in the examined
instruction range, so their initialization must be traced through another
owner or setup path.

Ownership is not established for the `+0x1400` and `+0x1418` slots.
The paired destructor path `FUN_180129A50` -> `FUN_180129760` releases
the three vector allocations at `+0x1450`, `+0x1468` and `+0x1480`,
but does not release either `+0x1400` or `+0x1418`. The copy helper
proves a three-pointer, 4-byte-element range layout, not that these two
ranges are normally owned by this object. Treat them as opaque,
possibly externally managed vector-like views until the initializer and
lifetime owner are found.

This resolves the member's container type and the accessor's element count,
but not which routine fills the `+0x1400` vector, the values it contains,
or its signal-domain meaning. It must not yet be named as PCM, a carrier
signal, or a stereo channel. The scan's `FUN_180128A50` write of
`0xFFFFFFFF` at the same numeric offset belongs to a different
0x1418-byte object and is not the vector initializer for this
0x14A0-byte transform state.

## What this does and does not establish

The two accessors expose different per-frame float buffers, but that does
not make them left/right channels. Only the `+0xB8` producer is currently
identified as excitation samples. The `+0xA0` vector's element type/layout is now identified as float32, but its producer and signal meaning remain unresolved.
Neither buffer has been shown to be final interleaved PCM or the final
speaker waveform.

VEA therefore must keep these streams semantically separate. The Android
renderer still needs the complete model-to-output mapping, a verified
output-domain conversion, sample-rate handling, channel layout, and a
verified WAV export path before an end-to-end vocal render can be claimed.

## Porting note

Preserve the accessor streams as two separately named float payloads.
The `+0xB8` payload can be tagged as excitation; keep `+0xA0` as an opaque float32 feature vector until
its producer and signal meaning are resolved. Do not interleave them as audio channels merely
because their element counts match.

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
