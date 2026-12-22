# Android Megpoid synthesis-runtime integration

This milestone connects model loading, note scheduling, and the recovered phone-feature input path. It does not claim a complete singing waveform.

## Integrated preparation path

1. The installed voicebank package is read from five private model files: AI_Megpoid.vtb2, AI_Megpoid.vpit, COMMON7.vpit, VOCALOID7.vhnv, and VOCALOID7.vtmg.
2. Each file is checked against its S5 container envelope, decoded, parsed into a bounded object tree, and checked against the Megpoid V7 package catalog hashes.
3. The shared VTMG model is indexed as nine named layers. Its weight and bias tensors are decoded and packed using the Android ARM64 S5 tensor bridge.
4. The Megpoid VTB2 model is indexed and compiled into eight residual blocks. The recovered sequence path preserves the verified Dense/normalization, Temporal, Residual and Banked operation order.
5. Project notes are converted to a portable 44.1 kHz / 256-sample event schedule. Each scheduled note exposes the recovered ASCII-space lyric tokenization.
6. Already aligned phone events pass through break/silence normalization, exact hyphen-row removal, one-millisecond minimum-duration filtering, alias canonicalization and the native log-duration scalar encoder.
7. The static 14-category phone map supplies indices 0–13. The mode-0 feature matrix builder writes duration, the optional leading-bang flag pair, centre category, preceding categories and following categories as row-major float32 values.
8. The matrix can be transposed to the feature-major layout required by the existing Dense/Temporal/Alternate/Residual sequence pipeline using runPhoneFeatureMatrix().
9. `PreparedMegpoidRuntime.processExplicitPhoneSequenceSchedules()` now runs each non-empty scheduled track through its own stateful explicit-phone sequence session and returns that track's model feature tensor. A track with missing note phonemes is rejected; the incomplete Korean preview is not substituted.

The Alternate sequence-pipeline builder now also reuses the eight residual
blocks already compiled by `prepareMegpoidRuntime()`. The runtime exposes
`createAlternateSequenceTransitionPipeline()` and
`createExplicitPhoneSequenceSession()`; both use the cached block list with
a fresh utterance-local residual-history executor. Supplying a non-default
tensor decoder deliberately rebuilds the residual blocks through that same
decoder, avoiding a mixed-source pipeline.

The model-package registry is generic. AI Megpoid V7 is the first registered provider; additional voicebanks can add their own loader without changing the editor's generic synthesis interface.

## Note-to-phone alignment added

The Android path now has an explicit, deterministic adapter from each scheduled note's
existing `phoneme` field to timed `VsmPhoneEvent` objects:

- Whitespace separates phone labels. Standalone `.` and `|` tokens are treated as
  syllable/word separators; composite labels such as `y|CH` remain intact.
- Each note's sample duration is divided evenly across its explicit phone labels.
  Remainder samples are assigned to the earliest labels, and each label receives at
  least one sample.
- Gaps before, between and after notes are represented as `sil` events.
- Event boundaries are derived from integer sample positions and converted to seconds
  only at the `VsmPhoneEvent` boundary.
- The 14-category phone map is checked and unsupported labels routed to category 13
  are reported in `fallbackPhoneLabels` for review.

`PreparedMegpoidRuntime.prepareExplicitPhoneInputForDense()` composes this alignment
with the existing event preprocessor, mode-0 feature matrix builder, dimension checks
and model-backed Dense/normalization stage.
`PreparedMegpoidRuntime.processExplicitPhoneSequenceSchedules()` is the higher-level
multi-track entry point: it creates a fresh sequence session for each non-empty
track schedule, applies that same checked phone path, and executes the loaded
Megpoid Dense/Temporal/Alternate/Residual graph. The returned result preserves
the track ID and includes the event alignment, mode-0 feature matrix and final
32-channel sequence output (eight-position aligned, e.g. 520 positions for a
513-bin spectrum). It is a model feature tensor, not audio.

This is a temporary deterministic alignment policy for **already supplied phone
labels**. It is not Yamaha G2P, does not infer pronunciation from lyrics, and does
not reproduce measured per-phoneme durations. The caller must still supply the active
phone-feature layout and minimum/maximum duration values from a verified render
descriptor. A note with an empty phoneme field is rejected rather than silently
inventing a pronunciation.

## Dense input dimensions derived from the model

The Dense input width no longer needs to be supplied as an assumed value.
The selected VTB2 Dense tensor is consumed as a row-major
`[outputFeature][inputFeature]` matrix, while the normalization scale and
bias vectors establish the exact output-feature count. Android now derives:

`outputFeatures = normalizationScale.elementCount`

`inputFeatures = denseWeight.elementCount / outputFeatures`

The derivation rejects empty dimensions, scale/bias width disagreement, and
a weight count that is not an exact multiple of the normalization width.
`PreparedMegpoidRuntime.requiredPhoneFeatureWidth` exposes the resulting
model-required input width. Before Dense inference, the generated phone
matrix must match it exactly; the model-backed Dense/normalization stage is
then built from those same model-derived dimensions.

This proves the Dense tensor's matrix dimensions from its payload count and
the normalization vectors. It does **not** recover the missing phone-layout
descriptor values: category stride, preceding/following context counts,
leading-flag mode, and duration limits still require the active render-context
data. A mismatch is rejected instead of selecting a plausible layout by guess.

## Mode-0 phone descriptor representation

The native feature builder call chain now has a complete field-offset map.
`FUN_18003ab70` forwards the active render-context descriptor fields at
`+0x10`, `+0x14`, `+0x18`, `+0x1C`, `+0x20`, `+0x24`, `+0x25`
and `+0x26` into `FUN_18006c720`. Android represents these as one
`S5ApiDefaultPhoneFeatureDescriptor`, validates the category capacity,
duration bounds and context counts, and converts it to the mode-0 matrix
layout only when the mode byte is zero.

The phone-category IDs are also now grounded in the constructor path:
`FUN_180003a90` builds the 14 ordered groups and `FUN_18006c520` assigns
each group's ordinal as its numeric phone-map index. This confirms IDs 0–13
and still keeps the feature stride separate from the number of categories.

The new descriptor overloads are wired into
`PreparedMegpoidRuntime.preparePhoneInputForDense()` and
`prepareExplicitPhoneInputForDense()`. The unresolved task is no longer
the matrix field layout itself; it is obtaining the **actual descriptor
values** from the active voice/render context and proving them against a
real reference render.

Static analysis of `FUN_180056d60`, the initializer for the descriptor
passed to `FUN_18003ab70`, confirms the writes at +0x10 through +0x30:
category width, minimum/maximum duration, following/preceding context counts,
flag/layout/auxiliary bytes, two currently opaque dwords (+0x28/+0x2C), and
frame period seconds (+0x30). The Android byte parser now preserves both
opaque dwords as nullable raw values when the capture includes them; it does
not assign guessed meanings. The descriptor layout is known, and one caller's source fields
are now mapped: `Func_5fd62874` at `0x18008eeb7` supplies the category
width, duration bounds, context counts, flag bytes, opaque dwords, and
frame-period ratio from its `RBX` context object. That mapping is specific
to its descriptor base `RBX + 0xD0`; identity with the descriptor used by
the other timed-phone export paths is not yet proven. The Android runtime
therefore does not treat those values as universal per-voicebank constants.
See `S5API_VSM_FRAME_POSTPROCESSING_TRACE.md` and
`MEGPOID_RENDER_INPUT_BOUNDARY.md`.

## Active multi-part output and terminal spectrum path

The active AI Megpoid V7 output path now has an Android implementation from
the final 32-channel sequence tensor through the four-part complex accumulator
and the existing inverse-FFT/overlap-add session:

1. The native active 32-to-8 folded projection is built from the selected
   VTB2 normalizer/Dense tensors and runs over the complete source-position
   tensor.
2. The eight output planes are interpreted as four consecutive
   real/imaginary pairs, one pair for each D00 part.
