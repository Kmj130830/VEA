# VEA continuation state

Last updated: 2026-12-31
Repository: https://github.com/Kmj130830/VEA
Active branch: `work/vtmg-projection-native-bridge`
Integration base: `work/megpoid-runtime-integration`
Tracking PR: #13 (Draft; do not merge unless the user explicitly asks).

## User-directed development constraints

- Continue incrementally. Keep each change narrow and avoid large unrelated batches.
- Prioritize the built-in Megpoid model and the synthesis path before broader voicebank support.
- The intended order remains voice connection, then synthesis, then editor/detail work.
- Defer G2P implementation until the model is complete.
- Japanese Vocaloid phoneme spelling must be preserved exactly. The Japanese ん phoneme used in this project is `N\` (ASCII backslash after N), not a yen-sign character.
- Check relevant branches for prior implementation/reference before introducing a parallel design.
- Report approximate whole-project and synthesis progress, while clearly distinguishing estimates from verified end-to-end output.

## Current project state (approximate)

- Overall VEA: about 66%.
- Known AI Megpoid model-operator parameter preparation: 100% of the seven currently identified domains; this is not the same as a verified connected forward graph.
- VTB2 sequence-model target: about 79%. The model-backed Dense/normalization/Temporal/Alternate/Residual sequence, active multipart projection/PCM route, explicit temporal→alternate position plan, and pre-mutation 513-bin output-geometry validation are implemented. Native numerical parity, model-window provenance and the full render-state/pitch-control schedule are not yet verified.
- Pitch/phase connection target: about 82%. VSM pitch-window → pitch/F0 → raw phase/theta history → typed multipart modulation is connected; the native phase-track gate is model-bound. The per-state FFT can now select a composed positive 1024-point forward real-FFT path (F170 → 1024 staged core → B930 → real-spectrum join) via an explicit runtime factory; portable FFT remains the default until vendor numeric parity is proven. B620 downstream-consumer parity and aligned native plan ownership remain open.
- Note-to-WAV route: about 46% as an overall project milestone. The native inverse FFT can now be selected through the output overlap-add session, but full native descriptor parity, complete frame scheduling and end-to-end PCM/WAV validation remain absent.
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

## Direct native interpolation weights — 2026-12-19

Added `S5MegpoidNativeInterpolationWeightsBuilder.buildDirect()` for the
non-recursive branch of `FUN_18012B620` (state mode byte +0x8C is zero).
The code follows the scalar decompilation:

- Clamp the frequency denominator input to at least `1.0e-5`, but retain the
  separate positive-frequency gate (`frequency <= 0` yields zero).
- Compute `frequencyLimit = floor((geometryScalar * 0.5) / safeFrequency)`.
- Compute `sqrt(2 / max(frequencyLimit, 1))) normalization.
- For shape count < 2, calculate the two-cosine / doubled-sine ratio with the
  native `1.0e-6` denominator threshold.
- For shape count >= 2, calculate the native tap count and generalized sine
  ratio, including its small-denominator fallback.
- Apply the normalization and `0.1` gain, then multiply by the per-output
  float vector at native state +0x08. That vector remains semantically opaque.

The native direct path multiplies a float result by the normalization first,
then applies its `0.1` literal and positive gate before storing float output.
The Android helper preserves this float/double precision boundary. The
recursive branch (mode byte +0x8C nonzero), its alternate output pointer, and
its two double recurrence coefficients are not part of this implementation.

New unit tests cover the single-shape branch, generalized multi-shape branch,
small-denominator fallback, empty tap range, zero-phase singularity,
non-positive frequency gate, multiplier application, and malformed inputs.

Commits:
- `b1a85c7`: add direct interpolation weight builder.
- `ca9c7b5`: add direct interpolation tests.
- `fa14766`, `8723547`, `efce229`: preserve the native gain precision and signed integer controls.
- `e62722b`: correct a previous phase-difference test expectation; native output is left-aligned to the computed history start and earlier negative indices remain zero.
- Current helper/test validation is pending.

## Recursive native interpolation recurrence — 2026-12-19

Ghidra output for `FUN_18012B620` confirms the recursive branch when the
mode byte at state +0x8C is nonzero:

- Per-position raw kernel values are written to the alternate output buffer
  at +0xA0; unlike direct mode, they are not multiplied by the +0x20 input
  vector at this point.
- The recursive branch then writes the filtered result to the ordinary
  transform scratch buffer at +0x48.
- Both recurrence histories are zero-initialized per transform invocation.
- For each position:
  `acc = (rawKernel + previousRawKernel) * coeffA + previousAcc * coeffB`.
- Coefficients are the two Double values at +0x90 and +0x98.
- Native casts `acc` to Float, then multiplies by the corresponding +0x20
  input-vector element.
- The scalar routine and unrolled batch routine use the same dependency
  order. Batch processes four positions at a time and uses a scalar tail.

Added `S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive()`.
It reuses the direct scalar kernel generation for the unmultiplied values,
then returns the +0xA0 raw-kernel buffer, a Double accumulator trace, and the
final Float weighted output separately. It validates finite coefficients and
relies on the shared kernel stage for array-size and finite input validation.

New tests verify a three-sample recurrence against expected Double accumulator
values, Float output conversion/multiplication, zero-history initialization
for each invocation, and rejection of non-finite coefficients.

Commits:
- `440b74b`: add recursive interpolation recurrence.
- `b24e434`: test recursive recurrence and per-call reset.
- `ed96d43`: match native normalization promotion/rounding order.
- Current Push/PR validation for this recursive addition is pending.

