# VEA continuation state

Last updated: 2026-12-19
Repository: https://github.com/Kmj130830/VEA
Active branch: `work/vtmg-projection-native-bridge`
Integration base: `work/megpoid-runtime-integration`
Tracking PR: #13 (Draft; do not merge unless the user explicitly asks).

## User-directed development constraints

- Continue incrementally. Keep each change narrow and avoid large unrelated batches.
- Prioritize the built-in Megpoid model and the synthesis path before broader voicebank support.
- The intended order remains voice connection, then synthesis, then editor/detail work.
- Defer G2P implementation until the model is complete.
- Japanese Vocaloid phoneme spelling must be preserved exactly. The Japanese ん phoneme used in this project is `N\\` (ASCII backslash after N), not a yen-sign character.
- Check relevant branches for prior implementation/reference before introducing a parallel design.
- Report approximate whole-project and synthesis progress, while clearly distinguishing estimates from verified end-to-end output.

## Current project state (approximate)

- Overall VEA: about 64%.
- Built-in Megpoid model/operators: about 80%.
- Note-to-WAV route: about 45%.
- No full end-to-end Megpoid WAV/PCM parity has been verified yet. These percentages are working estimates, not test coverage or completion metrics.

## Current phase-transform investigation

Ghidra 12.2 static analysis of the supplied `S5API.dll` completed in workflow run
`50434815161` (artifact `VEA-S5API-pitch-track-trace`, artifact ID
`17287856719`, report SHA-256
`bd0ae69be6087e51c399febd0c1aea6292959c45ec637560c8a6ba4f4c98fac0`).
The report contains decompilation for:

- `FUN_18012B310`: one-state wrapper that forwards to `FUN_18012B620`.
- `FUN_18012B620`: scalar per-state phase-history/transform routine.
- `FUN_18012B330`: multi-state dispatch; falls back to scalar processing unless compatible state geometry and CPU conditions permit batching.
- `FUN_18012BB30`: batched routine. Its history append uses the same mask/cursor pattern as the scalar routine.

### Corrected state-relative layout

The decompiler types the state pointer as `int*`; therefore array index N corresponds to byte offset N*4. The scalar and batched decompilations confirm:

- `+0x58`: float history-ring pointer.
- `+0x70`: 32-bit ring mask (`param_1[0x1C]`).
- `+0x78`: one 64-bit monotonically increasing sample cursor (`*(int64_t*)(param_1 + 0x1E)`).
- `+0x68`: not established as the ring mask by these functions; leave unassigned.

For each frame, the native write index is
`((uint32_t)cursor + sampleIndex) & mask`. After writing the frame, the same 64-bit cursor advances by the frame sample count. The cursor itself is not reduced modulo ring capacity. The old documentation's split assignment of mask at +0x68, cursor at +0x70, and total count at +0x78 was incorrect and has been corrected.

The scalar routine then chooses a lagged reference using the call selector and
state controls at +0x10/+0x14/+0x18, derives phase differences from historical
samples, applies configured interpolation, calls the transform/FFT helper,
copies the one-sided complex spectrum, and may invert both components of
selected odd bins. The meanings of all lag controls and interpolation settings
are not yet fully mapped.

Other partial state fields observed:
- +0x80: odd-bin sign-inversion flag.
- +0x84/+0x88/+0x8C: interpolation shape count, offset, and mode.
- +0x90/+0x98: recursive interpolation coefficients.
- +0xA0: alternate output pointer used by recursive mode.
- +0x20: input/control float-vector pointer.
- +0x30/+0x38: transform plan/helper references.
- +0x48: internal complex-spectrum scratch pointer.

## Android implementation status

`S5MegpoidPhaseTransformHistoryBuffer` now uses one stored 64-bit logical
cursor, matching native +0x78. `totalSamplesWritten` remains as a compatibility
read-only alias of the same cursor, not a separate native state field. The
physical ring address applies the +0x70 mask per sample.

Related tests cover multiple frames, physical wrap, frames longer than ring
capacity, reset, and invalid geometry/input. The earlier Android Push and PR
workflows passed for commit `4d7277e3116edf3a89e3469a4e8531703b1baec8`.
The cursor-layout correction commits after that build and therefore still need
fresh CI validation.

## Latest incremental implementation — 2026-12-19

After the cursor-layout correction, `S5MegpoidPhaseTransformHistoryBuffer`
gained `resolveNativeLagWindow()`. It ports only the scalar lag-address
calculation, after a frame has been appended:

```text
frameOrdinal = cursor / frameSamples
historyStart = ((selector - 1 + (frameOrdinal - lagFrameControl))
                * frameSamples) - lagSampleOffset
referenceCandidate = historyStart + referenceSampleOffset
```

The reference is valid only in the native logical range `[0, cursor)`.
The physical ring mask is applied later when reading. The native range check
does not require the address to belong to the currently retained ring window;
an old logical address can map to a physical slot that has been overwritten.
The Android helper returns the window start, candidate/valid reference index,
post-frame cursor, and output length. It does not yet read phase values or
compute phase differences.

New tests cover the basic cursor/selector formula, lag and sample offsets,
invalid negative reference addresses, and a logically in-range address whose
physical slot has been overwritten. The helper and test code are committed,
and the focused scalar formula has been recorded in
`docs/S5API_GOLDEN_PHASE_INJECTION.md`.

Latest commits in this microstep:
- `9421943`: add native lag-window resolver.
- `a732406`: test lag-window formula and offsets.
- `85d7bf1`: cover overwritten-but-logically-valid reference addresses.
- `b055804`: document scalar lag indexing.

## Native phase-difference input track — 2026-12-19

After a frame is appended, `buildNativePhaseDifferenceTrack()` now performs
the next scalar operation recovered from `FUN_18012B620`:

- Read the reference phase at
  `historyStart + state[+0x18]` only when it is in `[0, cursor)`.
- If the reference is unavailable, use the native local default `0.0f`.
- For each output index, read `historyStart + outputIndex` only when that
  logical index is in `[0, cursor)`.
- Write `historySample - referencePhase` for valid indices; leave invalid
  output positions at `0.0f`.
- Apply the physical ring mask only at the array read. Logical addresses that
  have wrapped/been overwritten still resolve to their current physical slot,
  matching the native code's cursor-range check.

Tests cover normal reference subtraction, unavailable reference with valid and
invalid output samples, lag offsets, and overwritten-but-logically-valid ring
addresses. This stage stops before interpolation weighting, FFT, spectrum copy
and odd-bin sign inversion.

Commits:
- `294fe2a`: add native phase-difference track builder.
- `7bfdb36`: test the reference, offsets, zero-fill and ring-overwrite cases.

## Next small steps

1. Validate the phase-difference builder and tests through Android Push/PR CI.
2. Extract the next stage's exact interpolation/sinc weighting and output
   multiplier into a pure helper, preserving float32 operation order.
3. Map recursive interpolation mode and coefficient roles from scalar and
   batched implementations before porting that branch.
4. Do not claim final synthesis until carrier/model-spectrum fusion, inverse
   FFT/overlap-add, and actual WAV output are connected and compared.

## Important boundaries

- Raw F0-to-phase generation, golden `theta.bin` override, delayed theta/F0
  history, and per-state phase transform are distinct stages.
- `theta.bin` is a diagnostic/golden fixture only. It must not become normal
  user note or pitch automation.
- Do not assume generic frame-projection helpers are the VTB2/VTMG inference
  graph without separate evidence.
- Do not infer a completed Megpoid render from successful Android unit tests
  or APK assembly.