3. `FUN_1800c3930` builds the per-part coordinate, distance, gain and
   rotation tables through the SSE/AVX helper routes.
4. Each part accumulates its own feature pair into a 513-bin interleaved
   complex spectrum.
5. The active carrier-history branch can then add its delayed complex
   product before the 1024-point inverse transform and overlap-add.

The separate two-plane terminal encoder remains available for the direct
complex and log-magnitude/phase descriptor modes. The native getter
`FUN_1800e6c20()` resolves to key
`d22b2750ccebc1459f7a9d9ea7186bbf`, and the selected AI Megpoid runtime
options contain boolean `true`. That option is read by
`S5MegpoidRuntimeOptionsDescriptor` and passed to
`PreparedMegpoidRuntime.processModelOutputPlanes()` for callers using the
two-plane terminal API; it does not replace the active four-part accumulator.

The active downstream output bridge is therefore present, but its input still
depends on the native note/phone-to-frame feature path and render-context
controls. A complete note-to-WAV render is not yet available.

## Model-confirmed carrier and terminal spectrum options

The selected AI Megpoid VTB2 runtime-options object contains both output
flags used by the native render-state initializer:

- `d22b2750ccebc1459f7a9d9ea7186bbf` = `true`: terminal log-magnitude /
  phase encoding at render-root byte `+0x48`.
- `66bfcc4a31ba796aca88c5eae36870fc` = `true`: carrier fusion at
  render-root byte `+0x3559`.

These are independent settings. The four-part head configuration
(`D00=4`, `D01=true`) separately derives an eight-feature output width.
The Android runtime options descriptor now exposes all three values and
maps the terminal flag to `S5MegpoidSpectrumFrameEncoding`; the prepared
runtime passes this encoding automatically to the spectral output session.

When carrier fusion is enabled, the selected VTB2 configuration contains
these optional carrier-Dense tensor records:

| Role | Metadata | Typed payload count |
|---|---|---:|
| Weights | `[2,32,1,1]` | 64 × F32 |
| Bias | `[2]` | 2 × F32 |

The native call order now establishes the roles: `FUN_1800bbf10`
constructs an input-width-by-two-output Dense descriptor;
`FUN_1800d4610` receives the 64-value `[2,32,1,1]` matrix first and the
2-value bias second. The index validates this shape and builds the
model-backed `2 × 32` Dense projection. Carrier-conditioned input creation,
history scheduling and the per-part output mix remain under implementation.

## Carrier workspace and planar history ring

The optional carrier path now has a dedicated Android workspace. Its native
buffer dimensions are read from active render context values:

- `D6C = inputFeatures × carrierPositions` (Dense input)
- `D74 = 2 × carrierPositions` (two-row carrier-conditioned projection output)
- `D80 = historySlots × 2 × spectrumBins` (carrier frame ring)
- `D86 = 2 × spectrumBins` (current carrier frame)
- `historySlots = root[0x181] + root[0x182] + 1`

The native history frame is planar, not bin-interleaved:
`[firstPlane[0..spectrumBins), secondPlane[0..spectrumBins)]`. Android's
`appendCarrierFramePlanes()` and `copyHistoryOldestToNewest()` preserve
that layout and the native write cursor. The native delayed complex multiply
uses the active carrier-position stride for the two D74 rows but consumes
only the leading spectrum-bin count from each row.

Carrier positions and spectrum bins are independent dimensions. For the
513-bin AI Megpoid spectrum, the aligned final sequence can contain 520
positions. Native copies all `32 × 520` input values into D6C, runs the
runtime `[2][32]` source matrix from root `+0x15E` against 520 positions,
and produces D74 as `[2][520]`. D80/D86 remain sized to 513 bins. The final
mix reads D74 row 0 at offset 0 and D74 row 1 at offset 520, while iterating
only bins 0 through 512.

Android's `S5MegpoidCarrierFusionBufferGeometry` now stores
`carrierPositions` and `spectrumBins` separately.
`projectCarrierConditionedFeatures()` preserves the full source-position
stride, and `accumulateDelayedCarrierFrameInto()` uses that stride to locate
the second D74 row while limiting the history multiply to the spectral-bin
count. The optional VTB2 `+0xD60` 32→2 Dense layer remains separate and is
exposed only for the native fallback sub-branch.

The source matrix and control vectors are now compiled directly from the
selected VTB2 model data. The `FUN_1800ced10` builder reads the same
`[2,32,1,1]` carrier Dense weights and `[2]` bias that populate
the optional `+0xD60` fallback descriptor, plus the 32-value
normalization scale and bias from the post-residual fallback normalizer.
The recovered fold is:

```text
sourceMatrix[r,k] = carrierWeight[r,k] * normalizationScale[k]
control162[r] = carrierBias[r] + sum_k(carrierWeight[r,k] * normalizationBias[k])
control166[r] = sum_k(sourceMatrix[r,k])
```

`S5MegpoidCarrierFusionActiveParameters` validates all four model vectors,
builds the [2][32] source matrix and both two-value controls, and exposes
copy-isolated arrays. `S5VoicebankModelPackage.prepareCarrierFusionActiveParameters()`
and `PreparedMegpoidRuntime.prepareCarrierFusionActiveParameters()` connect
that compiler to the installed voicebank. The workspace now has a model-backed
overload so callers no longer need to inject guessed source/control arrays.

The active carrier parameters, 2×K projection, affine step,
planar history ring and delayed complex mix are now connected to the
multipart spectrum path. The sequence-position count and history lag values
still come from the active render context; scale/amplitude and the independent
carrier spectrum must be supplied for each frame. The output path reaches the
Android PCM frame session, but the complete note-to-frame callback and
automatic render-context scheduling remain outstanding.

## Non-multi-part fallback output head

The non-multi-part fallback descriptors are now independently indexed from
the selected VTB2 subtree. Native population confirms a 32-channel global
normalizer followed by a biased Dense projection from 32 features to 8.
The normalization tensors contain 32 scale and 32 bias values; the Dense
weights use metadata `[8,32,1,1]` and the bias has 8 values. The epsilon
is the native float32 constant `1.0e-6`.

`S5MegpoidPostResidualFallbackTensorIndex` validates the four exact keys
and metadata, and `S5MegpoidPostResidualFallbackStage.forward()` executes
normalize → Dense, matching the fallback branch's call order. This is
available only when the native options select the fallback branch. The
installed AI Megpoid V7 has `D00=4`, `D01=true`, so its main output path
remains the multi-part head; this fallback stage is present in the model
package but is not used for that configuration.

## Confirmed Alternate branch and sequence integration — 2026-11-25

The S5API initializer reads optional VTB2 key
`119558af50f9c8919539abd8e064b287` and writes its Boolean value to render
root `+0x59`. An offline scan of the exact AI Megpoid VTB2 selected options
object found this value to be `true`; absence defaults to false, matching
the native initializer. AI Megpoid therefore selects Alternate
`FUN_1800c72d0`, not standard Banked `FUN_1800c6390`.

Android now reads that value as
`S5MegpoidRuntimeOptionsDescriptor.alternateTransitionEnabled` and exposes
the corresponding `reverseTransitionMode`. The Alternate operator
`S5MegpoidAlternateTemporalProjection` implements 2x linear interpolation,
zero-padded left/centre/right context windows, row-major GEMM and bias
broadcast. The dedicated
`S5MegpoidAlternateSequenceTransitionPipeline` executes Temporal[0..2],
Residual row 3, then Alternate[0]/Residual row 2,
Alternate[1]/Residual row 1, and Alternate[2]/Residual row 0. Each
Alternate transition doubles its sequence positions.

`S5VoicebankModelPackage.createMegpoidV7AlternateSequenceTransitionPipeline()`
assembles the checked Dense/normalization stage, three model-backed Temporal
stages, three model-backed Alternate stages and the eight residual blocks.
The sequence test checks the minimum 49 phone-position input, residual row
order, and 56 output positions after three 2x transitions.