The previous direct interpolation and phase-difference fix had successful
Push and PR runs:
- [Push 50449840641](https://github.com/Kmj130830/VEA/actions/runs/50449840641)
- [PR 50449842593](https://github.com/Kmj130830/VEA/actions/runs/50449842593)

### Recursive recurrence validation refinement

The recursive test now covers vector lengths 1 through 7. For each size it
compares the builder against the exact sequential recurrence using the
Float-stored raw kernel, Double accumulator, Float cast, and per-sample
multiplier. This covers lengths shorter than one four-wide batch, exactly
four values, and the scalar tail after four values without introducing SIMD
implementation code.

The expected accumulator trace in the three-value test was also corrected to
derive from the Float values stored in the native alternate buffer, not from
unrounded trigonometric intermediates.

Additional commit:
- `15fba40`: verify Float storage and recurrence scalar tails for lengths 1–7.

## One-sided spectrum handoff — 2026-12-19

The scalar `FUN_18012B620` decompilation confirms that after
`FUN_180040630` it copies `fftSize / 2 + 1` complex Float bins from the
state +0x48 result area to the caller. The byte length is binCount * 8.
When state byte +0x80 is set, both Float components at odd bin positions
1, 3, 5, ... have their sign bits XORed with `0x80000000`. This preserves
every non-sign bit, including NaN payload bits.

Added `S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum()`. It copies
only the one-sided complex-bin prefix, leaves even bins unchanged, flips
both real and imaginary sign bits on odd bins only when requested, and uses
raw Float-bit operations so signed zero and NaN payload bits match native XOR.
It validates a positive FFT size and sufficient source length.

Tests cover even/odd FFT sizes, output copy length/ownership, odd-bin signs,
raw NaN payload and signed-zero handling, and invalid source dimensions.

Commits:
- `c9841f2`: add one-sided spectrum handoff helper.
- `404b5b0`: test one-sided spectrum handoff.
- `16f6b97`: expand Ghidra trace to include the FFT executor and render-state caller.

The B620 call and the successful decompilation of `FUN_180040630`
clarify the executor fields:
- +0x38: transform-executor object passed as argument 1; its own +0x08
  selects plan/twiddle tables.
- +0x40: address of the second-argument context object.
- +0x48: Float work-array pointer stored in that context at +0x08; the
  executor transforms this array in place and B620 copies its one-sided
  complex result afterward.
- +0x30: still unassigned by these callsites.
Allocation and ownership lifetimes remain open. The recursive raw-kernel
buffer at +0xA0 is separate.

## Transform executor call contract — 2026-12-19

The added Ghidra target `FUN_180040630` resolved the B620 call arguments.
The state +0x38 object is passed as executor argument 1; the executor reads
its +0x08 field to select a transform plan. State +0x40 is passed as the
second-argument context address, and the executor reads the actual Float work
array through context +0x08 (state +0x48). The transform modifies that array
in place; B620 then copies the one-sided complex bins from the same state
+0x48 pointer. B620 invokes executor mode 0.

The helper itself calls a lower-level transform primitive and performs
additional real-spectrum packing/postprocessing for mode 0. This means the
Kotlin spectrum handoff is only the final copy and odd-bin flag stage, not an
implementation of the FFT executor.

Evidence artifact:
- Workflow `50450570395` succeeded; artifact `VEA-S5API-pitch-track-trace`
  ID `17293644470`, containing decompilation of `FUN_180040630` and
  `FUN_1800C7AD0`.

## Latest verification and allocation-trace expansion — 2026-12-19

The spectrum-handoff implementation and tests are validated:
- Push workflow `50450784337` passed on commit `5280f97acfbd0c7dabbe9dddca399bc90e35f18b`.
- PR workflow `50450786441` passed on the same commit.
- Those runs include the recursive interpolation implementation, one-sided
  spectrum copy, odd-bin sign-bit XOR, and associated unit tests.

The Ghidra target list has now been extended with:
- `FUN_180082A30`: low-level transform primitive selected by the executor.
- `FUN_18012B150` and `FUN_18012B4A0`: nearby transform helpers to inspect
  for plan/workspace setup and ownership.
- `FUN_18012C740`: another caller of the configured transform executor.
- `FUN_1800AEC40`: outer caller of the raw phase producer.

The focused static-analysis workflow is currently running:
- [Ghidra run 50452992764](https://github.com/Kmj130830/VEA/actions/runs/50452992764)
- It downloads/extracts the same supplied Editor.zip module and runs Ghidra
  12.2 headless; no target binary is executed.
- No allocation/lifetime conclusion is claimed until its artifact is read.

Current branch commit after trace expansion: `5ba6831`.
The latest Android workflow for that script-only change is in progress; the
last fully verified Android build remains head `5280f97`.

## Inverse-transform frame normalization — 2026-12-19

The expanded static report shows that the main `FUN_1800C7AD0` render loop
eventually calls `FUN_18012C740` after the per-state phase transform outputs
have been assembled into the inverse-transform input spectrum. C740 copies
the one-sided spectrum to its own work array, optionally flips odd-bin signs,
calls `FUN_180040630` in mode 1, divides the first `fftSize` Float samples
by `float(fftSize)`, and then performs an overlap-history write/add and
output-window multiply.

Added `S5MegpoidNativeInverseFftFrameNormalizer`:
- `normalizeInPlace` divides exactly the first fftSize samples in place.
- `normalizedCopy` provides an owned convenience copy.
- Any extra work-array tail is left untouched.
- It deliberately permits NaN/Infinity sample values to propagate through
  Float division, matching native arithmetic rather than adding DSP clamping.

Tests cover normalization, untouched tail, source immutability for copy mode,
non-finite propagation, signed zero, and invalid FFT geometry.

Commits:
- `f080c78`: add inverse FFT frame normalizer.
- `24b7453`: test inverse FFT frame normalization.

The exact C740 inverse-state fields are now partially mapped:
- +0x08 FFT size; +0x28 executor object; +0x30 executor context address;
  +0x38 Float work-array pointer.
- +0x60 output window; +0x78 overlap-history ring pointer.
- +0x1C ring mask; +0x20 frame write cursor; +0x90 odd-bin sign flag.
- Ring writes use `((cursor & mask) * fftSize) + sampleIndex`, then the
  cursor advances per frame. C740 clears/prepares the output frame, sums
  prior overlapping ring slots, and applies the output window.

Important correction: `FUN_18012C730` is not the inverse-state initializer;
it only sets byte +0x1499 in the adjacent B150 phase-state object.
`FUN_18012B450` and `FUN_18012B470` are array-copy helpers for that adjacent
object. The actual inverse-state allocation/initialization owner remains
unknown. The Ghidra trace is being extended with the clear helper
`FUN_18000FA00`, the render wrapper caller `FUN_180126C20`, and context
accessor `FUN_1800C4730` to narrow that ownership boundary.

## Inverse overlap-state field map refinement

The expanded trace confirms the C740 state layout and corrects an earlier
assumption about C730. C730 only sets the adjacent B150 object's flag at
+0x1499; it does not initialize the inverse transform state. B450/B470 copy
arrays from the adjacent object. C740's own overlap-history fields are
+0x78 pointer, +0x1C mask, and +0x20 cursor. The index for each sample is
`((cursor & mask) * fftSize) + sampleIndex`; the cursor is advanced once
per inverse frame.

The inverse output process writes current pre-clear-frame values times the
normalized inverse sample into the current history slot, prepares/clears the
output frame using `FUN_18000FA00`, sums prior overlapping slots, and applies
the +0x60 window. This expression is directly visible in the decompilation,
but the meaning of the incoming `param_3` samples and the helper's clear mode
remain open.

The trace extension for `FUN_18000FA00`, `FUN_180126C20`, and
`FUN_1800C4730` completed successfully in workflow `50453456949`
(artifact `17296025491`, SHA-256
`b6d28f1fe5611eb25f405d5c2308285a805141255e2ffb2ab7d08978aca0751c`).

The output clear call in C740 uses fill value zero and an end pointer of
`output + frameSampleCount`; `FUN_18000FA00` therefore follows its
`memset(..., 0, byteCount)` branch. Added
`S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace()` for exactly this
frame-prefix clear, with tests for partial prefix, full buffer, zero length,
NaN/Infinity cleanup, tail preservation, and invalid lengths.

Commits:
- `74d1d40`: add native waveform frame clearer.
- `c74a67f`: test frame clearer.

Added `S5MegpoidNativeOverlapAddRangePlanner.buildPlans()` for C740's
per-overlap-frame range calculations. It returns:
- the unsigned physical history frame slot
  `(cursorAfterAppend - overlapIndex - 1u) & mask`;
- the signed history sample offset after subtracting output leading padding;
- the output-frame start index and positive copy/add length.

It keeps the source history sample offset separate from destination
leading padding. Expanding C740's pointer expression shows the source read
starts at `historySlot * fftSize + sourceStart + j`; the output write starts
at `outputStart + j`. The destination offset cancels out of the history
pointer. Tests cover normal two-frame spans, nonzero output leading padding,
unsigned cursor wrap, empty spans, and one-slot/power-of-two mask handling.
The first implementation accidentally subtracted output padding from the
source index; that was corrected after re-expanding the native C pointer
expression.

Commits:
- `74d1d40`: add native waveform frame clearer.
- `c74a67f`: test frame clearer.
- `5d96e5d`: add overlap-add range planner.
- `8a74cc4`: test overlap-add range planner.

Added `S5MegpoidNativeOverlapAddProcessor.processFrame()` to execute the
C740 sample path using caller-owned buffers:
- write full FFT frame: `history[(cursor & mask) * fftSize + i] =
  frameValuesToOverlap[i] * normalizedInverseFrame[i]`;
- increment the unsigned frame cursor;
- clear the current output prefix;
- apply each planned overlap span from history to output;
- multiply the output prefix by the supplied window.

This processor takes the inverse state's +0x48 frame-values vector and
external output `param_3` as separate arguments; it does not assume they alias.
It validates `historyRing.size >= (mask + 1) * fftSize`, but neither allocates
nor owns the ring. The exact native allocator/initialization and lifetimes
remain unresolved.

Commits:
- `deb11b0`: add sample-level overlap-add processor.
- `c1e99e7`: test current frame storage, previous-frame accumulation,
  output window, unsigned cursor wrap and undersized buffers.
- `54da0a8`: seed the prior-frame test data at the exact native source span
  (history slot 0, sample indices 4–7).
- `4c44963`: rename the source-offset test to describe the corrected
  source/destination separation.

The C7AD0 callsite passes the inverse-state wrapper from render-root
`+0x80` to C740, the source spectrum from render-root `+0x4F8`, and the
current output-frame pointer in its third argument (R8/RBX at callsite
`0x1800CCAFD`). The next work is to trace creation of the wrapper stored at
`+0x80` and preparation/ownership of the inner state's +0x48 frame-value
vector before wiring this processor into the normal render path.
## FFT size-to-plan index and kernel dispatch — 2026-12-19

The successful Ghidra report for run `50454795932` decompiles
`FUN_18007A000`, `FUN_18007D700`, and `FUN_18007FCA0`.

`FUN_18007A000` returns the highest set-bit position for positive signed
32-bit FFT sizes (`floor(log2(N)))). Android adds
`S5MegpoidNativeFftPlanIndex.fromFftSize()`, implemented with
`31 - Integer.numberOfLeadingZeros(N)`. Tests cover power-of-two sizes,
non-power-of-two values, the highest positive signed-int value, and invalid
zero/negative inputs. This helper only models the valid FFT-size domain.

The two complex kernels are now mapped at the dispatch level:
- Explicit 4- and 8-point base butterfly paths.
- A special 32-point permutation/reorder path.
- Shared staged-core selection for larger sizes:
  - `FUN_18007FFF0` when N < 0x81.
  - `FUN_1800800C0` when 0x81 <= N < 0x201.
  - `FUN_180081080` when N >= 0x201.
- Negative direction uses `FUN_18007CB90` preparation and
  `FUN_18007C1C0` post-stage.
- Positive direction uses `FUN_18007F170` preparation and
  `FUN_18007B930` post-stage.
- Both use `FUN_18007DB00` in their small/medium path and
  `FUN_18007E140` in the fixed-size permutation path.

This is a dispatch/structure map, not a port of the staged complex FFT math.
A second decompilation pass now includes `FUN_180010110`: it calculates the
lower/upper plan exponents with `FUN_18007A000`, grows the 0x18-stride
descriptor table as needed through `FUN_18000CA10`, then iterates every
exponent in the inclusive range and calls
`FUN_18004EC80(entry, 1 << exponent)`. This matches the executor's per-size
entry stride and the two pointer fields read at +0x08 and +0x10. On table shrink, `FUN_180010110` calls `_aligned_free` on both entry
pointer fields at +0x08 and +0x10 separately, then zeros them. Those are
therefore two independently owned aligned buffers per 0x18-byte descriptor.
`FUN_18004EC80(entry, N)` establishes their geometry:
- `entry +0x00`: FFT size N.
- `entry +0x08`: 32-byte-aligned uint32 array of
  `int(sqrt(N / 2) + 2)` elements.
- `entry +0x10`: 32-byte-aligned Float array of `N / 2` elements.
Both buffers are zeroed. The first schedule buffer and second Float buffer
are jointly passed to `FUN_180082220(N / 4, ...)` when initial schedule
metadata indicates preparation is required. This helper sets schedule
entries [0] and [1] to N/4 and 1, then emits additional stage/offset values
for larger schedules. The Float table starts with 1.0 and cos(pi/4), then
uses `step = atanf(1.0) / (N / 8) = 2*pi/N` to build cosine/sine groups.
The N/8 == 4 case (the 32-point plan) has a special compact path; larger inputs build additional
groups recursively. FUN_18004EC80 subsequently extends the Float buffer
beyond its N/4 prepared prefix with more 0.5-scaled sine/cosine values.
The coefficient buffer's hierarchy is now ported separately as
`S5MegpoidNativeFftCoefficientTableBuilder.build()`. It reproduces the
`FUN_180082220` Float prefix generation, the compact N/8==4 branch, the
recursive coefficient-block copying, and the `FUN_18004EC80` suffix
extension. It does not allocate plan buffers or run the FFT.

Android now has `S5MegpoidNativeFftPlanDescriptorLayout.forFftSize()`
and tests for the confirmed allocation geometry. It calculates descriptor
size 0x18, pointer offsets +0x08/+0x10, 32-byte alignment, integer schedule
count `int(sqrt(N / 2) + 2)`, and Float count `N / 2`. It intentionally
does not allocate buffers or decode the integer schedule.

The next Ghidra targets now include `FUN_18004EC80`, `FUN_18000CA10`, `FUN_180082220`,
`FUN_18007E820`, `FUN_18007DDC0`, `FUN_1800803F0`, and
`FUN_180080940`, alongside the existing direction kernels and staged cores.

## FFT schedule builder trace — 2026-12-19

Ghidra run `50458246022` succeeded (artifact `17297289264`, SHA-256
`49ed33c730e4d68f2b8c2f57258e1d89277e3bef0c68fb811e76b82e76972089`).
`FUN_180082220` receives `N/4`, a uint32 schedule buffer and a Float
coefficient buffer. It sets schedule[0]=N/4 and schedule[1]=1; for larger
inputs it emits more stage/offset schedule entries. It initializes the Float
table with 1.0 and cos(pi/4), then builds cosine/sine groups with angular
step 2*pi/N. FUN_18004EC80 adds a later 0.5-scaled coefficient extension.
The integer portion is now ported as
`S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule()`: it sets
schedule[0]=N/4 and schedule[1]=1, seeds [2]=0/[3]=16 for larger stages, then
reproduces the four-way recursive offset expansion used while the quarter
size exceeds 32. Tests cover the small base cases, the first expansion, and
multi-level expansion at 4096 points. The Float coefficient table remains
unported; its hierarchical index layout has not yet been fully decoded.

Android commits:
- `d42633a`: port the integer schedule builder only.
- `bcfee42`: tests for base metadata and recursive offset expansion.
- `c985087`: correct the small-plan buffer length expectation.
- `98ccd09`: correct the 512-point expected schedule prefix (`schedule[0]=128`, while the 256-point plan has 64). Earlier CI failures at line 28 were caused by this test fixture mismatch; the corrected 98ccd09 Push and PR runs both passed.

The final payload composer and additional coverage are now committed:
- `c64f180`: `S5MegpoidNativeFftPlanDescriptorBuilder` + payload data class.
- `746350d`: tests for final prepared-prefix metadata at N=4/8/512.
- `0894e27`: correct stage-schedule builder comment now that Float builder exists.
- `a0dadcf`: test coefficient-table sizes and finite values across power-of-two plans through 8192.
Android now composes the integer and Float arrays into the logical
`S5MegpoidNativeFftPlanDescriptorPayload` through
`S5MegpoidNativeFftPlanDescriptorBuilder`. It also applies the final
schedule[1] prepared-prefix metadata update from FUN_18004EC80. It returns
ordinary Kotlin arrays only, not 32-byte-aligned native allocations or
pointer ownership.
\nAndroid coefficient-table implementation:
- `b8d03a1`: add hierarchical Float coefficient table builder.
- `7ba416d`: tests for 8/16/32/64/256-point table layouts and recursive copy regions.
\n## Native 32-Float butterfly — 2026-12-19

Added `S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace()`,
porting the 32-value arithmetic in `FUN_18007E140` and the final output
permutations from D700/FCA0. It reads coefficient-table [1], [2], and [3],
corresponding to native byte offsets +0x04/+0x08/+0x0C. Tests use the
N=32 coefficient table generated by the plan builder, with input values 1..32,
and assert both direction output orders and tail preservation.

Commits:
- `ff316d1`: 32-Float butterfly and direction permutations.
- `68bf3c1`: expected-output tests for both directions and argument bounds.
- `42dae4e`: resolve same-scope duplicate temporary names inherited from native decompiler variable reuse (`fVar31Reduced`, `fVar7Pair`) so the Kotlin source compiles.

This remains a leaf butterfly port. It does not execute the complete
real-spectrum transform or any larger staged FFT.

## Native 16-Float butterfly and direction reorder — 2026-12-19

Added `S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace()`.
It ports `FUN_18007DB00` exactly from its 16-Float input arithmetic,
reading the single twiddle at coefficient table element [1] (native pointer
offset +0x04). It then applies the output permutation from D700 for negative
direction or FCA0 for positive direction. The core arithmetic is shared;
only the final arrangement differs.

Tests use input values 1..16 and the N=16 descriptor's cos(pi/4) coefficient,
assert both direction-specific 16-value outputs, verify coefficient[1] is
used rather than coefficient[0], preserve work-buffer tail values, and
reject undersized arrays. Manual Kotlin compilation plus N=8 and N=16 test
vectors passed locally. Android CI is pending.

The first Android CI exposed one incorrect test assertion, not a kernel
calculation failure: the coefficient-sensitivity test compared final output
index 8, which maps to an untwiddled core value. It now compares final output
index 2, which maps to core[14] and depends on coefficient[1].
- `6e5ff02`: correct that coefficient-sensitivity assertion.

Commits:
- `ad29b24`: 16-Float butterfly implementation.
- `baee31c`: direction and buffer tests.

## Direct 4/8-size FFT butterfly port — 2026-12-19

Added `S5MegpoidNativeFftSmallButterfly.transformInPlace()`, with the
direction enum `S5MegpoidNativeFftDirection`. It ports the direct scalar
branches from D700 (negative) and FCA0 (positive):
- N=4: same four-Float sum/difference butterfly in both directions.
- N=8: separate negative/positive expressions and output permutations,
  preserving the exact source operation ordering.
- It touches only the first N Float values and currently accepts only N=4/8.
- It does not include the real-spectrum split/recombination in FUN_180082A30,
  coefficient-driven 16/32-point paths, staged FFT cores, or inverse
  normalization.

Commits:
- `2867edd`: direct small butterfly implementation.
- `e940ebf`: exact expected-output tests for N=4 and both N=8 directions,
  plus tail preservation and argument validation.

## Fixed-size FFT kernel and coefficient consumers — 2026-12-19

Ghidra artifact `17298055322` confirms the first coefficient-table reads
in the complex kernels:
- Direct size 4/8 branches are scalar butterflies.
- The 16-point path in D700/FCA0 calls `FUN_18007DB00`, which reads the
  first Float coefficient at table +0x04.
- The 32-point branch calls `FUN_18007E140`, which reads coefficients at
  +0x04/+0x08/+0x0C, then the direction wrapper reorders outputs.
- The secondary 16-value butterfly `FUN_18007DDC0` uses +0x04/+0x08/+0x0C.
- The 32-value staged butterfly `FUN_18007E820` reads multiple coefficient
  values from +0x04 through +0x24.
- Above 32, negative direction wraps the staged core with CB90/C1C0;
  positive direction uses F170/B930.
- At N >= 0x201, `FUN_180081080` recursively reduces the size with
  `FUN_1800803F0`, then uses `FUN_1800800C0` and alternates
  `FUN_180080940` / `FUN_1800803F0` on subsequent stages.

This shows the generated Float buffer is consumed as a hierarchical
coefficient table by several distinct fixed-size and staged butterflies.
The map is not yet sufficient to reproduce their full indexing / arithmetic,
so no complex FFT butterfly code is ported.

## Native FFT executor path decomposition — 2026-12-19

The existing report for `FUN_180040630` and `FUN_180082A30` establishes
that the executor is a real-spectrum transform wrapper, not an opaque call
to a generic library:
- It maps `fftSize` to a plan-table index with `FUN_18007A000`.
- The executor reads two size-specific plan/twiddle pointers at table strides
  of 0x18 bytes (object +0x08 + index*0x18 and object +0x10 + index*0x18).
- Mode 0 uses direction +1, then performs forward real-spectrum postprocessing.
- Mode 1 performs one-sided real-spectrum preconditioning (including
  endpoint setup and odd-bin imaginary sign changes) and uses direction -1.
- `FUN_180082A30` dispatches direction -1 to `FUN_18007D700` and direction
  +1 to `FUN_18007FCA0`, with real-spectrum recombination around that kernel.

The exact twiddle descriptor format and how each plan buffer is initialized
are not yet known. The focused Ghidra script now targets
`FUN_18007A000`, `FUN_18007D700`, and `FUN_18007FCA0` before any FFT
implementation work is started.

## Render-to-inverse-transform callsite mapping

The disassembly of `FUN_1800C7AD0` at callsite `0x1800CCAFD` confirms
the three C740 arguments:
- RCX = render-root `+0x80`: inverse-state wrapper pointer.
- RDX = render-root `+0x4F8`: source one-sided spectrum pointer.
- R8 = RBX: current frame output pointer.

C740 then dereferences its first argument to reach the inverse state whose
internal fields include +0x38 transform work array, +0x48 frame-value vector,
and +0x78 overlap history. This is distinct from the render-root offsets
above. The previous continuation text that placed the inverse-state wrapper
at render-root +0x20 was incorrect; it is corrected to +0x80.

The Ghidra target list now also includes `FUN_1800925F0` (the large
outer render method), `FUN_1800AE770/AE8E0/AE950` (render-context query
wrappers), `FUN_180127330` / `FUN_1801271A0` around the render-entry
invocation, and `FUN_18012B490` (the state query used by AE950 for the
context object's +0x80 field). The next report should compare this +0x80
context query with the renderer-root +0x80 inverse-state wrapper without
assuming they are the same allocation. The current artifact shows the outer
method calls `FUN_180127330` immediately before `FUN_180126C20`, then passes
a handle at outer object +0x1A128 and an output buffer at +0x1A130. This
provides the next ownership/context boundary, but does not yet prove where
the inverse-state wrapper at render-root +0x80 is allocated.

## Outer render method call sequence

The successful Ghidra artifact from run `50454331176` includes the larger
caller `Func_92864e29` / `FUN_1800925F0`. At the synthesis frame callsite it
does the following:
- Calls `FUN_180127330(engineObject, renderHandle)`.
- Calls `FUN_180126C20(engineObject, renderHandle, outerObject + 0x1A130)`.
- The handle argument is loaded from outerObject +0x1A128; the output frame
  buffer begins at outerObject +0x1A130.
- `FUN_180126C20` validates its arguments, builds the local callback tuple,
  and forwards to `FUN_1800AEC40`; that wrapper validates the render context
  and calls `FUN_1800C7AD0` with the underlying renderer root.

This still does not locate the constructor that stores the C740 inverse-state
wrapper at renderer-root +0x80. The next focused trace adds `FUN_180127330`
and `FUN_1801271A0` to identify the handle preparation/lifetime around the
render call. It will distinguish the outer renderHandle from the per-render
inverse-state wrapper rather than treating them as the same object.

## Next small steps

1. Validate the latest recursive interpolation and one-sided spectrum handoff with Android Push/PR CI.
2. Trace allocation/setup references for the +0x38 executor object, +0x40 context, +0x48 work array and +0xA0 raw-kernel array; establish ownership and frame reuse.
3. Inspect the low-level transform primitive selected by `FUN_180040630` and its plan table, without substituting a generic FFT implementation.
4. Keep inverse FFT/overlap-add, carrier fusion and WAV output separate until their native contracts are verified.

## Important boundaries

- Raw F0-to-phase generation, golden `theta.bin` override, delayed theta/F0
  history, and per-state phase transform are distinct stages.
- `theta.bin` is a diagnostic/golden fixture only. It must not become normal
  user note or pitch automation.
- Do not assume generic frame-projection helpers are the VTB2/VTMG inference
  graph without separate evidence.
- Do not infer a completed Megpoid render from successful Android unit tests
  or APK assembly.


## Consolidated AI Megpoid operator preparation — 2026-12-19

## Connected VTB2 explicit-phone to PCM route — 2026-12-19

Added `S5MegpoidModelOperatorPreparation.processExplicitPhoneScheduleToPcm()`
as one stateful orchestration boundary over the already model-backed
AI Megpoid V7 path. It composes explicit note phonemes, native phone-category
feature rows, Dense/normalization, Temporal/Alternate/residual sequence
execution, the active 32-to-multipart projection, caller-supplied four-part
modulation, optional caller-supplied carrier fusion, and the inverse-FFT /
overlap-add PCM block session.

A stateless preflight recreates the model-native phone rows and predicts the
output position count using the configured Temporal/Alternate operators.
It checks the caller's carrier workspace against that exact count before the
residual history advances. The phone sequence session then shares this
bundle's exact `sequencePipeline`, preserving residual history across
sequential calls. PCM output is copied into
`S5MegpoidIntegratedInferenceResult`; callers can reset bundle history plus
the spectral-output/carrier sessions and workspaces at utterance boundaries.

This closes a concrete VTB2 sequence-to-PCM orchestration gap, not the whole
render graph. The caller still owns the per-frame multipart modulation
(`F0`, `theta_ctr` and native threshold controls) and, when carrier fusion
is enabled, the separate carrier inputs. No guessed values are supplied.
The shared nine-layer VTMG parameter graph and the separate generic
nine-stage `+0x3E8` frame graph remain distinct; no verified binding maps
either graph into this VTB2 route yet. Therefore
`S5MegpoidOperatorPreparationReport.fullForwardGraphBindingVerified`
must remain false, and `SynthesisEngine.render()` still does not claim
successful WAV output.

A new result-contract test covers PCM defensive copying and finite/non-empty
validation. Android Push and PR CI passed for commit
`67df6760d34319fc1f636804a753bc0c48fc62a8`; the follow-up
F0/theta modulation overload also passed Push and PR CI at
`8985b733e0fc5fd2b1e2c701a19ebbdde00f0f10`. Subsequent documentation,
slot-map and scan-workflow changes passed Android Push/PR at head
`65f23d20b7f49e2929ca1a8238d9865de6c9cc41`. These are build/unit-test
results, not native-render or WAV parity.


Added `S5MegpoidModelOperatorPreparation` and
`PreparedMegpoidRuntime.prepareAllKnownModelOperators()`. The API eagerly
prepares every model-backed operator-parameter domain currently identified
for the supplied AI Megpoid V7 package and produces a machine-readable
coverage report. The seven domains are:

1. VTB2 Dense/normalization/Temporal/Alternate sequence transitions.
2. All eight VTB2 residual blocks.
3. The active 32-to-multipart output projection.
4. Carrier-fusion parameters when the model runtime enables that branch
   (otherwise reported as `NOT_ENABLED`).
5. All nine shared VTMG named-layer projection plans.
6. The native VTMG weight/bias descriptor-pair table for those nine layers.
7. The model-selected generic S5API nine-stage frame graph and its projection
   stack.

The report reaches 100% only after the selected mode, multipart output width,
eight residual blocks, nine VTMG layers and nine frame stages validate.
Optional carrier fusion disabled by the model is accounted for rather than
counted as missing work. The generic frame terminal mode, hidden activation,
clamp/final-tanh flags and projection branch are supplied explicitly by the
caller; none are guessed from the VTB2 model mode.

The bundle keeps the VTB2 sequence graph, VTMG named-layer projections and
generic frame graph separate. Its `fullForwardGraphBindingVerified` remains
false. Remaining boundaries include VTMG descriptor-to-renderer-stage
mapping, proving whether the generic frame graph consumes VTB2 sequence
output, establishing frame-local prefix/pitch controls, validating the
128-wide output's acoustic-spectrum meaning, and full inverse-FFT/overlap-add
PCM parity. The native VTMG descriptor table is owned by
`PreparedMegpoidRuntime`; do not use the bundle's native handle after the
runtime is closed.

Tests added for the seven-domain coverage report, rejection of incomplete
coverage, and refusal to prepare the Alternate path when that mode is not
selected. The operator-preparation bundle and these tests passed the PR
workflow on prior head `14e0c88348fe2345648183bd4769dbb03c47b9c5`
(unit tests and Debug APK assembly). The branch-index-explicit preparation API passed Push/PR CI at
`c54fe81faa25e71b740df7ee9484ea3c574851de`.

### F940 alternate Radix-8 reference-vector correction

The temporary standalone C reference used a byte-offset expression after
changing the coefficient parameter to `float*`, which accidentally applied
pointer scaling twice for the final coefficient reads. The reference was
corrected to use float-element indexes `2*n` and `2*n+1`; the Kotlin test
golden values were updated accordingly. The F940 Kotlin implementation
already matched the corrected values in the captured differential output.
Temporary test console logging was removed from Gradle and the test.


## VSM S5API full export-slot tracing — 2026-12-19

The VSM dynamic import table is now recorded using the **destination pointer
slot order**, not the GetProcAddress call order. The module handle occupies
owner `+0x150`; the 28 exported function pointers occupy `+0x158` through
`+0x230) at an 8-byte stride. A non-sequential assignment was corrected:
`Func_2c6cd280` is slot 15; `Func_34c88d60`, `Func_b8d5dd29` and
`Func_e7f8fafc` are slots 16–18. The ABI map and SequenceManager owner-flow
script now use this corrected mapping.

`tools/ghidra/ExportVsmS5ApiOwnerSlots.java` was expanded from five
selected offsets (slots 6/10/21/22/25) to all 28 exports. It checks both
owner-relative addresses `+0x158..+0x230` and table-relative addresses
`+0x08..+0xe0), but only classifies the latter as table-derived when the
base register was traced through an LEA of owner `+0x150`. Unproven C++
vtable displacement matches remain labelled as candidates.

The first bounded SequenceManager-owner scan (workflow run
`50492680132`) reached 102 owner-carrying function states across 88
functions and found no positively owner-derived calls to any of the 28
S5API slots. This is a negative result within that traversal only, not proof
that the VSM does not call S5API. The expanded 28-slot candidate sweep is
currently running in Ghidra workflows `50493980669` and
`50494033576`; do not treat their candidate lists as verified callsites
until base-object identity and return-value flow are established.

The active VTMG construction entry remains:
`Func_4cd84bb7` (`0x18008d470`) →
`FUN_180068190` → nine `FUN_180064670` calls for
`pre1/pre2/conv1/cond1/conv2/cond2/conv3/cond3/linear`.
It creates real BlockMatrix weight/bias descriptors from the shared
`VOCALOID7.vtmg`. The active Megpoid sequence path
`Func_92864e29` → `FUN_180126c20` → `FUN_1800aec40` →
`FUN_1800c7ad0` consumes the VTB2 Dense/Temporal/Alternate/Residual
descriptor family. The return-object/dataflow mapping between these two
families is still unresolved; do not bind VTMG matrices into the VTB2
sequence operators by layer name or shape alone.

The latest Android build and tests passed Push and PR for branch head
`65f23d20b7f49e2929ca1a8238d9865de6c9cc41`. A passing build does not
validate the static owner-slot candidate scan or full model-graph identity.

---

## Continuation update — 2026-12-20

### Fixed objective

Continue the Megpoid V7 synthesis work toward **trace-verified model graph
binding and end-to-end inference integration**. The target is not merely 100%
operator-parameter preparation: the VTB2 sequence graph, VTMG named-layer
graph, generic S5API frame graph, pitch/phase state, acoustic head and PCM/WAV
output must be connected only where the original native call/dataflow proves
the relationship. Do not claim 100% while any required binding remains open.

G2P remains deferred until the model/inference path is complete. Preserve the
Japanese phoneme spelling rule already established in the project notes:
Japanese ん maps to the literal phone label `N\`.

### Changes on `work/vtmg-projection-native-bridge`

- Added `S5MegpoidNativePerStatePhaseTransformSession`, composing B620 phase
  history, lagged phase differences, direct/recursive interpolation, a
  portable reference forward FFT, and the native one-sided spectrum handoff.
- Added `S5MegpoidNativePitchPhasePipelineSession`, feeding the same frame F0
  and raw phase track from pitch-control into B620. The composite honors the
  render-root `+0x1F71` gate: when disabled it bypasses B620; its enable mode
  cannot change mid-utterance. It validates matching frame-hop geometry and
  supports coordinated reset.
- Added `PreparedMegpoidRuntime.createNativeMegpoidPitchPhasePipelineSession`.
  It validates phase hop against VTB2 `param[3]`, FFT length against loaded
  spectrum geometry, and phase frequency geometry against `param[4]`; the
  render-state theta delay and constructor controls remain explicit inputs.
- Added the matching JVM tests and
  `docs/S5MEGPOID_PITCH_PHASE_PIPELINE.md`.

### Verification status

- The earlier Android build failed in `S5MegpoidNativePhaseTransformStateConfigurationTest`
  because a test function name contained an apostrophe. The identifier was
  corrected.
- The push workflow for commit `f69de75d156d187e0724515df7d73f699ccfe625`
  completed successfully, including editor unit tests and debug APK assembly.
- Newer composite-session and runtime-factory commits are in separate Android
  workflow runs and must be checked before calling those changes verified.
- The B620 session still uses `S5MegpoidForwardRealFft` as a reference kernel.
  Vendor `FUN_180040630` executor/plan parity is not complete.

### Still-open graph/output boundaries

- No trace-verified descriptor mapping currently connects the nine VTMG
  `pre1/pre2/convN/condN/linear` tensors to active renderer stages.
- The generic nine-stage frame graph is still not proven to consume the VTB2
  sequence output.
- The B620 per-state complex spectrum is separate from the scalar multipart
  `theta_ctr`. Its final downstream consumer mapping and native FFT parity
  remain open; it must not be mislabeled as the theta scalar.
- Complete note/phoneme conditioning, all frame-local pitch/theta/carrier
  inputs, multi-frame audio scheduling, sample-rate conversion, and
  end-to-end PCM/WAV parity remain incomplete.

Keep progress reporting split between parameter preparation, component
execution, verified graph binding, and actual PCM/WAV output. Do not convert
the operator-preparation 100% figure into a full-project completion claim.


## Confirmed 100% goals — 2026-12-20

The next two completion targets are now explicit and independent:

### A. VTB2 sequence model — 100%

Completion requires all of the following, not just prepared tensors:

1. Decode the selected VTB2 model subtree and validate every tensor, descriptor, dimension, runtime option and ownership lifetime used by the active sequence path.
2. Execute the model-selected native order with the real model parameters: Dense + normalization, Temporal[0..2], Residual row 3, Alternate[0] + Residual row 2, Alternate[1] + Residual row 1, Alternate[2] + Residual row 0.
3. Connect the active multipart projection and every model-enabled carrier/output branch to the correct final sequence tensor and spectral output geometry.
4. Bind frame-local pitch/phase and render-state controls only where the native caller/dataflow establishes the exact tensor or state destination.
5. Verify chunk continuity, reset behavior, frame scheduling, output sample counts, and numerical parity against native reference traces; produce a complete PCM/WAV render.

The shared nine-layer VTMG projection plan and the separate generic nine-stage S5API frame graph remain separate until the native active call graph proves their descriptor binding to this VTB2 sequence. Do not count them as connected merely because their parameters are prepared.

### VTB2 input assembly is now the first blocking item — 2026-12-22

The current Android path still passes `S5ApiDefaultPhoneFeatureMatrix`
directly to `S5MegpoidAlternateSequenceTransitionPipeline.runPhoneFeatureMatrix()`.
That is a useful event-level prototype and is shape-checked against Dense input
width, but it is **not yet proven to equal the full native Dense input tensor**.

The native `FUN_1800c7ad0` path reads the state feature-panel pointer at
renderer-root `+0x4B8` (byte offset; decompiler `param_1 + 0x12e`) and
copies a frame/position-sized panel into its Dense staging matrix. Before this
append, the native routine conditionally builds additional prefix lanes from
other renderer-state buffers and descriptor records. The complete Dense input
therefore cannot be reconstructed by assuming that the phone-event matrix is
the only lane.

A separate S5API/VSM phone-event path was investigated, but its
relationship to the VTB2 renderer-root input panel is **not established**:

- `Func_417eec3e` prepares timed phone-event rows and a mode-0 phone feature
  matrix through `FUN_18003ab70` / `FUN_18006c720`. In its own context it
  initializes a vector-like member at `R14 + 0x4B8` through
  `FUN_18005cba0`; this does not prove that R14 is the VTB2 renderer root.
- Its trailing S5API slot-8 call is `Func_95d13855`. Ghidra decompilation
  shows that this function writes six integers into a caller-provided output
  structure (sample rate, frame/feature values and mode flags); it does not
  assign the `+0x4B8` tensor pointer.
- Its slot-9 call, `Func_efe389ac`, returns an event end-position/count
  derived from the last record's duration and the selected frame period.
  It is not a tensor setter either.
- Consequently the previous hypothesis that slot 8 transfers the completed
  phone matrix into the VTB2 `+0x4B8` panel is withdrawn.

The actual VTB2 renderer-root object is allocated as a `0x37A0)-byte object
and initialized by `FUN_1800bca40). Direct callsites show that both
`FUN_180126940` and `FUN_1800ccce0` allocate/zero this object and pass its
pointer to that constructor. The root's `+0x4B8` slot is therefore a member
of this renderer-state object. However, the constructor only establishes
the vector member's storage; it does not identify the runtime producer of
the panel values.

The whole-program +0x4B8 access scan reports these candidate operations:
- `FUN_1800bca40`: initializes the renderer-root object.
- `FUN_18009acc0`: writes a pointer to `[RBX + 0x4B8]`.
- `FUN_180131fa0`: writes a pointer to `[RCX + 0x4B8]` during a larger
  state-initialization routine.
- `FUN_180013c00`: writes `[RCX + 0x4B8]` in a distinct large DSP/context
  constructor.
- `FUN_1800181e0`: reads and writes `[RDI + 0x4B8]`, consistent with a
  vector-like copy/assignment helper.

Those are still candidate base pointers, not yet proven identical objects.
The new caller scan queues every direct caller of these functions for
decompilation so that the root pointer can be followed through arguments.

Current tracing commits:
- `d74767a`: whole-program candidate scan for `+0x368/+0x380/+0x398).
- `ce8412c`: whole-program candidate scan for the VTB2 panel pointer
  `+0x4B8`.
- `37c2d23`: added slot 8/slot 9 descriptor/event-boundary targets.
- `b07bef9`: added direct-caller tracing and caller decompilation for the
  `+0x4B8) candidate owners.

Next implementation gate (do not bypass it with an assumed matrix concatenation):
1. Resolve whether `FUN_18009acc0` or `FUN_180131fa0` populates the
   `+0x4B8) member of the exact `FUN_1800bca40)-constructed render root.
2. Trace how that candidate setter receives its root and panel buffer, and
   recover vector length/capacity, row width, copy/move behavior and lifetime.
3. Recover every prefix lane assembled in `FUN_1800c7ad0), including its
   source pointer, enabling flag, feature width, frame count and concatenation
   order, then map those lanes to their actual producers.
