# S5API phone-event input ABI notes

Date: 2026-12-04

## Scope

This note records the input conversion performed by the analyzed S5API export
`Func_417eec3e` at `0x180085d10`. It describes a Windows x64 caller-record
layout recovered by static Ghidra analysis. It is not an Android-native
calling convention and it does not establish that a VSM SequenceManager
currently passes this export through its resolved S5API function table.

The related implementation is `VsmPhoneEvent`. That Kotlin class is a
portable value object, not a packed 0x28- or 0x38-byte native memory image.

## Export argument contract

The decompilation uses:

- `param_1`: render/context pointer candidate; the function reads branch
  flags at `+0xCE4` and `+0x104`, and passes `param_1 + 0xD0` as the
  phone-feature descriptor to `FUN_18003ab70` in the default branch.
- `param_2`: pointer to a vector-like input. `*param_2` points to the
  first input record and `param_2[1]` is the record count.
- `param_3`: output/result pointer used later by this adapter.

The source record stride is `0x28` bytes. The function constructs two
separate internal arrays: an event-row array with `0x38`-byte elements and
a working-row array with `0x58`-byte elements.

## Source-record fields directly observed

| Source byte offset | Read / conversion | Destination evidence | Meaning |
|---:|---|---|---|
| `+0x00` | Copies 8 bytes unchanged | `+0x00` in both internal rows | Interval endpoint field A; treated by downstream feature builder as a double-valued time |
| `+0x08` | Copies 8 bytes unchanged | `+0x08` in both internal rows | Interval endpoint field B; treated by downstream feature builder as a double-valued time |
| `+0x10` | Reads float32 and widens to double | working row `+0x50`, then frame F0 array | Fundamental-frequency value in Hz; used as the centre frequency of the Gaussian pitch grid |
| `+0x14` | Copies one byte | working row `+0x48` | Opaque byte; semantic role unresolved |
| `+0x15` | Copies one byte | working row `+0x49` | Opaque byte; semantic role unresolved |
| `+0x16` | Scans a NUL-terminated label and constructs an owned string | `std::string` at `+0x10` in both internal rows | Phone/phoneme label |
| `+0x20` | Copies a 32-bit value | event row `+0x30`; also inserted into a working-row auxiliary vector | Opaque uint32; semantic role unresolved |

The source record is 40 bytes. The label begins at `+0x16`; the observed
decompilation scans until a NUL terminator rather than reading an explicit
length field. Do not infer a fixed semantic label capacity solely from this
loop.

## Internal records are different layouts

The `0x38` event row contains two copied 8-byte interval values, an owned
MSVC `std::string` beginning at `+0x10), and the copied uint32 at `+0x30`.
The internal string object is process/compiler ABI state; it must not be
serialized or copied as a raw struct into Android.

The `0x58` working row retains the interval and string, carries the two
source bytes at `+0x48/+0x49), and stores the widened source float at
`+0x50). It also owns an auxiliary vector populated from the source uint32.
This is why the portable phone event preserves all four opaque source values
(the float, two bytes, and uint32), instead of reducing an event to interval
and label only.

## Default feature-builder path

When the byte at `param_1 + 0xCE4` is zero, the adapter prepares two frame
workspaces and calls:

```text
FUN_18003ab70(
    param_1 + 0xD0,
    internalLabelBatch,
    internalEventRows,
    sourceRecordCount,
    ...
)
```

The callsite at `0x180086187` supplies the `param_1 + 0xD0` descriptor.
The alternate branch delegates to `Func_efe389ac`; this note does not
generalize the default-branch conversion to that alternate path.

`FUN_18003ab70` is the timed phone-event feature builder. It performs
context-dependent category lookup and frame/feature preparation. The event
conversion alone is not the final model-ready tensor and does not execute the
neural forward graph.

## Android representation and validation

`VsmPhoneEvent` now retains:

- the two interval endpoints as doubles;
- the owned phone label string;
- the opaque uint32 from source `+0x20`;
- the fundamental frequency in Hz from source `+0x10`;
- the two opaque byte values from source `+0x14` and `+0x15`.

The F0 value is required to be finite. Each byte is range-checked to 0..255.
The opaque fields are copied through `VsmPhoneEventPreprocessor`
transformations using ordinary data-class copying. The explicit-phone note
aligner now seeds the F0 field from the note's base MIDI pitch using the
existing S5API cents-to-Hz converter; inserted silence events retain 0 Hz.
Note-relative pitch automation points remain preserved by the scheduler but
are not applied to this F0 track until their native interpolation semantics
are established.

## Evidence limits and next targets

1. This trace establishes an S5API internal export-to-feature-builder call,
   not the VSM object's actual handoff into the S5API resolved export table.
2. The float at +0x10 is now identified as F0 in Hz from its downstream use as the Gaussian frequency-grid centre. The two bytes and uint32 remain unresolved.
3. The full public/native creation path for these 0x28-byte records is not yet
   proven.
4. The event rows are only one part of the acoustic input. The context-owned
   phone category map, descriptor dimensions, frame selectors, pitch/F0
   conditioning and model output state must still be joined from verified
   producer paths.
5. No PCM/WAV voice synthesis is claimed by this adapter trace.

Source: `ghidra/S5API_RENDER_HOT_PATH.md`, `Func_417eec3e` decompilation and
callsite `0x180086187`; corroborating call chain documented in
`docs/MEGPOID_RENDER_INPUT_BOUNDARY.md`.


## Resolved F0 consumer path

The later Func_417eec3e callsites resolve the previously opaque source
float without relying on its field position alone:

1. Source `+0x10` is widened into the 0x58-byte working record at `+0x50`.
2. `FUN_1800782e0` expands that value over frame intervals. The output is
   read as `fVar3` by the Gaussian pitch-row loop.
3. The loop constructs each grid coordinate from the render context's lower
   and upper frequency bounds, then evaluates
   `exp(-((gridFrequency - fVar3)^2) / 20000)`.

Thus the source float is the Gaussian centre frequency in Hz. The frame
expansion is piecewise constant: event end boundaries use
`ceil(endSeconds / framePeriod)`, and no interpolation occurs in this
helper. This resolves the source field's semantic role and the per-frame
expansion rule, but it does not establish how upstream VSM constructs the
source F0 value for arbitrary pitch-expression curves.


## Android frame F0 track implementation

`S5ApiFramePitchTrackBuilder` now mirrors the recovered
`FUN_1800782e0` frame expansion: it sizes the track with the ceiling of the
last event end divided by frame period, assigns each event's F0 to frames up
to the ceiling of that event's end boundary, and carries the final event
value through any remaining tail. No interpolation is performed.

`VsmNotePhoneAligner` converts a note's base MIDI pitch to cents relative to
A4, then calls the existing `S5MegpoidFramePitchConverter` to seed each
explicit phone event's F0 in Hz. The resulting per-frame track can be passed
to `S5ApiFramePitchDistributionBuilder.buildFrameMajor`, then consumed by
`S5ApiFrameModelFrameSession.processProjectedFrameFromPitchMatrix`.
This closes the editor-base-pitch -> event-F0 -> frame-F0 -> Gaussian-row
input chain. Note pitch-expression points are still not applied; G2P also
remains deliberately out of scope.