The remaining neural-operator check is the raw VTB2 Alternate weight-axis
mapping against the native `[M][3*C]` GEMM row order. The phone-event
upstream still lacks G2P, real per-phone timing, and the actual phone feature
descriptor values. The post-residual multi-part output and final spectrum to
PCM/audio callback are also incomplete. No successful vocal render or WAV
output is claimed.

## Exact boundaries that remain

- Explicit phoneme strings stored in `VeaNote.phoneme` are now converted to timed events by equal sample subdivision. This is a deterministic temporary policy, not Yamaha's measured per-phone timing.
- Full Yamaha G2P is still not connected. The Korean implementation remains preview-only and incomplete; its output is deliberately not fed into sequence synthesis.
- The generic `S5ApiFrameModelFrameSession.processAlignedFrameBatch()` now mirrors the recovered history-prime/output-latency/tail-flush loop, but its VTMG/operator mapping to the active Megpoid VTB2 graph is unproven. It is not yet connected to the Megpoid sequence result above.
- The mode-0 feature builder needs the active render descriptor fields. Category width must be at least 14, but actual width and context counts are runtime data and are not hard-coded.
- Alternate phone-feature layout mode +0x25 != 0 is not implemented.
- The complete root render-state descriptor and automatic active workspace bindings are not yet populated; callers still supply verified frame geometry and history-lag values.
- The note/phone-to-frame path, automatic per-frame F0/theta/carrier controls, and the native carrier-source scheduling route are not yet connected to the editor's note playback.
- Differential validation against authorized native complex-spectrum and PCM reference frames is still required before enabling `SynthesisEngine.render()` or WAV export.

Consequently, SynthesisEngine.render() does not emit placeholder WAV data and EngineStatus remains unavailable until the full path has been implemented and verified on Android ARM64.

## Actual Megpoid sequence-transition tensors and selected branch

The selected AI Megpoid V7 VTB2 subtree contains three per-sequence
Alternate transition weight/bias pairs at indices 0..2. Each weight is
3,072 F32 with native metadata `[32,32,3,1]`; each bias has 32 F32
values with metadata `[32]`. The same three indices are populated for
Temporal weights/biases. The standard Banked-linear weight and bias
factories are absent from this selected Megpoid model subtree.