4. Replace the current single-phone-matrix assumption with a typed
   `VTB2DenseInputFrame`/builder only after the above sources and exact
   geometry are proven. Keep the phone panel and other prefix lanes separately
   named until native ordering is established.
5. Add tests for exact lane concatenation, feature-major conversion, position
   count, optional-lane flags, preflight atomicity, chunk continuity and
   reset. Compare intermediate Dense input and each model-stage output with
   native reference traces before counting numerical parity.

Progress accounting:
- VTB2 operator parameter preparation: 100% of currently identified domains;
  this is not VTB2 graph completion.
- VTB2 operator topology/order: implemented in Android and partially matched
  to the native call path; native per-stage numeric parity remains open.
- VTB2 input dataflow/complete Dense matrix: **not complete**; this is now
  the first blocker for the 100% target.
- VTB2 output projection/carrier branch: Android path exists; native binding
  and intermediate numeric parity remain open.
- VTB2 graph-to-spectral/PCM/WAV rendering is reported separately from graph
  completion so audio transport work cannot inflate or obscure the VTB2
  model-graph percentage.

### Native VTB2 Dense staging order and matrix layout — 2026-12-22

The latest `S5API_RENDER_HOT_PATH.md` static report establishes the input
staging order in `FUN_1800c7ad0` immediately before
`FUN_1800c5260`:

- When render-root `param_1[0xd00] < 2`, append the two current prefix
  lanes (`pvVar36`, then `pfVar26`) as two complete position-length arrays.
- If `param_1[0x14] > 0`, append the two more arrays pointed to by
  `param_1 + 0x10c` and `param_1 + 0x114`.
- If byte flag root `+0x3412` is set, append the first float from each
  0x18-byte record in the root `+0x2e4` vector, followed by the second
  float from each record.
- When `param_1[0xd00] >= 2`, the first two lanes for each part are
  supplied by the sequence of 0x18-byte records in the vector at root
  `+0xd0e`. Each record points to an interleaved float array; c7ad0 reads
  alternating elements into two contiguous position-length lanes.
  The pair values are multiplied by 1.0 unless the root +0xd5b scale flag
  selects the scalar at root +0xdaa. The optional +0x3412 pair follows
  this part-record sequence.
- Both branches append the contiguous phone panel pointer at root
  `+0x4b8` last, copying `positions * phonePanelFeatureWidth` float32
  values. The complete set of semantic producers is still not connected
  to Android note/pitch/carrier providers.

The per-part record ownership path is now clearer:
- `FUN_1800d5a00` resizes the root `+0xd0e` vector to
  `param[0xd00]` entries with a 0x18-byte stride and also maintains the
  adjacent `+0xd08` vector of opaque context handles.
