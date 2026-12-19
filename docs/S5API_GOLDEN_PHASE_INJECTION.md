# S5API golden phase and signal injection boundary

Date: 2026-12-19

## Scope

This note documents the static file-injection path recovered from
`S5API.dll`. The target renderer was not executed. These files are an
environment-controlled golden-reference/test interface, not a singer
voicebank format, not a MIDI pitch lane, and not the application's ordinary
note-expression API.

## Environment gate and loader

`FUN_1800cd0f0` reads the environment variable
`MRW_GOLDEN_INJECT`. If it is absent or empty, it leaves the golden-injection
path disabled. If it contains a directory, the function appends fixed file
names and calls `FUN_1800c0ee0` to load float-vector contents into the
render-state root.

The recovered mappings are:

| File in the directory | Render-root vector | Evidence-level description |
|---|---:|---|
| `prior_re.bin` | `+0x3700 / +0x3708` | prior real-valued frame samples |
| `prior_im.bin` | `+0x3718 / +0x3720` | prior imaginary-valued frame samples |
| `phi.bin` | `+0x3730 / +0x3738` | phase-related injection input consumed by a later complex path |
| `noise_sig.bin` | `+0x3748 / +0x3750` | additional noise/signal injection vector |
| `theta.bin` | `+0x36B0 / +0x36B8` | per-sample phase-track override vector |
| `vuv.bin` | `+0x3660 / +0x3668` | voiced/unvoiced-related injection vector |

Each pair is a begin/end pointer pair for a float vector. The file names
describe the test data channels; the table does not assign undocumented
units or claim that every file has a direct one-to-one musical meaning.

## theta.bin application

The phase producer in `FUN_1800C7AD0` first generates its ordinary phase
track from the previous phase, previous F0 and current F0, then stores the
ending phase/F0 state. If golden injection is enabled and the theta vector
contains data, the renderer selects the frame segment using:

```text
frameOffset = frameSamples * (root[0x36F0] - root[0x600])
```

The visible copy path reads up to `frameSamples` float values from
`theta.bin` into the current phase-track buffer. Negative or out-of-range
source positions are zero-filled. The sample count is the current render
frame's sample count; the source offset advances by one such segment per
render-frame counter step.

The frame counter at root byte `+0x36F0` is incremented once at the end of
the render-frame loop. The upper bound at `+0x36F8` is derived by the loader
from the loaded vector length and the render-context dimensions. Its exact
meaning depends on which golden files were loaded; it should not be treated
as a general MIDI frame count.

The loader clears root byte `+0x36C8` before loading. It sets this flag when
the qualifying golden-injection vectors are present and the relevant render
dimension is positive. The renderer checks the flag and vector bounds before
copying the theta segment.

## Other phase-related injection

`phi.bin` is a separate vector from `theta.bin`. In the later phase/
complex-output path, the renderer can incorporate values from root
`+0x3730` into a phase expression before cosine/sine conversion. This is
conditional on the corresponding renderer mode and available data. It must
not be merged into the raw theta-track accumulator as though it were the same
input.

The `prior_re.bin` and `prior_im.bin` vectors are copied into intermediate
real/imaginary history buffers in a separate branch. `noise_sig.bin` and
`vuv.bin` are also loaded as independent vectors. Their full producer/
consumer contracts are not required to identify the theta override and remain
separate from ordinary note-pitch preparation.

## Golden dump is a different switch

`FUN_1800cd0f0` also reads `MRW_GOLDEN_DUMP`. When this variable is set,
the renderer enables its dump flag at root byte `+0x36C9`. That flag gates
diagnostic calls through `FUN_1800ccdb0`, including the one labelled
`theta_ctr` in the phase/output trace.

The label `theta_ctr` is therefore a diagnostic field name in the dump
path, not a VTB2 property lookup and not proof that the renderer gets
theta from a voicebank tensor.

## VEA implementation boundary

- `S5MegpoidPhaseTrackAccumulator` remains the normal stateful raw phase
  producer from F0 and carried phase state.
- `S5MegpoidThetaCenterHistoryBuffer` remains the independent theta/F0
  delayed-history selector.
- The golden `theta.bin` vector is not connected to the editor's note or
  pitch-expression model. No application feature should read
  `MRW_GOLDEN_INJECT` or silently treat this file as user-authored
  automation.
- Full parity for the remaining `FUN_18012B310` / `FUN_18012B620`
  transformed phase-state route is still open. The raw phase accumulator
  plus theta/F0 history ring are not advertised as the final complete
  native phase pipeline.

Evidence: static Ghidra/decompiler output for `FUN_1800cd0f0`,
`FUN_1800c7ad0`, and the later phase/output consumer in the supplied
`S5API.dll`, with corresponding callsite/disassembly windows in the
renderer-core analysis artifact. No Windows renderer execution or golden
reference audio comparison was performed.