The native dispatcher checks render-context byte `+0x59`: zero invokes
standard `FUN_1800c6390`; nonzero invokes Alternate
`FUN_1800c72d0`. The optional model key
`119558af50f9c8919539abd8e064b287` was found as Boolean `true` in the
selected AI Megpoid runtime-options object by offline workflow run
[45590025813](https://github.com/Kmj130830/VEA/actions/runs/45590025813).
AI Megpoid therefore writes `+0x59=1` and selects Alternate.

Android reads this flag through
`S5MegpoidRuntimeOptionsDescriptor.alternateTransitionEnabled` and
constructs the model-backed
`S5MegpoidAlternateSequenceTransitionPipeline`. It executes Temporal[0..2],
Residual row 3, then Alternate[0]/Residual row 2,
Alternate[1]/Residual row 1 and Alternate[2]/Residual row 0.
The three Alternate stages each double the active position count. The
standard Banked builder is guarded and rejects this model configuration.

## Installed-package synthesis adapter and explicit-phone sequence entry — 2026-12-06

`VeaApp` now creates and retains a `VocaloidAiEngineAdapter` from the
`InstalledPackage` restored or installed at startup. The adapter receives
the already hash-verified Megpoid V7 manifest provider; its engine status
is passed into the voice selection dialog. The UI reports whether the
manifest-backed Japanese G2PA VoiceBank mode provider is bound separately
from whether an acoustic renderer is available. `EngineStatus.isAvailable`
remains false because the full renderer is still incomplete.

The adapter now exposes
`processExplicitPhoneSequences(project, voicebank, descriptor)`. It
prepares the verified Megpoid model runtime and runs each non-empty
per-track note schedule through the existing explicit-phone
Dense/Temporal/Alternate/Residual sequence graph. The result is one
`PreparedMegpoidTrackSequenceOutput` per track, containing a
`[32][positions]` feature tensor and its explicit-phone alignment record.
This is a public synthesis-engine entry point for the model sequence stage;
it is not a PCM renderer.

The method requires the actual mode-0 S5API phone-feature descriptor and
explicit phone labels already stored on the notes. It does not infer the
descriptor, synthesize G2P labels, infer native per-phone timing, populate
the live VSM G2P Note adapter, or generate the final model spectrum. The
active multi-part spectrum and carrier stages remain separate calls with
their own render-context inputs. No WAV/PCM output is claimed.


## Current integration boundary (model-first continuation)

The explicit-phone path is currently verified only through the VTB2 Dense/Temporal/Alternate/Residual sequence tensor. `PreparedMegpoidExplicitPhoneSequenceSession.process()` returns the event-level sequence output; its optional `frameAlignment` and `frameAlignedPhoneFeatureMatrix` are separate metadata/input views and are not the output of the VTMG frame-state graph.

The VTMG frame graph already has independent reusable pieces: `S5ApiFrameModelFrameSession`, `S5ApiFrameModelFrameExecutor`, `S5ApiFrameStageRuntimePlanLoader`, the initial/stage/terminal operators, and the optional `FUN_180077520` projection stack. However, the frame session requires additional native render-state inputs (frame feature vector, pitch distribution, caller prefix, parameter-history selection, side-input row selectors, native mode and terminal initialization). The existing explicit-phone sequence output is not sufficient to populate those inputs by itself. Therefore these two implemented graph segments must not yet be described as one connected end-to-end model forward pass.

Next model-only milestone: trace and implement the deterministic bridge from the explicit-phone sequence output plus the recovered frame-alignment/render-state inputs into `S5ApiFrameModelFrameSession.processProjectedFrame*()`, then feed its terminal/post-projection result into the active 32-to-8 multipart output head. G2P remains deliberately out of scope until the model forward path is complete; tests can continue using explicit phone labels.


### Note pitch-curve handoff

`VeaNote.pitchPoints` is note-relative: the piano-roll editor stores each point at `absoluteTick - note.startTick`, with pitch deviation in cents. The render scheduler previously copied only the note's MIDI pitch and dropped this curve. It now carries each point as `VsmScheduledPitchPoint(tick, absoluteSample, cents)` on `VsmScheduledNote`; the absolute sample is computed from the absolute tick using the same tempo conversion and nearest-sample rounding as note boundaries. Points are sorted by relative tick, while out-of-note and duplicate-tick points are rejected.

The curve is no longer an unknown interpolation boundary. `VsmNoteFrameCurveSnapshot.expandToFrames()` follows the recovered VSM DirectPitches rule: map points through 44.1 kHz sample coordinates with a 0.5-second render lead-in, fill each half-open frame interval with the preceding point's cents value, and write the terminal point only at its own frame. This is piecewise-constant hold behavior, not linear interpolation. `VsmComposedNotePitchFrameBuilder` then joins the note MIDI baseline and provider contribution on that absolute frame index. Two F0 views are kept separate: `copyFundamentalFrequencyHzByFrame()` is a diagnostic view that preserves a missing-pitch frame as `null`, while `copyComposedFundamentalFrequencyHz()` mirrors the render callback order by clamping the cents value to [-6900, 6200] before applying the selected model's F0 bounds. A missing DirectPitches sentinel therefore enters the render callback as -6900 cents and converts below 40 Hz without the frequency clamp. A scheduled-note integration test now carries editor pitch points through DirectPitches frame expansion, composition, pitch-control, and the per-state phase-transform consumer. The resulting Note-state lane is still separate from the timed-phone F0/gate/Gaussian inputs; matching their frame origins and binding the lane to the active VTMG frame graph remain open.


## S5API pitch-track trace findings — 2026-12-09

The focused Ghidra 12.2 static-analysis workflow completed successfully
(run [48300042459](https://github.com/Kmj130830/VEA/actions/runs/48300042459)).
Its artifact was inspected; this is decompilation evidence only, not native
runtime execution.

The recovered functions show two distinct frame-indexed arrays being
prepared from a timed-record sequence:

- `FUN_1800782e0` allocates a float array whose frame count is
  `ceil(lastRecord[+0x08] / frameStep)`. For each 0x58-byte record it
  fills the frame interval ending at `ceil(record[+0x08] / frameStep)`
  with `record[+0x50] + param_5`; the caller currently passes zero for
  `param_5`. Any remaining tail is filled from the final record's
  `+0x50` value. This is piecewise-constant expansion, not interpolation.
- `FUN_180078590` uses the same end-boundary calculation, but obtains a
  per-record 32-bit value by calling `FUN_180025850(recordSequence, index)`
  and fills each record's frame interval with that value. Its semantic
  meaning is not yet established; it must not yet be named a phone ID,
  pitch class, or F0 value.
- Their caller, `FUN_180085d10`, derives the shared frame step from an
  integer field at context `+0x50` converted to float and divided by the
  float at `+0x54`, then passes that step to both builders.
- Separately, `FUN_18003ab70` constructs frame ownership and per-frame
  event-relative timing from 7-field records. Its frame loop feeds a
  four-value side-input vector into `FUN_180076080`; this path is not
  interchangeable with either of the two arrays above.

The trace script is now being extended to decompile the orchestration caller,
the record resolver, the timed-record preparer, and the scalar/category
helpers. The exact roles and units of the two arrays remain open until those
additional functions are recovered and cross-checked against the caller's
subsequent reads.

The analysis does not connect the Note-state pitch lane to the active renderer. G2P remains out of scope.


## S5API pitch track and Gaussian tail semantics — 2026-12-09

The expanded static trace completed successfully in workflow
[48300663204](https://github.com/Kmj130830/VEA/actions/runs/48300663204).
It distinguishes the two frame-indexed tracks by following their consumers:

- The output of `FUN_1800782e0` is read as the centre frequency by
  `FUN_18006a470`. The latter builds a pitch-distribution row on the
  lower-inclusive, upper-exclusive frequency grid
  `min + i * (max - min) / width`, with each bin equal to
  `exp(-((frequency - F0)^2) / 20000)`. Its 250.66283 normalization
  factor cancels against the same baseline factor. The existing
  `S5ApiFramePitchDistributionBuilder` follows this operation order.
- The output of `FUN_180078590` comes from
  `FUN_180025850`, whose exact per-event predicate is now ported in
  `S5ApiFramePitchGateBuilder`. It uses the current and previous raw
  category ordinals, previous event end, current F0, and current source
  byte `+0x15` (working-row `+0x49`). Exact current labels
  `SIL`, `Sil`, `BR`, and `Br` return 1 immediately.
- `FUN_18003e920` appends the Gaussian distribution supplied by the caller
  and multiplies each appended bin by its separate scalar `param_5`.
  The caller supplies a frame-indexed value from the `FUN_180078590`
  output as that scale. This confirms the gate's role in the pitch-tail
  path without assigning an unverified linguistic label to the predicate.

Consequently, the Gaussian row generator remains implemented in Android,
and the source F0 field is now resolved as Hz. The app now converts the
explicit note's base MIDI pitch to the same F0 domain and expands phone-event
F0 values into a frame track with the recovered piecewise-constant
`ceil(eventEnd / framePeriod)` rule. The composed
`S5ApiFramePitchTrackBuilder.buildDistributionMatrix()` path builds the
matching frame-major Gaussian matrix for the existing projected-frame
session API.

The note-relative `VeaNote.pitchPoints` curve now has a recovered frame-domain path through `VsmNoteFrameCurveSnapshot` and `VsmComposedNotePitchFrameBuilder`. Its points are held piecewise-constantly between native frame boundaries, composed with MIDI pitch and the provider contribution, and convertible to Hz with the selected model pitch bounds. The remaining pitch-input gap is not curve interpolation; it is the verified join between this 0.5-second-lead-in Note-state lane and the separately timed 0x58 phone-event F0/gate/Gaussian inputs. The exact 0/1 gate and Gaussian matrix are prepared together by `S5ApiFramePitchInputsBuilder`. Its `gateByFrame[frameIndex]` is the scalar to pass as `pitchTailScale` to `S5ApiFrameModelFrameSession.processProjectedFrameFromPitchMatrix()`.
The earlier producer trace found the export entry referenced as data and an
external entry point, but no direct internal callers; further source-side
handoff work must follow VSM's dynamic export table and callback path.
G2P remains out of scope.


### Render callback ownership follow-up

The producer-trace run completed, but Ghidra recovered no direct call
references to `Func_417eec3e` at `0x180085d10`. This means the next
investigation must follow callback registration, function-pointer storage,
or cross-module dispatch rather than assuming a normal direct caller.
The trace script now records non-call references to the orchestration
entry and its primary symbol as well as direct callers. No event timing
or F0 conversion policy is inferred from the absence of direct calls.


## Per-event F0 and frame-track bridge — 2026-12-09

The S5API source-record float at `+0x10` is resolved as F0 in Hz by its
consumer path: it is widened into working-record `+0x50`, expanded by
`FUN_1800782e0`, then used as the centre frequency in the Gaussian pitch
row loop. `FUN_1800782e0` uses piecewise-constant event expansion with
`ceil(eventEnd / framePeriod)` boundaries; it does not interpolate.

Android now exposes `VsmPhoneEvent.fundamentalFrequencyHz` as the semantic
view of the preserved source float. `VsmNotePhoneAligner` seeds explicit
phone events with the note's base MIDI pitch converted through the existing
`S5MegpoidFramePitchConverter`. The new
`S5ApiFramePitchTrackBuilder` creates the matching frame-major F0 track and
its `buildDistributionMatrix()` helper composes it with the existing Gaussian
row builder for `S5ApiFrameModelFrameSession.processProjectedFrameFromPitchMatrix`.

The DirectPitches frame expansion and pitch-cents composition path are implemented, and `VsmComposedNotePitchFrameSnapshot.copyComposedFundamentalFrequencyHz()` converts the cents lane using the model's active pitch bounds; the native callback first clamps the sentinel to -6900 cents, which converts to a sub-40-Hz value and bypasses the F0 bounds. This still does not make the Note-state lane interchangeable with the 0x58 phone-event F0 track: their frame origins and render-state consumers need an explicit, verified join. The separate 0/1 event gate remains distinct. Explicit phone labels remain the only supported input; no G2P work was done.

Unit coverage includes MIDI-to-F0 conversion, native ceil-boundary
piecewise-constant frame expansion, nullable diagnostic F0 reporting, and a
scheduled-note pitch-point path through the pitch/phase session. The latter
validates the handoff into the phase-transform consumer with the portable
reference FFT; it does not prove 1024-point native inverse-FFT parity or
complete a final acoustic render. Android CI remains the validation source
for the test run; static Ghidra analysis alone is not runtime proof.


## Native frame-gate predicate and current-event dependency — 2026-12-09

The latest Ghidra static trace resolves `FUN_180021c50`: it performs an
exact, case-sensitive lookup in the native 14-group phone-label map and
returns the group ordinal 0..13, with 13 as the fallback. Unlike the editor
category helper `S5ApiPhoneCategoryMap.resolve()`, this native helper does
not canonicalize aliases or apply the separate `FUN_180074a50` overrides.

`FUN_180025850` receives a pair containing the 0x58-byte event-array base
and the current event index. It looks up the current event label and the
preceding event label (using category 0 when the current event is first).
The record at `base + index * 0x58` is the current event, not a trailing
sentinel. The predicate returns 1 immediately for current labels `SIL`,
`Sil`, `BR`, and `Br`. For other labels, it combines the current and
previous raw native category IDs, the previous event end time, current
event F0 at `+0x50`, and current event byte `+0x49`. When its intermediate
condition is met, it returns 0 unless the current event has a nonzero
`+0x49` byte and its exact label is not lowercase `sil`; otherwise it
returns 1. `FUN_180078590` expands that result over the current event's
frame interval using the same ceiling boundary rule as the F0 track.

The 0x58-byte event vector is prepared by a separate path:
`FUN_180007330` rewrites lowercase `br` labels to `sil`, extending a
preceding silence row when applicable. `FUN_180007cb0` first filters rows
using their original duration (threshold
`0.0010000000474974513` seconds), then assigns each retained row's end
boundary to the next retained row's start. The last retained row keeps the
original source-final end. Unlike the 0x38-byte phone-feature preprocessor,
this frame path retains `-` rest labels.

Android now implements this independently as
`VsmPhoneEventPreprocessor.preprocessFrameRenderEvents()`. The raw native
category lookup is exposed as
`S5ApiPhoneCategoryMap.resolveRawNativeGroup()`; it preserves exact
case-sensitive membership and does not run the editor alias or special
override logic.

`S5ApiFramePitchGateBuilder.buildEventValues()` ports the predicate with
native unsigned 32-bit subtraction:
`(1u < currentCategory - 2u && 1u < currentCategory - 7u) ||
(6u < previousCategory - 2u)`.
The other gate condition is first-event OR
`previousEndSeconds < currentF0Hz + 50.0`. If that combined condition is
true, the output is 1 only when current event byte `+0x49` is nonzero and
the exact current label is not lowercase `sil`; otherwise it is 0. If the
combined condition is false, the output is 1.

`S5ApiFramePitchInputsBuilder.build()` now runs the 0x58 preprocessing
once and uses that same event list to produce the piecewise-constant F0
track, the 0/1 gate track, and the Gaussian pitch-distribution matrix.
The F0 and gate tracks are checked to have identical frame counts, while
the independent phone-feature matrix retains its separate truncating frame
alignment rule. Unit tests cover break merging, original-duration filtering,
rest-label preservation, raw category lookup, unsigned category conditions,
the F0 guard, special-label overrides, frame expansion, and coupled track
construction.

The previous note describing a one-past-end sentinel dependency was
incorrect and is superseded by this indexed current-event interpretation.
G2P remains out of scope.


## Independent F0 and phone-frame counts — 2026-12-09

The native F0 expander uses `ceil(lastEnd / framePeriod)`, while the
phone-feature aligner uses a truncating conversion. These are independently
produced arrays; the F0 matrix can therefore contain a trailing frame that
has no phone-feature row. The prior
`processAlignedPhoneFrame()` guard incorrectly required exact equality
between the pitch-row count and phone alignment count, rejecting this valid
native boundary case.

The guard now verifies that the pitch matrix contains complete rows and
covers at least every phone-aligned frame. The frame loop continues to use
the phone-alignment frame index for both arrays; any extra F0 tail row is
retained but is not consumed unless the native caller advances to that
frame. The session test now supplies three pitch rows for two phone frames
and exercises both phone frames. This changes only the count compatibility
check; it does not assert that the full native orchestration loop or final
audio render is complete.


The frame session now also exposes
`processAlignedPhoneFrameWithPitchInputs()`. It accepts the coupled
`S5ApiFramePitchInputs` result directly, selects the Gaussian row using the
phone frame index, and forwards that frame's native 0/1 gate value as the
pitch-tail scale. A session test covers two phone frames with three
ceil-generated F0/Gaussian rows and distinct gate values, verifying that
both the extra F0 tail and per-frame gate survive the bridge.


## VTMG frame-input boundaries and ordering — 2026-12-09

The current VTMG caller inputs are separate native channels; they must not
be flattened into one guessed feature vector.

1. **Phone-event feature row.** The mode-0 row builder writes the normalized
   duration scalar at the descriptor-selected duration index, an optional
   two-value leading-bang flag pair, then one-hot phone categories in this
   order: centre event, preceding events oldest-to-nearest, following events
   nearest-to-farthest. The preceding/following counts and segment offsets
   come from the active phone descriptor (+0x20 and +0x1c); category width
   must accommodate the 14 native groups. This is the event row later
   selected by the independent phone-to-frame ownership map.

2. **Frame ownership metadata.** The timed-frame aligner keeps relative event
   start, normalized event duration and event-control values in separate
   frame-indexed arrays. They are not appended to the phone-event feature row.
   The total phone-frame count uses truncation of last-end/frame-step, while
   event ownership ends use the ceiling boundary. Category groups 0 and 1
   receive control -1; groups 2..13 receive the caller-supplied control value.
   Any remaining native tail uses relative start 0, duration 1 and control
   -1. The caller-side consumer wiring for these arrays is still incomplete.

3. **Main frame input.** The prepared phone-feature row is passed through two
   Dense + residual + tanh projections. The Gaussian pitch-distribution row is
   appended after the second projection, each bin multiplied by that frame's
   separate gate scalar. If the caller flag is enabled, the unscaled gate
   scalar is appended as one final sentinel. This complete vector is the input
   to history ring 0 and must match its active native feature width.

4. **Optional pre-stage contribution.** This is not part of the ring-0 input.
   The caller-owned prefix is concatenated with one selected auxiliary
   parameter-history row. A negative param8 selects the frame-index row
   directly; non-negative param8 selects its integer row and blends it with
   the frame-index row using param9 clamped to [0,1]. The optional pre-stage
   matrix projects this concatenated vector, and its output is added at the
   terminal-output boundary.

5. **Nested-stage conditioning.** Per-stage side-input row ranges are sliced
   from the source timeline matrix. Rows outside those ranges form the
   complementary +0x20 matrix input. For each frame, the stage runs inner
   history operators, then any enabled residual, then the +0x20 intermediate
   operator, then accumulates the selected side-input rows in descriptor
   order. The stage activation is applied only to the first C entries of its
   2*C scratch vector; those first C values advance to the next history ring.
   Side-input row selectors and the +0x20 frame-local input are separate
   caller values, not derivable from tensor dimensions alone.

These boundaries describe the generic S5API/VTMG implementation already
represented by the Android classes; they do **not** establish that the
explicit-phone Megpoid VTB2 sequence output has been mapped to every active
VTMG runtime field. In particular, the timed metadata arrays, prefix source,
parameter-history controls, per-stage side-input selectors and +0x20 inputs
still require native caller-side binding evidence. No fields are synthesized
or padded to force the two model graphs together. G2P remains out of scope.


## Timed-frame metadata consumer audit — 2026-12-09

A source-level audit now distinguishes the metadata producer from its current
Android consumers:

- `S5ApiTimedPhoneFrameAligner.align()` produces four frame-indexed arrays:
  `eventIndexByFrame`, `relativeStartSecondsByFrame`,
  `eventDurationSecondsByFrame`, and `eventControlByFrame`.
- `S5ApiFrameAlignedPhoneFeatureMatrixBuilder.build()` reads only
  `eventIndexByFrame` to gather the selected event feature row. It does not
  read the three timing/control arrays.
- `S5ApiFrameModelFrameSession.processAlignedPhoneFrame()` uses the
  alignment for frame-count and frame-index validation, then forwards the
  selected phone feature row and the selected Gaussian pitch row. It does not
  forward relative start, event duration, or event control to the frame
  executor.
- `S5ApiFrameModelFrameExecutor.execute()` accepts pre-stage prefix,
  parameter-history selection, stage side-input row selectors and the
  optional initial residual as separate caller inputs. It does not receive
  the timed-alignment object.
- `S5ApiFrameStageScratchPlan` keeps the +0x20 intermediate input separate
  from side-input matrices; each side-input row index is supplied independently
  to `S5ApiFrameStageSequenceExecutor.execute()`.

Therefore the current Android path consumes the frame-to-event ownership map
but does not yet bind the remaining timed metadata to the VTMG frame graph.
The four-value side-input mentioned in the native `FUN_18003ab70` loop must
not be equated with these arrays by count or naming alone. The next native
evidence target is the exact caller-side setup at the `FUN_18003ab70`
callsite(s) for `FUN_180076080`, including register/stack arguments and the
subsequent reads of each value. The focused Ghidra trace has been extended to
record the call inventory and any direct frame-executor argument window from
that outer function.

No metadata is appended to the frame feature vector in this step, and no
placeholder defaults are introduced. G2P remains out of scope.


## Native timed-phone frame-input suffix — 2026-12-09

The focused Ghidra report from frame-stage workflow
[48312502113](https://github.com/Kmj130830/VEA/actions/runs/48312502113)
recovers an additional frame-input construction step inside
`FUN_18003ab70`. In the timed-phone path that prepares a row for
`FUN_180076080`, the caller:

1. Selects the event-level phone-feature row using the frame's event-owner
   index.
2. Copies that complete phone-feature row to the beginning of the frame input.
3. Appends four float32 timing/control scalars in this exact order:
   - adjusted relative-start divided by the selected duration;
   - one minus that ratio;
   - one minus `tanhf(relativeStart * 10)`;
   - `tanhf((relativeStart - eventDuration) * 10) + 1`.

The adjustment is driven by the frame's relative start `u`, event duration
`d`, and event-control scalar `c`. The recovered scalar branch is:

```text
adjustedStart =
    u                                      if c <= 0 or d <= 0.4 or u <= 0.09230769
    (u - 0.09230769) *
      (0.030769259 / (d - 0.27692306 - 0.09230769))
      + 0.09230769                         if u < d - 0.27692306
    0.4 - (d - u)                          otherwise

selectedDuration = d if c <= 0 else min(d, 0.4)
ratio = adjustedStart / selectedDuration
```

The event-owner index, relative-start and duration arrays, and event-control
array are separate native intermediates. Their roles are now distinguished:
the owner index selects the phone row, while the latter three arrays generate
the four-value suffix. The suffix is appended after the phone row; it is not
a replacement for the phone feature vector and must not be confused with the
Gaussian pitch tail used by the separate `FUN_18003e920` projection wrapper.

Android now provides
`S5ApiFrameTimingControlFeatureBuilder.appendSuffix()` and
`S5ApiFrameAlignedPhoneFeatureMatrixBuilder.buildWithNativeTimingControlSuffix()`.
The original `build()` API is unchanged and continues to return phone rows
without the suffix. Tests cover the exact suffix order, non-positive-control
branch, positive-control clamp branch, positive-control interpolation branch,
and frame-count mismatch rejection.

This is a recovered generic `FUN_18003ab70` frame-input path. It is not yet
automatically selected by `S5ApiFrameModelFrameSession`: the two context
flags at descriptor offsets `+0x34/+0x35`, the pointer identity between the
timed-phone export descriptor and its writer, and the relationship of this
generic frame graph to the installed AI Megpoid VTB2/VTMG execution path still
need to be proven. The new builder therefore remains an explicit entry point;
no suffix is silently injected into the separate projected-frame API. Native
`tanhf` and Android libm results still require differential numeric testing.
G2P remains out of scope.


### Native timed-phone batch entry point

The explicit native timing-suffix preparation is now connected to the
prepared generic frame session through
`S5ApiFrameModelFrameSession.processAlignedPhoneFrameBatchWithNativeTimingControls()`.
It gathers the `FUN_18006c720` event row selected by
`eventIndexByFrame`, appends the four recovered timing/control values, and
passes the resulting frame-major matrix to the existing
`processAlignedFrameBatch()` history-prime, output-latency and tail-flush
loop. The API remains explicit; callers must select this path only when their
active native descriptor/route requires the timed-phone suffix.

The regression test exercises a two-event/two-frame matrix with one history
prime tick and one output-latency tick, checks that exactly two output frames
are retained, and verifies that the persistent input/stage history cursors
advance for all four native ticks. This validates Android-side orchestration
and dimensions, not numeric equivalence to an executed Yamaha DLL.


## Render descriptor optional submodels and always-initialized frame state — 2026-12-10

The alternate `analysis/rnn-callsite-contract` trace was compared with the
model-object-tree trace and the timed-frame caller disassembly. It resolves
the descriptor initializer `FUN_180056d60` beyond the earlier flag-offset
observation.

`FUN_180056d60` stores its two Boolean arguments at descriptor bytes
`+0x34` and `+0x35`. Their initialization branches are separate:

| Descriptor field | Native initialization | Role inside `FUN_18003ab70` |
|---|---|---|
| `+0x34` | When true, initialize the optional child at `+0x38` through `FUN_180060270`. | Runs the optional `+0x38` pre-pass. If `+0x35` is false, that pre-pass output becomes the selected phone-feature matrix. |
| `+0x35` | When true, initialize the optional child at `+0x260` through `FUN_180056f40`. | Selects the alternate feature-preparation branch, which calls `FUN_18003e540` with the `+0x260` child. |
| Always initialized | `FUN_180060270` is also called unconditionally for the child at `+0x3E8`, after the two optional branches. | This is a separate frame-model state; it is not the `+0x38` or `+0x260` optional child. |

The two flags are not established as mutually exclusive. When `+0x34`
is true, its pre-pass is executed before the later `+0x35` selection.
Consequently, the `+0x35` branch can select the `+0x260` path even when
the earlier `+0x38` pre-pass has run. The Android implementation must keep
these as two explicit descriptor flags rather than collapse them into one
enum or infer one from the other.

The two constructor callers derive the flags from configuration-object
lookups, not from hard-coded constants:

- `Func_47a12a73` stores the results of `FUN_18004e3b0` and
  `FUN_18004e1e0` at parent offsets `+0xF10` and `+0xF11`, then passes
  those bytes to `FUN_180056d60` for the descriptor at `+0x288`.
- `Func_5fd62874` obtains the same two Boolean lookup results at
  `+0xCE0` and `+0xCE1`, then passes them to `FUN_180056d60` for
  the descriptor at `+0xD0` when its `+0xCE4` mode is zero.

The lookup helpers use opaque 128-bit property identifiers. The native
trace records the constants in their four-word order:
`FUN_18004e3b0` uses
`69d61aca / 6f87b961 / 8d4c65b9 / 560cb5be`, and
`FUN_18004e1e0` uses
`9f174dc2 / b1ab89f9 / 6f4577e1 / 7d5e568a`.
Their human-readable property names and the actual Boolean results for the
installed AI Megpoid descriptor have not yet been recovered. Therefore this
trace identifies which optional children exist and how they are selected,
but does not assign product-level meanings to the two properties.

The timed-phone frame loop uses the separate `+0x3E8` state. In the
outer frame caller, the pointer formed from the descriptor base plus
`0x3E8` is passed as the `FUN_180076080` state argument at the recovered
call sites; `FUN_180077520` follows on the output-producing loop. The
four-value timing/control suffix described above belongs to this main
frame-input loop. It must not be redirected to the optional `+0x38` or
`+0x260` child simply because those children are initialized by the same
descriptor constructor.

This resolves the static roles of the three child states and narrows the
remaining question: the Android path still needs the selected AI Megpoid
descriptor's two Boolean lookup results and a proven mapping between the
`+0x3E8` generic frame-model weights and the active VTB2/VTMG runtime
weights. Static disassembly and successful Android CI do not prove that
weight mapping or a rendered waveform. G2P remains out of scope.


### Object-valued source of the always-initialized frame child

A follow-up argument audit now resolves the object passed to the unconditional
`+0x3E8` child initializer for both descriptor constructors.

In `Func_47a12a73`, `FUN_18004c950(local_c90, plVar29)` performs an
object-valued lookup using qword initializer constants
`0xf614fc20c688ac0e` and `0x946c958004874245`. `FUN_18001acc0` formats
four uint32 words in memory order, so the actual direct-property lookup key
is `c688ac0ef614fc2004874245946c9580`. The helper checks that the selected
value has native object type 5, extracts its object payload and writes the
result to `local_c90`. The call-site stack setup at `180089133` passes
`&local_c90` as argument 7 to `FUN_180056d60`. The callee forwards that
argument as the model-object argument to
`FUN_180060270(descriptor + 0x3E8, object, sharedContext, flag, 0, 0)`.

The second constructor, `Func_5fd62874`, repeats the same
`FUN_18004c950` lookup from its config object. Its call-site setup at
`18008eeb7` passes the resulting `local_6b8` object as argument 7 to
`FUN_180056d60` for the descriptor rooted at `+0xD0`. Thus both
constructor routes feed the same opaque object-valued property into their
separately initialized `+0x3E8` child.

This establishes the configuration-object source and the parameter handoff;
it does not reveal the property's display name or its installed Megpoid
value. `FUN_180060270` then parses the supplied object through additional
opaque nested keys (including
`295c40d43c77d931-98fee8a1d75d9713` and
`d6f47385a3ed3e7b-39fb7b6ca48ac9ab`). Their relationship to the nine
named VTMG tensors and to the active VTB2 sequence tensors is still
unproven. No Android weight mapping is added on the basis of key proximity
or equal dimensions. G2P remains out of scope.


### Generic frame-tree schema handoff

The object above is passed to `FUN_180060270`, whose root-property
lookups include the same opaque identifiers represented by Android's
`S5ApiFrameModelPropertyKeys`: the initial operator bank, stage-object
array, pre-stage enable flag/operator, auxiliary-history dimensions and
values, final output width, and per-stage inner/side/terminal objects.
This provides a direct schema-level link between the native
`+0x3E8 -> FUN_180060270` initialization path and the generic Android
`S5ApiFrameModelTreeIndex` parser.

The link is intentionally limited to the generic frame-tree schema.
`S5ApiFrameModelTreeIndex` can describe the frame graph loaded by this
child, but the shared configuration property identifier
`c688ac0ef614fc2004874245946c9580` has not been resolved to an asset
filename or named VTMG layer set. The nine named layers
(`pre1` through `linear`) remain a separately indexed tensor collection;
the available static evidence does not yet prove that their tensor payloads
populate the generic frame-tree operator banks or stages. No cross-graph
tensor binding is added until object-path and tensor-identity evidence is
available.


### Active Megpoid package wiring audit

A source audit of `S5VoicebankModelPackage` and
`VocaloidAiEngineAdapter.prepareMegpoidRuntime()` confirms the present
integration boundary:

- The installed Megpoid package exposes the VTB2 singer tree, the selected
  residual-runtime configuration subtree, runtime options, VTB2 residual
  block tensors, and the nine named VTMG layer tensors.
- `prepareMegpoidRuntime()` compiles the nine named layer parameters and
  eight residual blocks and returns the explicit-phone sequence runtime.
  It does not currently resolve the object-valued
  `c688ac0ef614fc2004874245946c9580` field, construct an
  `S5ApiFrameModelTreeIndex`, or create an `S5ApiFrameModelFrameSession`.
- `SynthesisEngine.render()` still stops after model preparation and throws
  `UnsupportedOperationException`; it does not write a WAV or placeholder
  audio.

Therefore the native `+0x3E8` object handoff and the Android generic
frame-tree parser now have a matched schema contract, but they are not yet
bound into the active AI Megpoid sequence pipeline. The remaining source
identity question is which model context is selected from the initial tree for the installed
Megpoid mode, and whether that context contains the VTMG tensors, separate
generic frame operators, or both. The installed mode value and selected
object path must be confirmed before adding a package accessor or connecting
the frame session. This prevents treating an available generic executor as if
it were already part of Megpoid's render path.


## Native +0x3E8 frame-object extraction bridge — 2026-12-10

A focused re-read of `Func_47a12a73` corrects the original source-object
assumption. The value passed to `FUN_18004c950` is not unconditionally the
initial model-tree root:

1. The initializer first obtains its model-tree root in `plVar29`.
2. It derives the render/model mode at owner offset `+0x20`.
3. For modes 2 and 3, it selects and unwraps the direct child whose key is
   `6dbe9f75292d82b3cc6c57bd65089b20`, storing it in `local_df0`.
   For other modes, `local_df0` remains the original root.
4. The context traversal later assigns `plVar29 = local_df0`, then calls
   `FUN_18004c950(local_c90, plVar29)`.
5. `FUN_18004c950` performs the direct object-valued lookup for
   `c688ac0ef614fc2004874245946c9580`. That object is forwarded as argument
   7 to `FUN_180056d60`, then to the unconditional `+0x3E8`
   `FUN_180060270` child of the `+0x288` descriptor.

The mode-child key is recovered from `FUN_180023760`'s four uint32 lookup
words. The second constructor `Func_5fd62874` also selects this same child
on its separate `+0xCE4 == 0` branch before doing its frame-object lookup.
That constructor has a different mode predicate and is not collapsed into
the primary descriptor's integer mode rule.

Android now represents the primary descriptor's mode selection in
`S5MegpoidFrameModelTreeSource.selectPrimaryDescriptorContext()`:
modes 2/3 select the exact child; other mode values retain the supplied root.
`extractForPrimaryDescriptor()` then performs the direct lookup for
`f614...` and checks that its value is an object.
`buildIndexForPrimaryDescriptor()` passes the extracted object to the
existing `S5ApiFrameModelTreeIndex.from()` parser. The lower-level
`extractFromSelectedModelContext()` remains available when a caller already
has the native-selected context.

Tests cover root selection for modes 0/1 and an out-of-range non-2/3 mode,
child selection for modes 2/3, a nested same-key decoy, and missing-key,
wrong-type and missing-mode-child errors. They validate the selector logic,
not the actual mode value stored by the installed AI Megpoid model.

The selector is not wired to `S5VoicebankModelPackage` or
`prepareMegpoidRuntime()` yet: the active descriptor route and its actual
mode value must be obtained from the installed model/context before enabling
this path. The extracted generic frame-tree schema is still distinct from
the nine named VTMG layers and the VTB2 sequence graph until tensor identity
and execution mapping are proven. No frame session is automatically run and
no audio/WAV is claimed. G2P remains out of scope.


## AI Megpoid V7 primary frame-model mode and actual object shape — 2026-12-10

The latest focused render-root trace from workflow
[48495348573](https://github.com/Kmj130830/VEA/actions/runs/48495348573)
resolves the primary descriptor's mode for the hash-validated supplied
AI Megpoid V7 VTB2 model.

- `FUN_180023600` generates the direct root-property key
  `0f457de4deea73b586c1096a67f5043d`. The value in the supplied VTB2 is
  the string `2f9585e327df5df9eaffdbabc4b52d8b`.
- `FUN_180025ec0` generates that exact comparison string. In
  `Func_47a12a73`, the third comparison assigns mode `3`; the first and
  second comparison helpers assign modes `1` and `2` respectively.
  Thus this model's primary descriptor mode is **3**, not merely one of the
  possible child-selecting modes.
- Mode 3 selects root child
  `6dbe9f75292d82b3cc6c57bd65089b20`. Under that object, the native
  frame-model property is
  `c688ac0ef614fc2004874245946c9580`.

The actual frame-model JSON object has five root members: its nested frame
configuration (`3c77d931295c40d4d75d971398fee8a1)), the initial operator
bank, the nine-entry stage array, and two one-row auxiliary arrays. Its
nine stages each contain the required inner-operator bank and terminal
operator object; the optional stage side-input object is absent.

The nested configuration has the native values:
- pre-stage enabled: `false`, key
  `2bda8ad1874fcc22079343164f287567`;
- auxiliary-history column count: `0`, key
  `b959502c5863dab8618aad0a2fd25076`;
- auxiliary-history row count: `0`, key
  `b6cb2eef989a98b86bc28bcbaf1cc4d1`;
- final output-vector width: `128`, key
  `731aacbf65e8845bb02f662f0b402053`.

The Android `S5ApiFrameModelTreeIndex` has now been corrected to read those
four scalar settings from the nested configuration object, while keeping
the initial operator bank, stage array, optional pre-stage object and
conditional auxiliary-history payload at the frame-model object's root.
The previously reversed key strings for the pre-stage flag and history
dimensions have been replaced with the actual native lookup-key word order.
Tests now include a Megpoid-shaped object with nine stages, no side-input
objects, disabled pre-stage, zero history dimensions and output width 128.

This completes the mode-selection and JSON-schema selection for the
hash-validated AI Megpoid V7 model. It does **not** yet decode or compile the
generic frame graph's inner/terminal operator banks, construct the
`S5ApiFrameModelFrameSession`, or prove equivalence to the active VTB2
Dense/Temporal/Alternate/Residual sequence graph. No audio/WAV output is
claimed; G2P remains out of scope.


## Megpoid generic frame graph: native geometry, operator banks and session assembly — 2026-12-10

The mode-3-selected `c688ac0ef614fc2004874245946c9580` object has now
been decoded against the generic `FUN_180060270` frame constructor schema.
Its nested configuration includes the native geometry descriptors, including
the packed integer delay vector `b028f94998d330bc643746f7a453feed`.

For the hash-validated AI Megpoid V7 model, the recovered geometry is:

| Native value | Value |
|---|---:|
| Initial operator count | 1 |
| Initial input feature width | 418 |
| Stage channel width C | 64 |
| Inner operators per stage | 3 |
| Final output-vector width | 128 |
| Stage count | 9 |
| Stage delay steps | `[1,2,4,8,1,2,4,8,1]` |

The delay vector is stored as `*S32` and is decoded through the typed integer
tensor decoder. It is validated against the nine-element stage array. Since
the native timed-phone path appends four timing/control scalars to this
418-wide initial input, the event-owned phone feature row must be exactly
414 features; `S5VoicebankModelPackage.buildNativeTimedPhoneFrameInputs()`
checks that width before it appends the suffix. The history workspace builder
now uses the native formula already traced in
`FUN_18005cba0`: initial ring capacity is next-power-of-two(initial operator
count), and each stage ring capacity is
next-power-of-two((innerOperatorCount - 1) * stageDelayStep + 1).
This gives stage capacities `[4,8,16,32,4,8,16,32,4]`; every stage ring stores
64 values with stride 64. The initial ring stores 418 values with stride 424.

The actual operator objects contain packed F32 tensor members under the
canonical hashed parameter names:
- `weight`: `30c16498ff30815c43d58f610a91f938`;
- `bias`: `c169d8ef47cc23f097ff312d08a6f829`.

The initial bank contains one 64-by-418 weight matrix and a separate 64-value
bias tensor. Every stage-inner object contains three 128-by-64 weight
matrices and a separate 128-value bias tensor. Every terminal object contains
one 128-by-64 weight matrix and no bias member. The generic native
`FUN_18001e360` factory's recovered matrix path consumes the weight member;
the separate bias values are indexed and retained, but no bias-add operation
is inferred from their presence.

Android now has:
- `S5ApiFrameOperatorTensorIndex` for the actual hashed weight and optional
  bias members;
- `S5ApiFrameModelNativeGeometry` for the native dimensions and stage delay
  vector;
- `S5ApiFrameModelOperatorBankPreparer` for initial, inner and terminal
  `BlockMatrix32/16` banks;
- `S5ApiFrameModelOperatorBanks.createInitialOperators()` and
  `createRuntimePlans()` to adapt those banks to the existing stateful
  frame executors;
- `S5VoicebankModelPackage.createNativeFrameModelSession()` to assemble a
  persistent generic frame session from the selected AI Megpoid package.

The supplied model has no stage side-input objects. The current preparation
path rejects a frame tree that does contain one rather than silently
discarding its `+0x28` descriptors or `+0x20` complement matrix. The package
session entry point also requires the caller to provide
`nativeTerminalMode`: this controls terminal `+0x28` overwrite versus
`+0x30` accumulation and is distinct from the model-context mode 3. It does
not guess final activation flags or the initial terminal output vector.

This completes model-context selection, native frame-tree indexing,
frame-history layout derivation, matrix weight decoding and generic session
assembly for the selected frame object. It does not yet establish the full
voice synthesis route from phone frames through the separate VTB2
Temporal/Alternate/Residual sequence graph, the final acoustic output-domain
conversion, or a verified WAV. The session's 128-wide terminal output remains
a generic frame feature vector until that final conversion is traced and
implemented. G2P remains paused.

## Model-native phoneme category use in the scheduled-note session — 2026-12-18

## Explicit-phone VTB2 sequence to PCM orchestration — 2026-12-19

`S5MegpoidModelOperatorPreparation.processExplicitPhoneScheduleToPcm()`
now composes the already implemented model-selected AI Megpoid V7 VTB2
path in one stateful call:

1. Scheduled notes with explicit phone labels are aligned and prepared with
   the selected model-native phone-category index.
2. Dense + global normalization, the three Temporal stages, the three
   Alternate reverse transitions and all eight residual blocks produce the
   feature-major `[32][positions]` sequence output.
3. The active 32-to-`D00*2` projection creates the eight multipart feature
   planes for the selected `D00=4` route.
4. The caller-supplied per-frame modulation rotates/accumulates those planes
   into the native one-sided complex spectrum.
5. When carrier fusion is enabled, the caller must provide the separate
   same-frame carrier source/history values and workspace; the prepared
   carrier parameters are injected when the frame has not supplied them.
6. The checked inverse real FFT/overlap-add session returns one PCM block.

The entry point validates the schedule rate, phone-row width, minimum
residual-history input length, predicted final sequence position count,
multipart modulation shape, FFT/bin geometry and carrier workspace geometry
before advancing the stateful sequence path. The exact predicted sequence
position count comes from the configured Temporal/Alternate operators, not a
hard-coded 520. The output wrapper retains a defensive copy of the returned
PCM samples and the originating phone/sequence result.

The companion
`processExplicitPhoneScheduleToPcmWithPitchControls()` overload builds the
native multipart coefficient table directly from VTB2 runtime options and
the caller's current `fundamentalFrequencyHz` and `thetaCenterRadians`.
It uses the installed model's part count, frequency step, D02/D03 thresholds
and optional gating flags; it does not infer either frame control.

The sequence session reuses the same residual pipeline owned by the prepared
operator bundle. `resetHistories()` resets that state and the separately
prepared generic frame session; callers can also pass their output/carrier
sessions and workspace to reset their utterance-local overlap/history state.

**Scope remains deliberately limited to the proven VTB2 branch.** The caller
must supply the current frame's multipart modulation and, when enabled, the
carrier inputs; this method does not invent `F0`, `theta_ctr`, carrier
spectrum or the carrier Dense source vectors. It does not use the shared
VTMG `pre1/pre2/conv1..3/cond1..3/linear` projections or the separate
`+0x3E8` generic nine-stage frame model because the native descriptor/dataflow
mapping between those graphs and the VTB2 sequence output is still not
established. The public `SynthesisEngine.render()` therefore remains
unavailable pending those upstream controls, graph identities and
end-to-end WAV/reference-render parity.


The PreparedMegpoidRuntime.createExplicitPhoneSequenceSession() factory
now injects the category index parsed from the selected Megpoid VTB2 context
into PreparedMegpoidExplicitPhoneSequenceSession. When present, that
session uses the same S5MegpoidNativePhoneCategoryIndex for both event-level
one-hot phone feature rows consumed by the Dense input stage and the timed-
frame control gate, which tests whether the resolved native category ID is
0 or 1.

The generic standalone session constructor keeps its previous compatibility
mapping when no model-native index is supplied. This avoids changing callers
that are not bound to the Megpoid package.

Regression tests cover a model-specific remapping (a to category 0) across
both the Dense row and timed-frame control, plus preservation of the literal
Japanese nasal label N-backslash through note parsing, feature preparation
and frame alignment. The category resolver's native ASCII filtering maps
that spelling through the model key N; the event label itself is not rewritten.

This closes the category-table mismatch in the event-level explicit-phone
sequence path. It does not connect the separate generic VTMG frame-model
session to the VTB2 sequence output, nor prove a waveform/PCM route. G2P
remains paused.