- It allocates a temporary zero-initialized position buffer, passes it into
  the native 0x18-byte record grow/construct helpers, then creates one
  context per part using `FUN_1801292f0`; those contexts are retained in
  the `+0xd08` vector and released through `FUN_180129a80`.
- At frame time, `FUN_1800c7ad0` pairs each `+0xd08` context with the
  corresponding `+0xd0e` record payload and the frame phase lane. The
  scalar path calls `FUN_18012b310` per part; the batched branch calls
  `FUN_18012b330`, which dispatches to the per-state transform
  `FUN_18012b620` or the batched kernel `FUN_18012bb30`.
- This establishes the per-part frame-transform path, but not yet who
  writes the interleaved payload values or their exact lifetime across
  render chunks. The new Ghidra targets now include the record-vector
  helpers and `FUN_18012b310`.

The +0x4b8 phone panel is now traced through its projection consumer,
but its activation/weight producers are still open:
- `FUN_1800d5a00` resizes the vector to
  `param_1[0x4c] * param_1[2]` floats. This is allocation/initialization,
  not the meaningful feature producer.
- In `FUN_1800c7ad0`, the panel output is selected by render-root
  `param_1[0x15] == 1). The inner selector
  `param_1[0x58] == 1) chooses the float16 path:
  `FUN_180131220` reads a half-float matrix from root `+0x168),
  reads the current frame activation buffer from root `+0x1a8), and
  writes the projected `width * positions` values into the +0x4b8 panel.
- The alternate inner selector uses `FUN_1800c3840`, a native GEMM
  dispatch wrapper. It receives the projection weights through root
  `+0x110`, the current activation buffer, and the +0x4b8 panel as output.
- When root byte `+0x10c` is enabled and its source pointer at root
  `+0x120` is non-null, c7ad0 adds that position-length source vector
  elementwise to the projected panel.
- When root byte `+0x49` is enabled, c7ad0 applies
  `tanhf` (`FUN_180185244`) in place to every panel value.
- The opposite outer branch (`param_1[0x15] != 1)) uses a different
  projection descriptor path and remains to be mapped.

The model-weight producer is now partially recovered:
- `FUN_1800ced10` reads the selected model configuration tree and stores
  the projection's float tensor in the root +0x110 field through the
  typed model-value/property helpers.
- It then calls `FUN_180131320` with the +0x110 tensor, output-row
  count M, input width K, and root +0x168 as the destination. The conversion
  routine is now fully recovered:
  - source is M contiguous float32 rows, each with stride K;
  - destination is M binary16 rows, each with stride
    `roundUp(K, 8)`;
  - it zeroes the entire destination first, so every padded weight tail
    is exactly zero;
  - it converts eight values at a time using F16C
    `vcvtps2ph_f16c(..., 0)`, followed by a scalar remainder using the
    same immediate. This is IEEE round-to-nearest, ties-to-even.
- Android now has `S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows()`
  and a binary16 reference decoder/converter. Its reference projection
  validates `panelWidth * positions` output rows and
  `roundUp(K,8)` weight/activation workspace width, then applies the
  optional +0x120 additive lane and optional tanhf. It is intentionally a
  scalar comparison oracle; native F16C/AVX reduction order and final
  bit-level parity remain unverified.
- The same configuration path sizes the root +0x1a8 activation workspace
  to `roundUp(K,8)) and sets root `param_1[0x58]` to select the
  half-float projection path. It uses `FUN_18007b870` with a zero
  fill value; its growth helper `FUN_18000d410` zero-initializes new
  float entries. Since the frame path overwrites only K values, the padded
  tail remains zero for the half-float kernel.

The VSM-to-activation producer chain is now traced:
- The region callback invokes provider +0xa8 (`Func_133d38ab`) to populate
  a flat float backing buffer before it creates the render-block handle
  through provider +0xb0 (`Func_6b47c126`).
- `Func_133d38ab` converts the incoming 0x28-byte event rows into an
  internal sequence and writes activation backing rows. The first seven
  float slots are header/metadata; the row stride contains two K-wide
  activation lanes after that prefix. Their application-level meanings
  are still not named.
- The parent `FUN_18009e3c0` calls provider +0xa0
  (`Func_b2d96da8`) to obtain the frame count, allocates
  `frameCount * rowStride` float32 values, and zeroes the entire backing
  buffer before calling provider +0xa8 (`Func_133d38ab`) with that output
  pointer. The row stride comes from the companion descriptor's +0xd4.
- `Func_133d38ab` writes the seven header fields and the first K-wide lane
  beginning at row offset 7. Its mode-2 extension branch can enlarge that
  first lane by an extra K2 values; the final descriptor then treats each
  lane width as K+K2.
- Before the handle copy, `Func_133d38ab` calls
  `FUN_1800789f0(output, rowStride, K, 7, frameCount)`. The helper builds
  31 normalized Hamming coefficients
  `0.54 - 0.46*cos(pi*t/30)` and filters the K-float region beginning at
  row offset 7 over the frame axis. It modifies that same lane in place,
  processing rows in ascending order; it does not write the second lane.
  Android now has `S5MegpoidVsmActivationLaneFilterReference`, a scalar
  reference that preserves the clear-then-read aliasing and ascending-row
  update order. Bit-exact native SIMD parity is not claimed.
- The parent `FUN_18009e3c0` obtains the frame count through provider +0xa0
  (`Func_b2d96da8`), allocates `frameCount * rowStride` float32 values,
  and zeroes the entire backing buffer before calling provider +0xa8
  (`Func_133d38ab`) with that output pointer.
- `Func_133d38ab` writes the seven header fields and the first K-wide lane
  beginning at row offset 7. Its mode-2 extension branch can enlarge that
  first lane by an additional K2 values; the final descriptor then treats
  each lane width as K+K2.
- The second K-wide lane at row offset `7+K` is not written by
  `Func_133d38ab` or `FUN_1800789f0`. In this region-render path it
  therefore remains at the zero values supplied by the parent buffer
  memset. The native interpolation simplifies to
  `activation[i] = laneA[i] * (frameState24 + 1.0)`; retain the generic
  two-lane reader because other provider paths may supply nonzero lane B.
- `Func_34c88d60` reports the row stride as `7 + 2*K` and the lane
  prefix as 7. `Func_6b47c126` copies that full row stride from the
  provider's float buffer into the render handle at +0x16a0.
- At frame time, `Func_92864e29` derives K from that descriptor and reads
  the first row's lane A from handle `+0x16a0 + 7*4), and lane B from
  `+0x16a0 + (7+K)*4`. It reads the frame-state float at
  `+0x24` and computes each activation value as
  `(laneA - laneB) * (frameState24 + 1.0) + laneB`.
- The resulting K-wide activation is forwarded through
  `FUN_180126c20 -> FUN_1800aec40`; the final render core receives it
  as the fourth argument in R9. `FUN_1800c7ad0` copies those K values
  into the root +0x1a8 workspace before calling `FUN_180131220`.
- VSM's frame-state writer only populates +0x24 in render mode 3, copying
  the raw float word from `S5RendererContext +0xd8`. In other modes it
  writes zero. The consumer uses the raw value plus 1.0; no clamp was
  recovered.
- Optional additive vector root +0x120 remains unresolved. Root byte
  +0x10c gates the elementwise add, but its producer and shape source
  still require pointer provenance.

Android now represents the native VSM activation row as
`S5MegpoidVsmPhonePanelActivationRecord`, owns only the first
`7+2*K` row from a possibly multirow source buffer, and reproduces the
two-lane interpolation. `buildWithVsmFrameStateRecord()` obtains the
offset from the real 0x28-byte frame-state record at +0x24 instead of
requiring a separately supplied scalar. The model-preparation API exposes
the same route as `buildDenseInputFrameFromVsmFrameStateRecord()`.

This establishes that +0x4b8 is a model-projected per-position feature panel,
not simply the VSM `Func_417eec3e` event matrix. The remaining producer
work is to identify the semantic meaning and exact write path of each
header/feature lane, identify the optional +0x120 additive source, and map
the alternate outer selector branch. Keep the panel distinct from the
separate event-preparation path until a common owner or tensor pointer is
proven.

The downstream Dense call layout is also recovered. In
`FUN_1800c5260`, the descriptor provides input width `K), output width
`M), and position count `N). Its call through `FUN_1800c3740) passes
`M, N, K, alpha=1, weights, lda=K, input, ldb=N, beta=0, output, ldc=N).
This agrees with the Android Dense operator's feature-major
`[inputFeature][position]` buffer contract. The internal backend selected
inside `FUN_18013aa00) is now an explicit Ghidra target for a narrower
follow-up; numerical parity is still open.

Android now has a native-layout input value boundary:
- `S5MegpoidDenseInputFrame` owns an immutable feature-major `[K][N]`
  snapshot. Prefix pairs are appended in native order and the projected
  phone panel is appended last; width and per-lane position lengths are
  checked against the selected model's Dense K.
- `S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows()`
  reproduces `FUN_180131320`: output-major rows, float32 source stride K,
  zeroed `roundUp(K,8)` binary16 destination rows and
  round-to-nearest-even F16C conversion.
- `S5MegpoidPhonePanelProjectionReference` consumes the complete padded
  activation workspace, computes each panel output row, then applies the
  optional additive vector and optional tanhf. It is scalar/reference-only;
  native SIMD reduction parity is not claimed.
- `S5MegpoidVsmActivationLaneFilterReference` reproduces the 31-tap
  Hamming operation over the first K-wide lane, preserving the native
  in-place row order and untouched second lane.
- `S5MegpoidVsmPhonePanelActivationRecord.fromNativeRegionBackingRows()`
  filters the provider's row-major backing matrix and snapshots only the
  first `7+2*K` row. It extracts the two lanes at offsets 7 and `7+K`,
  retaining lane B as supplied by the backing buffer.
- The region-render parent zeroes the complete backing buffer before
  `Func_133d38ab`; for this path lane B remains zero, so interpolation
  reduces to lane A times `frameState24+1`. The generic record reader
  continues to support a nonzero second lane from other providers.
- The VSM frame-state writer supplies +0x24 from context +0xd8 in mode 3
  and writes zero in other modes. `buildWithVsmFrameStateRecord()` reads
  this value from the actual 0x28-byte frame-state record. The default
  activation padding is zero, matching the native +0x1a8 workspace resize.
- `S5MegpoidDenseInputFrameBuilder.buildWithNativeVsmBackingRows()`
  composes provider-row filtering, first-row extraction, frame-state
  interpolation, padded half projection and ordered prefix-pair assembly.
- `S5MegpoidDenseInputFrameBuilder.buildWithVsmFrameStateRecord()`
  remains available when the caller already owns a filtered activation row.
- `S5MegpoidModelOperatorPreparation` exposes
  `buildDenseInputFrame()`,
  `buildDenseInputFrameFromPartRecords()`,
  `buildDenseInputFrameWithHalfProjection()`,
  `buildDenseInputFrameFromVsmFrameStateRecord()), and
  `buildDenseInputFrameFromNativeVsmBackingRows()`. Each obtains Dense K
  from the selected model's actual weight tensor rather than accepting a
  guessed width.
- `runDenseInputFrameThroughVtb2()` preflights the temporal/alternate
  position geometry and the selected 513-bin spectral minimum before
  touching residual history, then executes the loaded Dense/Temporal/
  Alternate/eight Residual blocks and validates the returned
  `[32][positions]` tensor. This is a VTB2 graph execution entry point;
  it does not yet run the multipart head, carrier fusion or PCM output.
- `buildFromInterleavedPartRecords()` ports the +0xd00 >= 2 branch:
  it splits each interleaved part payload into even/odd lanes, applies the
  native scale only when the caller says the +0xd5b flag is enabled, appends
  any trailing native lane pairs, then appends the phone panel.
- The composed builder can generate the +0x4b8 panel when supplied decoded
  projection weights and the VSM activation backing rows. The actual
  model-tree property lookup for those weights, the event-to-lane producer,
  optional +0x120 additive lane and alternate outer selector branch remain
  open integration tasks.

Tests cover prefix-pair order, part-record deinterleaving, conditional scale,
F32-to-F16 conversion, zero padded weight rows, frame-state-driven activation
interpolation, native 31-tap in-place lane filtering, zero padded activation
tail, phone-panel projection, trailing panel order, exact feature width,
position lengths, detached ownership and execution through the model-backed
VTB2 pipeline. This advances the input contract but does not prove
end-to-end Megpoid PCM/WAV parity.

### B. Pitch/phase connection — 100%

Completion requires:

1. VSM-composed Note pitch frames to enter the clamped pitch/F0 conversion with the native frame timebase.
2. The same frame F0 to reach every confirmed consumer: excitation, raw phase-track generation, delayed theta/F0 history and the per-state phase transform when root +0x1F71 enables it.
3. The per-state phase transform to use the vendor FFT executor, plan/workspace lifecycle and verified numeric behavior, not only the portable reference FFT.
4. Keep the proven midpoint-phase -> delayed theta/F0 ring -> multipart theta_ctr path bound through the typed modulation API; separately trace every downstream consumer of the B620 +0x3330 complex spectrum without equating it to theta_ctr.
5. Pitch/phase controls and VTB2 sequence frames must share the recovered render-frame schedule, selector semantics, reset boundaries and output frame count.
6. Multi-frame comparisons must verify F0, phase, modulation, spectrum and PCM alignment against native traces.

### Confirmed theta_ctr-to-multipart modulation bridge — 2026-12-20

The expanded static Ghidra trace of `FUN_1800c7ad0` establishes the native
multipart theta source: the renderer reads the midpoint sample of the ordinary
phase track at root `+0x7E0`, writes it with current F0 into the delayed
two-float ring at `+0xCD6`, then selects theta and F0 according to the
`+0x1F71` / `+0xDB2` rule. The selected theta is the scalar later labeled
`theta_ctr` and used in the per-part rotation loop. The scalar at `+0x36A8`
is a separate control; B620's one-sided complex spectrum at `+0x3330` is
also separate and must not be substituted for theta_ctr.

New typed handoff code:
- `S5MegpoidRuntimeOptionsDescriptor.buildMultipartOutputModulation(positionCount, delayedThetaAndF0)`.
- `PreparedMegpoidRuntime.prepareMultipartOutputModulationForSpectralFrame(delayedThetaAndF0)`.
- `S5MegpoidModelOperatorPreparation.processExplicitPhoneScheduleToPcmWithPitchControls(..., delayedThetaAndF0, ...)`.

The runtime-options test compares every modulation table field from the typed
pair overload against the existing scalar-input builder. The model-operator
preparation also accepts the full `S5MegpoidNativePitchPhasePipelineFrame` and
routes its `pitchControl.delayedThetaAndF0` pair directly into the VTB2
multipart path. The Android workflow for the latest code commit is queued or
running and must pass before this overload is marked verified.

### Native phase-track activation and theta-ring bypass — 2026-12-20

The expanded Ghidra pitch-track trace from workflow run `50619925822`
(artifact `VEA-S5API-pitch-track-trace`, artifact ID `17363935253`)
shows that the midpoint-theta / delayed-ring block in
`FUN_1800c7ad0` is entered when any of root
`+0x1F70`, `+0x1F71`, `+0x1F72`, or `+0x1F73` is nonzero.
When all four are clear, native sets its local theta center to zero and
skips the `+0xCD6` history append/select entirely. The output F0 remains
the current frame F0.

VEA now follows this split:
- `S5MegpoidThetaCenterHistoryBuffer.selectWithoutHistory()` returns
  theta=0, current F0, and slot indices=-1 without advancing the ring.
- `S5MegpoidNativePitchControlSession` uses that branch when the combined
  native phase-track gate is false.
- A disabled phase-track gate with `+0x1F71=true` is rejected before the
  excitation, raw-phase, or theta-history state mutates.
- New tests cover no-write cursor preservation, resume at the same ring
  position, the impossible flag combination, and preflight atomicity.

The Android run for the latest implementation commit
`490270384cc0f0689b17625a4b4520a29543658a` is queued as workflow
`50620415021`. The earlier Android builds through the typed
pitch-phase-frame handoff commit `4f4c55979a95f3b984ba7e6651336b22393335ef`
passed (runs `50620015070` and `50620010337`). One intermediate build
(`50619925767`) failed due to Maven Central HTTP 429 dependency throttling,
not a Kotlin compile or test assertion; rerun on a later commit passed.


### VTB2 phase activation options now bound to the pitch/phase session — 2026-12-20

Ghidra run `50620555363` completed successfully (artifact ID
`17363263992`). The four getter functions return these exact model-option
keys and map to render-root flags:

- `FUN_1800e1b30` -> `+0x1F70` ->
  `1247491464f492d142b7aeaa80c7ebfd`.
- `FUN_1800e1eb0` -> `+0x1F71` ->
  `89038020428b070263e97c4b32a31802`.
- `FUN_1800e1430` -> `+0x1F72` ->
  `fcbda322fb38876e524733be357e40d6`.
- `FUN_1800e15f0` -> `+0x1F73` ->
  `3e062bf7cd9076f3c5f98468e722d6e9`.

The selected VTB2 options descriptor now loads these optional Boolean
properties, calculates the native OR gate, and enforces the `+0x1F72`
requires `+0x1F73` rule (native `E101B`). The normal
`PreparedMegpoidRuntime.createNativeMegpoidPitchPhasePipelineSession()`
factory injects the model-bound flags into
`S5MegpoidNativePitchPhasePipelineSession`. A new convenience API accepts
only the pitch cents, independent `+0xDB2` selector flag, and B620 lag
selector; the OR gate and `+0x1F71` mode come from the loaded VTB2 options.
Explicit Boolean APIs remain for tests/static-trace reproduction, and now
reject conflicts with the bound model flags before advancing state.

Regression tests cover the all-absent/false default, each relevant enabled
combination, the required `+0x1F72 => +0x1F73` rule, enabled and disabled
runtime-bound frame processing, and rejection before state mutation. The
Android workflow for implementation commit
`9c5e4a45ea0735afd810fda16d8f1079fbb90df9` is still queued/running and must
finish before this binding is marked CI-verified.


### New incremental implementation — VSM pitch-window bridge

`S5MegpoidNativePitchPhasePipelineSession.processComposedPitchWindow()` now
accepts the owned VSM-composed pitch snapshot and one explicit phase selector
per frame. It runs pitch-control and the conditional B620 phase path in the
same frame order. Before processing the first frame, it validates the selector
count and preflights every future phase-history window, preventing a malformed
later selector schedule from leaving only the earlier pitch frames consumed.

Tests compare the window method with the same frames processed individually
and verify that a selector-count mismatch leaves both stateful sessions at
frame zero. Android workflow run `50618674388` for commit
`3b18e1a97590c560741f9648cc0762777f31646a` completed successfully: native
G2P/VSM/S5 tensor tests, editor unit tests, Debug APK assembly, and ARM64
native-library verification all passed.

G2P remains deferred until the model is complete. The Japanese ん phone is
exactly `N\` (one ASCII backslash).


## Native FFT staged execution progress — 2026-12-20

A successful Ghidra run \`50623375780\` produced artifact
\`17365131349\` (\`S5API_FFT_STAGE_TRACE.md\`, SHA-256
\`be47cea891200ec2f65f7c69b8562fccc1dfd7708fe85f2a53cb13c37c597792\`).
The exact \`FUN_1800800C0\` source confirms the 256-point branch uses:
- forward radix-eight prepass \`FUN_1800803F0\`;
- direct-order 16-Float \`FUN_18007DB00\`;
- alternate 16-Float \`FUN_18007DDC0\`;
- alternate radix-eight prepass \`FUN_180080940\`;
- a conditional final stage selected by \`param2\`.

New Kotlin work:
- \`S5MegpoidNativeFftAlternateSixteenFloatButterfly\`: direct Float32 port of \`FUN_18007DDC0\`, using coefficient entries [1..3].
- \`S5MegpoidNativeFftSixteenFloatStageKernel\`: direct-stage-order \`FUN_18007DB00\`, distinct from the direction-permuted 16-Float transform wrapper.
- \`S5MegpoidNativeFft256StageExecutor\`: executes the recovered 20-call 256-point branch for both \`param2=0\` and \`param2=1\`, with complete workspace/coefficient preflight before mutation.
- \`S5MegpoidNativeFft1024OuterStageExecutor\`: executes the eight-call \`FUN_180081080\` 1024-point outer plan, including four 256-point quarter schedules and mode order [1, 1, 0, 1].

Tests cover the alternate leaf vector, direct stage output order, the 256-point both-mode plan, the 1024-point four-quarter order, untouched workspace guards, and atomic rejection of short workspace/coefficient buffers.

CI caught one compile error in the first \`FUN_18007DDC0\` port: local name \`f21\` was reused for a later intermediate. It was renamed to \`f21Combined\` without changing arithmetic. The latest Android run for that fix and the new 256/1024 tests is still pending; do not mark this step CI-verified until a run at or after commit
\`e11c8b321193f880dd354f739c6bbe3d0743010a\` completes successfully.

The staged complex-workspace executors now sit behind the ported real-spectrum
split/join in FUN_180082A30 and the positive/negative wrappers of
FUN_180040630. Positive 1024 uses F170 → shared outer/inner stages → B930;
negative 1024 uses CB90 → shared outer/inner stages → C1C0, whose selector
resolves to 4 and therefore takes the native no-op branch for this size.
The forward adapter is available for B620 injection. The inverse adapter is
available to the output overlap-add session through an explicit runtime
factory; the portable normalized inverse remains the default.

The N=8/16/32 inverse adapter tests compare the raw native result to N times
the normalized reference and have passed Android CI. A 1024-point DC/cosine/
sine full-frame comparison is now queued in workflow 50630665148;
do not call the 1024 inverse numeric path verified until it completes.

Still open: aligned native FFT plan allocation/ownership, numerical
differential against the supplied native DLL (not merely the mathematical
reference), exact output descriptor scaling/window parity, B620 downstream
consumer, complete multi-frame scheduling and end-to-end PCM/WAV parity.
The B620 session continues to use the portable forward FFT by default; native
forward selection remains opt-in.

## VTB2 sequence position preflight and frame-path boundary — 2026-12-20

The active VTB2 sequence pipeline now exposes
`S5MegpoidSequenceFrameExecutionPlan`. It calculates the position count after
all three stride-2 Temporal stages, the Residual row 3 input, the positions
after each of the three Alternate stages, the Residual row order
[2, 1, 0], and the final sequence position count before any stateful residual
history is advanced. `run()` uses that plan and verifies each stage's actual
output count against it.

The output head for the supplied Megpoid model requires 513 complex bins.
For the current 3× Temporal / 3× Alternate geometry, 512 input positions
produce 512 output positions, while 513 input positions produce 520.
`minimumInputPositionsForOutputAtLeast(513)` now resolves that threshold,
and `S5MegpoidModelOperatorPreparation` rejects an undersized predicted
output before running the residual sequence session or mutating its history.

A separate native frame path also exists:
`FUN_18003ab70` builds a timed-phone event-to-frame map consumed by the
separate `FUN_180076080/FUN_180077520` generic VSM frame stack. The renderer
trace explicitly describes this generic frame stack as independent from the
Megpoid VTB2 multipart spectral head. Therefore the timed-frame map and its
frame-aligned phone matrix remain separately exposed metadata; they are not
automatically injected into the VTB2 sequence session. VTB2's exact input
window producer / 513-position source still needs its own active-call/dataflow
proof. This avoids claiming a guessed graph connection.

The new geometry tests cover the complete position plan, pre-mutation
rejection of insufficient residual windows, and the 512/513 output-bin
threshold. Android CI for the latest sequence-preflight and FFT-fixture-fix
commits is pending.


## Positive 1024-point forward real FFT integration — 2026-12-20

The positive complex direction's native boundary has been progressively connected:

- \`S5MegpoidNativeFftForwardDirectionPreStage\` ports \`FUN_18007F170\`.
  It applies the size-derived radix-eight input rearrangement and the
  coefficient recurrence lane before the staged core. Its 32/64-point
  regression tests verify deterministic Float32 output, coefficient-base
  offsets and preflight rejection.
- \`S5MegpoidNativeFftForwardDirectionPostStage1024\` ports the
  1024-point \`FUN_18007B930\` non-\`uVar5==8\` branch. For this model size,
  \`local_res8=8\`; it reads integer schedule entries [8..15], constructs
  240 complex-pair swaps, validates every aligned pair against the workspace,
  then applies the in-place permutation.
- \`S5MegpoidNativeFftForwardLargeComplexKernel\` composes
  \`FUN_18007F170 -> FUN_180081080/FUN_1800800C0 -> FUN_18007B930\`.
- \`S5MegpoidNativeFftComplexDirectionKernelSelector\` chooses the existing
  direct 4/8/16/32 kernels or the composed Megpoid 1024-point positive path.
- \`PreparedMegpoidRuntime.createNativeMegpoidForwardRealFftKernel()\` now
  builds the plan payload and returns a selectable
  \`S5MegpoidNativeForwardRealFftAdapter\`. The pitch/phase session factory
  accepts an injected \`S5MegpoidForwardRealFftKernel\`, so this adapter can be
  selected without changing the per-state history/interpolation code.

This path is deliberately opt-in. The default phase-session FFT remains
\`S5MegpoidForwardRealFft\` until direct differential comparisons with native
\`FUN_180040630\` output pass. The native plan payload is still ordinary Kotlin
arrays rather than the vendor's aligned 0x18-stride descriptor allocations;
the adapter's multi-frame B620 parity and the native +0x3330 downstream
consumer remain unverified.

The current Android workflow runs for the forward pre-stage, 1024 post-stage,
complex-kernel selector and 1024 adapter are:
- \`50626566325\` / \`50626570645\`: F170 implementation and preflight passed.
- Runs \`50627042262\`, \`50627073527\`, \`50627118402\`, \`50627186334\`,
  \`50627205292\`, and \`50627382268\` cover the successive 1024 post-stage,
  selector, runtime-factory and adapter tests. Confirm the latest result
  before counting this entire composite path as CI-verified.

The native 1024 complex forward path now includes the direction-specific
input pre-stage, four quarter-pass outer schedule, per-quarter 256-point
inner schedule, and final schedule-driven complex-pair reorder. It still
requires differential native numeric output tests before replacing the
portable reference in the default B620 runtime.


## Native inverse FFT and output-session selection — 2026-12-20

The negative branch of FUN_180040630 is now ported as
S5MegpoidNativeInverseRealFftAdapter:

1. Apply the optional upstream odd-bin sign flag (both components of odd bins).
2. Toggle the sign bit of every interior imaginary bin (native conjugation).
3. Move Nyquist real from Float index N to packed DC-imaginary index 1.
4. Clear indices N and N+1.
5. Double the first N Float values, matching the native x + x operations.
6. Execute negative FUN_180082A30 real split and the selected negative
   complex core; return the raw N-sample frame without adding an unproven
   1/N normalization.

The N=8/16/32 tests compare this native raw frame with N times the normalized
S5MegpoidInverseRealFft reference, including the upstream alternating-bin
flag, and passed in Android workflows
50630200381 and 50630203723 (both completed successfully).

S5MegpoidSpectralOverlapAdd now accepts an injected
S5MegpoidInverseRealFftKernel. The default remains the normalized portable
reference. PreparedMegpoidRuntime.createNativeMegpoidInverseRealFftKernel()
constructs the native adapter from the selected model FFT geometry, and
createNativeMegpoidSpectralOutputSession() opts the output overlap-add
session into that adapter without changing the default factory.

The new 1024-point inverse test checks every output sample for DC, cosine and
sine spectra at the expected native raw scale. It is pending in workflow
50630665148; keep its status separate from the already-passed smaller-size
tests. The inverse runtime output-session factory tests are pending in
50630569092 and 50630564600; the overlap-add injection tests passed in
50630426981.

This is still not a DLL differential test. Native aligned plan ownership,
precise output-window normalization, carrier/render-frame alignment and
end-to-end singing PCM/WAV remain open. G2P remains deferred until the model
graph is complete, and Japanese ん remains exactly N\ (one ASCII backslash).

## 1024-point inverse FFT coefficient-trace follow-up — 2026-12-22

The current Kotlin coefficient builder still lacks a direct differential test
against values produced by the supplied S5API.dll. Its 1024-size test currently
checks allocation length and finiteness; small-size tests check selected
recurrence anchors. These checks do not prove the 1024 native coefficient
table is exact.

The known Android failure remains narrowly scoped:
- Run `50983807665` completed with 1367 tests and one failure.
- `S5MegpoidNativeInverseRealFftAdapterTest.matches1024PointDcCosineAndSineFramesAtNativeRawScale`
  failed on the cosine vector at sample 65:
  actual `275.88123`, expected `943.6304`, maximum absolute error
  `721.6861`.
- This failure establishes a 1024 inverse-path numeric mismatch. It does not
  identify the coefficient builder as the cause.

The Ghidra trace script was extended in commit
`4ec37a14ae7add7f79302517e4ccd362b3fd77ef` to include:
- `FUN_180082220`: native Float coefficient-table constructor.
- `FUN_18004EC80`: FFT plan descriptor / coefficient-suffix setup.
- Direct xrefs and call-instruction windows for both routines.

No new Ghidra workflow run or trace artifact was returned for that script
commit at the time of this update. The new function trace must remain
**pending** until an actual artifact is produced and inspected.

Android run `50985093522` for the pitch-automation handoff commit
`33b1745f08b3902349858f5d88aa4c288e431c8c` was still reported
`in_progress`; the native G2P/VSM/S5 test step had completed successfully,
while editor unit tests / debug APK assembly had not yet reported a result.

Branch comparison for this follow-up:
- `work/megpoid-runtime-integration` remains the common implementation base;
  the active branch is 502 commits ahead and 0 behind.
- `work/megpoid-pitch-to-f0-bridge-step1` remains divergent (440 ahead,
  7 behind); its nullable diagnostic F0 view was restored selectively earlier.
- `feat/megpoid-active-block-tensor-map-step2` is also divergent (2709 ahead,
  128 behind), and does not contain the current coefficient-builder source
  files at the inspected paths. No broad merge is justified.

Do not change FFT coefficients or stage formulas until the new static trace
or an independent vendor-output comparison identifies the mismatch. Continue
to keep the native inverse adapter opt-in; the portable reference remains the
default. End-to-end Megpoid PCM/WAV parity is still unverified.
