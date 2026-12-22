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

## Phase-state initialization and transform activation

The render-state initializer clears the previous phase and previous F0 to
zero, then allocates the raw phase array to the configured frame sample
count. When the phase-randomization flag at root word `+0x7E6` is enabled,
it seeds the initial phase from the stateful generator rooted at `+0x7E7`;
otherwise the zero initialization remains.

The same initializer sets up the two-value delayed theta/F0 ring when the
phase-transform configuration is active:

- root word `+0xCD2` is initialized to `root[0x180] + 1` slots;
- root word `+0xCD3` is set to 2 floats per slot;
- root word `+0xCD4` (the write cursor) is reset to zero;
- the backing float array at root `+0xCD6` is allocated as
  `(root[0x180] + 1) * 2` values and starts zero-filled.

The model/configuration loader writes the phase-related activation flags,
including root byte `+0x1F71`. When that flag is set, the initializer
prepares a single transform state for the ordinary configuration, or a list
of states when the configured state count is at least two. The render hot
path later dispatches through `FUN_18012B310` for one state or
`FUN_18012B330` for multiple states. That multi-state wrapper falls back
to scalar processing unless its geometry and CPU-feature checks permit the
batched `FUN_18012BB30` route.

This makes the stage ordering explicit: raw F0-to-phase generation, optional
golden theta-track replacement, delayed theta/F0 selection, then the
per-state `FUN_18012B620` transform. The latter is not simply another
F0-to-theta conversion.

## Confirmed render-worker handoff for the B620 spectrum — 2026-12-20

The recovered callsite at `FUN_1800c7ad0 + 0x8278` gives the scalar
per-state wrapper these arguments:

| ABI input | Caller value | Role established by the callee |
|---|---|---|
| RCX | `[renderRoot + 0x3328]` | Per-state wrapper; `FUN_18012b310` dereferences its first pointer and forwards the concrete B620 state. |
| RDX | `[renderRoot + 0x3330]` | Destination for the transformed one-sided complex spectrum. |
| R8 | `[renderRoot + 0x1F80]` | Input raw phase-track samples appended to the B620 history ring. |
| XMM3 | caller's `XMM10` scalar | Current frequency/control scalar consumed by B620's interpolation geometry. |
| stack argument | `R15D` | Lag-window selector. |

This distinction is confirmed by the B620 decompilation, not inferred from
the field names: after writing the input phase samples, calculating the
lagged phase-difference track, applying direct/recursive interpolation, and
calling `FUN_180040630`, B620 copies exactly
`fftSize / 2 + 1` complex bins to its second argument with `memcpy`.
It then applies the optional odd-bin sign inversion in that destination.
The transform result is therefore an output buffer at render-root
`+0x3330`, not a return value and not the raw phase pointer at `+0x1F80`.

The scalar at render-root `+0x36A8` is a separate interpolated
per-frame control. The render worker reads the frame-control index at
`+0x3684`, the control array at `+0x3690`, the fallback scalar at
`+0x3678`, and an additional source at `+0x3570`; it stores the resulting
value at `+0x36A8`, then passes it through a later multi-state control
branch. It is not the multipart `theta_ctr`.

The actual multipart `theta_ctr` is established separately below: the
renderer reads the midpoint sample from its ordinary raw phase track at
root `+0x7E0`, writes that sample together with current F0 to the delayed
`+0xCD6` ring, selects delayed theta/F0 according to `+0x1F71` and
`+0xDB2`, then uses the selected theta scalar to build each part's
rotation coefficients. B620's complex spectrum at `+0x3330` remains a
different output type and must not be relabelled as `theta_ctr`.

## Native multipart theta_ctr producer and history selection — 2026-12-20

The complete scalar producer is visible in the main render worker
`FUN_1800c7ad0`:

1. The ordinary raw phase accumulator is stored at render-root `+0x7E0`.
2. The current frame's midpoint sample is read at
   `rawPhaseTrack[frameSamples / 2]`.
3. The worker writes the pair `[midpointTheta, currentF0]` to the current
   slot in the two-float ring at `+0xCD6`, whose slot count is
   `root[+0xCD2] = root[+0x180] + 1` and whose write cursor is `+0xCD4`.
4. After incrementing/wrapping the cursor, F0 is selected from
   `writeCursor - historyDelayFrames - 1`.
5. Theta is selected from `writeCursor - historyDelayFrames` only when
   root byte `+0x1F71` is set and root word `+0xDB2` is clear. Otherwise
   theta uses the same slot as F0.
6. The selected theta scalar becomes `local_1b0`; the selected F0 is
   `fVar40`. The multipart loop uses `local_1b0` when constructing its
   per-part phase rotations, and the diagnostic path labels that same scalar
   `theta_ctr`.

This is the exact behavior already represented by
`S5MegpoidThetaCenterHistoryBuffer`. Its ring length, pair layout,
write/wrap order, selector flags and zero-filled startup behavior match
the decompilation. Existing tests cover the one-frame-newer theta mode,
normal aligned theta/F0 mode, the `+0xDB2` override, zero delay, ring wrap
and reset.

The Android path now has an explicit typed handoff:
`S5MegpoidRuntimeOptionsDescriptor.buildMultipartOutputModulation(positionCount,
delayedThetaAndF0)` uses the ring-selected theta and F0 pair, and
`S5MegpoidModelOperatorPreparation.processExplicitPhoneScheduleToPcmWithPitchControls(...,
delayedThetaAndF0, ...)` passes that pair into the active VTB2 multipart
output route. This prevents callers from accidentally pairing theta from
one frame with F0 from another.

This scalar multipart rotation path is separate from the B620 spectrum
path. The B620 transform receives raw phase at `+0x1F80`, uses its own
state at `+0x3328`, and writes a one-sided complex spectrum to `+0x3330`.
Its vendor FFT executor/plan lifecycle and full downstream numerical parity
remain open; that complex buffer is not the scalar `theta_ctr`.

## VEA implementation boundary

- `S5MegpoidPhaseTrackAccumulator` produces the ordinary raw phase
  track whose midpoint sample enters the native theta/F0 ring.
- `S5MegpoidThetaCenterHistoryBuffer` implements the native delayed
  theta/F0 ring and supplies the exact scalar `theta_ctr` plus matching
  delayed F0 consumed by multipart modulation.
- `S5MegpoidRuntimeOptionsDescriptor` and
  `S5MegpoidModelOperatorPreparation` now provide a typed handoff from that
  delayed pair into the active VTB2 multipart modulation/output path.
- The golden `theta.bin` vector is not connected to the editor's note or
  pitch-expression model. No application feature should read
  `MRW_GOLDEN_INJECT` or silently treat this file as user-authored
  automation.
- The separate `FUN_18012B310` / `FUN_18012B620` phase-spectrum route is
  still incomplete: vendor FFT executor/plan ownership, native numeric
  parity, state scheduling and full downstream use of its `+0x3330`
  complex spectrum remain open.

Evidence: static Ghidra/decompiler output for `FUN_1800cd0f0`,
`FUN_1800c7ad0`, and the later phase/output consumer in the supplied
`S5API.dll`, with corresponding callsite/disassembly windows in the
renderer-core analysis artifact. No Windows renderer execution or golden
reference audio comparison was performed.

## Downstream per-state phase transform boundary — FUN_18012B620

The renderer also has a separate per-state transform after constructing the
raw phase track. When the phase-history flag at root byte `+0x1F71` is set
and the state handle at root `+0x3328` is valid, the caller invokes
`FUN_18012B310`, which forwards to `FUN_18012B620`. Its call supplies the
per-state data at `+0x3330`, the phase-track pointer at `+0x1F80`, a
current scalar in XMM3, and a selector as a stack argument. For multiple
states, `FUN_18012B330` chooses scalar `FUN_18012B620` or batched
`FUN_18012BB30` according to state count, state geometry and CPU capability.

The scalar transform's state-relative accesses establish this partial layout.
The offsets below are byte offsets from the state base (the decompiler types
the base as `int*`, so expressions such as `param_1[0x16]` are four-byte
word indexing):

| State-relative byte offset | Observed use |
|---:|---|
| `+0x00` | input samples per frame; history write stride |
| `+0x04` | output track length |
| `+0x08` | FFT size; output copy uses `fftSize / 2 + 1` complex bins |
| `+0x0C` | geometry scalar used with the current frequency parameter |
| `+0x10`, `+0x14`, `+0x18` | lag/history selection controls |
| `+0x20` | input/control float-vector pointer |
| `+0x30` | not assigned by the current B620 decompilation |
| `+0x38` | transform-executor object; passed as the first argument to `FUN_180040630` |
| `+0x40` | address of the executor's second-argument context object |
| `+0x48` | Float work-array pointer stored at context `+0x08`; transformed in place, then copied as complex bins |
| `+0xA0` | alternate raw-kernel buffer used by recursive interpolation |
| `+0x58` | float history-ring pointer |
| `+0x70` | 32-bit circular-ring mask |
| `+0x78` | 64-bit monotonically increasing sample cursor; also the cumulative samples-written count |
| `+0x80` | odd-bin sign-inversion flag |
| `+0x84`, `+0x88`, `+0x8C` | interpolation-shape count, offset and mode flag |
| `+0x90`, `+0x98` | recursive interpolation coefficients |

The scalar decompilation confirms the byte offsets directly despite the
decompiler expressing the state base as `int*`:

- `param_1[0x1C]` is the 32-bit ring mask at byte offset `+0x70`.
- The 64-bit value dereferenced at `param_1 + 0x1E` is the sample cursor at
  byte offset `+0x78`.
- Each sample is written to
  `history[((uint32_t)cursor + sampleIndex) & mask]`.
- After the frame write, the same 64-bit cursor is incremented by the frame
  sample count. It is not reduced modulo the ring capacity.
- `+0x68` is not the ring mask in this function and remains unassigned here.

The function then selects a lagged reference using the selector and the
`+0x10 / +0x14 / +0x18` controls, derives output values from historical
phase differences, executes the configured transform, copies the one-sided
complex spectrum, and may invert both components for selected odd bins.

The scalar decompilation also exposes the lag-window address calculation.
Using `frameSamples = state[+0x00]`, the post-append cursor at `+0x78`,
selector argument `selector`, and the three controls at `+0x10/+0x14/+0x18`:

```text
frameOrdinal = cursor / frameSamples
historyStart = ((selector - 1 + (frameOrdinal - state[+0x10]))
                * frameSamples) - state[+0x14]
referenceCandidate = historyStart + state[+0x18]
```

The reference sample is read only when
`0 <= referenceCandidate < cursor`; otherwise the scalar routine leaves its
reference value at zero. Each output position uses
`historyStart + outputIndex` with the same logical cursor bound, then reads
the physical slot through the ring mask. This bounds check does not additionally
require the absolute index to lie in the currently retained ring window; an
older but logically in-range index can therefore address a slot that has since
been overwritten.

The Android implementation now has two separately tested operations:
`resolveNativeLagWindow` reproduces the address calculation, and
`buildNativePhaseDifferenceTrack` reads the selected reference (or zero when
unavailable) and emits
`history[historyStart + outputIndex] - referencePhase` for each logically
valid output sample. Invalid output sample positions remain zero. The latter
helper intentionally stops before the interpolation/sinc weighting, FFT
execution, spectrum copy, and odd-bin sign inversion later in
`FUN_18012B620`.

The direct (non-recursive) interpolation-weight branch is also recovered
at scalar level. With `frequency = param_4`,
`geometry = state[+0x0C]`, `shapeCount = state[+0x84]`, and
`shapeOffset = state[+0x88]`:

```text
safeFrequency = max(frequency, 1.0e-5)
frequencyLimit = floor((float(geometry) * 0.5) / safeFrequency)
normalizationScale = sqrt(2 / max(frequencyLimit, 1))
positiveGate = 0 if frequency <= 0 else 1

if shapeCount < 2:
    denominator = 2 * sin(phaseDifference / 2)
    kernel = (cos(phaseDifference / 2)
              - cos((frequencyLimit + 0.5) * phaseDifference))
             / denominator           if abs(denominator) > 1.0e-6
    otherwise kernel = 0
else:
    taps = max(0, floor((frequencyLimit - shapeOffset) / shapeCount) + 1)
    denominator = sin(shapeCount * phaseDifference / 2)
    if taps <= 0: kernel = 0
    elif abs(denominator) <= 1.0e-6:
        kernel = sin(shapeOffset * phaseDifference) * taps
    else:
        kernel = sin(((taps - 1) * shapeCount / 2 + shapeOffset)
                     * phaseDifference)
                 * sin((shapeCount * phaseDifference / 2) * taps)
                 / denominator

kernelWeight = kernel * normalizationScale * 0.1 * positiveGate
directOutput = kernelWeight * perOutputMultiplier
```

The Android `S5MegpoidNativeInterpolationWeightsBuilder.buildDirect`
implements this branch for mode byte `+0x8C == 0`. It preserves the
native float/double boundaries in the normalization and gain stages. The
`+0x08` per-output vector is passed in as an opaque multiplier; its upstream
semantic identity is not renamed to a guessed window type.

### Recursive mode — `+0x8C != 0`

The scalar decompilation confirms that recursive mode writes the unmultiplied
kernel value to the alternate buffer at `+0xA0`, then performs a sequential
double-precision recurrence into the ordinary scratch buffer at `+0x48`.
Both recurrence histories start at zero for each transform call:

```text
previousRawKernel = 0.0
previousAccumulator = 0.0

for i in output positions:
    rawKernel = float(alternateBuffer[i])
    accumulator = (rawKernel + previousRawKernel) * double(state[+0x90])
                  + previousAccumulator * double(state[+0x98])
    scratchOutput[i] = float(accumulator) * inputMultiplier[i]
    previousRawKernel = rawKernel
    previousAccumulator = accumulator
```

The cast to float occurs before multiplication by the per-output multiplier.
The scalar path and the unrolled batch path use the same dependency order;
the batch function initializes the two double histories per state and then
processes four values at a time plus a scalar tail. The Android
`buildRecursive` helper ports this recurrence while keeping the raw-kernel
buffer, double accumulator trace, and final float output separately visible.
Tests cover lengths 1 through 7 to exercise both four-wide batch-sized vectors
and the scalar-tail lengths, while the Kotlin implementation deliberately
remains scalar. The helper does not yet port the surrounding batch scheduler
or FFT execution.

### FFT output handoff and odd-bin sign inversion

After the configured executor call, the scalar routine copies
`fftSize / 2 + 1` complex-float bins from the state +0x48 result area to
the caller's output buffer. The byte count is
`(fftSize / 2 + 1) * 8`. If the one-byte flag at +0x80 is nonzero, it
starts at complex-bin index 1 and advances by two; for each such odd bin it
XORs the sign bit (`0x80000000`) of both the real and imaginary Float.
This is a sign-bit operation, not a general arithmetic negation, and it
preserves the non-sign payload bits.

Android implements this output boundary in
`S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum`. It copies only the
one-sided bin range, leaves even bins unchanged, and uses raw Float-bit XOR
for both components of odd bins when enabled. The additional Ghidra trace of `FUN_180040630` confirms its argument
roles: the +0x38 object is used to select the transform plan table through
its own +0x08 field; the second argument is the address +0x40, and the
executor obtains its Float work array from that context's +0x08 field
(state +0x48). The executor runs the core transform in place on that array
and performs its mode-0 real-spectrum postprocessing before B620 copies the
one-sided result. Creation, ownership, initialization and reuse lifetime of
the +0x38 object, +0x40 context and +0x48 array are still unresolved. The
handoff helper does not port the executor or its FFT math.

### Executor direction and real-spectrum wrapper boundary

The scalar `FUN_180040630` body shows two executor modes:
- mode 0 calls `FUN_180082A30` with direction argument `+1`, then performs
  the forward real-spectrum packing/postprocessing.
- mode 1 prepares the one-sided complex input (including odd-bin imaginary
  sign-bit inversion and endpoint/real-pair setup), then calls
  `FUN_180082A30` with direction argument `-1`.

The executor first computes a plan-table index with
`FUN_18007A000(fftSize)`. For positive signed-int sizes, the helper returns
the highest set-bit position, exactly `floor(log2(fftSize))`. Android now
implements this isolated mapping in `S5MegpoidNativeFftPlanIndex` using
`31 - Integer.numberOfLeadingZeros(fftSize)`; it does not accept zero or
negative values because those are not valid FFT geometries in this path.
The executor reads two per-size plan/twiddle pointers from the executor
object's table at `object + 0x08 + index * 0x18` and
`object + 0x10 + index * 0x18`. The table's range initializer is `FUN_180010110`. It computes a lower
and upper exponent with `FUN_18007A000`, ensures the descriptor table can
hold the inclusive exponent range, and calls
`FUN_18004EC80(entry, 1 << exponent)` once for each exponent from lower to
upper. The table entries have a 0x18-byte stride, matching the executor's
two pointer reads at +0x08 and +0x10 within each entry. When current capacity
is insufficient, the initializer calls `FUN_18000CA10` to grow the table.
During a shrink, it walks the discarded 0x18-byte entries and calls
`_aligned_free` separately on each entry's +0x08 and +0x10 fields, then
zeros both pointers. Thus these two fields are independently owned aligned
allocations, not inline scalar coefficients.

`FUN_18004EC80(entry, N)` initializes one descriptor:
- `entry + 0x00`: stores the FFT size N.
- `entry + 0x08`: 32-byte-aligned `uint32` buffer with
  `int(sqrt(N / 2) + 2)` elements; it is zeroed before use.
- `entry + 0x10`: 32-byte-aligned Float buffer with `N / 2` elements;
  it is also zeroed before use.

When the schedule-buffer metadata indicates the current size is not prepared,
the initializer calls `FUN_180082220(N / 4, entry+0x08, entry+0x10)`.
The schedule builder sets its first two uint32 entries to `N/4` and `1`.
For larger schedules it emits additional stage/offset values into the integer
buffer. Its Float companion starts with `1.0` and `cos(pi/4)`; it then
generates cosine/sine coefficient groups using
`step = atanf(1.0) / (N / 8) = 2*pi/N`. The `N/8 == 4` case (the 32-point plan) has a compact
special path; larger inputs build further recursive groups. In
`FUN_18004EC80`, a subsequent pass extends this Float table from the
already prepared `N/4` prefix and stores additional 0.5-scaled sine/cosine
values.

This confirms the second buffer is a structured coefficient table and the
first is an integer stage schedule, not simply a generic interleaved twiddle
array. Android now ports the two buffer-generation paths separately:
`S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule` reproduces
the integer schedule metadata and recursive stage/offset expansion;
`S5MegpoidNativeFftCoefficientTableBuilder.build` reproduces the
`FUN_180082220` hierarchical Float prefix and the
`FUN_18004EC80` suffix extension. The coefficient builder preserves the
native order of cosine/sine generation and stage-block copies. Neither helper
allocates descriptor memory or executes the FFT itself. Storage geometry
remains modeled separately in `S5MegpoidNativeFftPlanDescriptorLayout`.

The latest static report also resolves the major dispatch shape of the two
complex kernels. Both have explicit 4- and 8-point base butterflies and a
special 32-point reorder path. For larger sizes, they share a staged core:
`FUN_18007FFF0` below `0x81`, `FUN_1800800C0` below `0x201`, and
`FUN_180081080` at or above `0x201`. The negative-direction kernel
(`FUN_18007D700`) uses preparation/post-stage helpers
`FUN_18007CB90` and `FUN_18007C1C0`; the positive-direction kernel
(`FUN_18007FCA0`) uses `FUN_18007F170` and `FUN_18007B930`.
Both also call `FUN_18007DB00` for their shared small/medium-size path and
`FUN_18007E140` for the fixed-size permutation stage.

`FUN_180082A30` is a real-transform wrapper around these direction-specific
complex FFT kernels. It performs real-spectrum split/recombination with the
supplied per-size table values. Therefore the mode-1 call in C740 is not just
a generic FFT call; its preconditioning, plan table, and direction-specific
kernel path must be retained for native parity.

### Fixed-size kernel coefficient consumers

The direction kernels have explicit small-size branches before entering the
large staged core:
- Sizes 4 and 8 use direct scalar butterfly expressions.
- The 16-point small path calls `FUN_18007DB00`; its helper reads the first
  Float coefficient at plan-table offset +0x04.
- The 32-point path calls `FUN_18007E140`, which reads Float coefficients
  at +0x04, +0x08 and +0x0C before writing its 32-sample result. The
  direction wrapper then performs a direction-specific output reorder.
- `FUN_18007DDC0` is a secondary 16-value butterfly used from the
  small-stage core; it reads the coefficient entries at +0x04/+0x08/+0x0C.
- `FUN_18007E820` is a 32-value butterfly used inside staged kernels and
  reads multiple coefficient entries from +0x04 through +0x24.

For sizes above 32, the negative direction applies `FUN_18007CB90` before
the staged core and `FUN_18007C1C0` afterward; the positive direction uses
`FUN_18007F170` and `FUN_18007B930`. At and above 0x201, the
`FUN_180081080` outer core recursively reduces the size with
`FUN_1800803F0`, then uses `FUN_1800800C0` and alternates
`FUN_180080940`/`FUN_1800803F0` across later stages. This is a staged
mixed-radix implementation, not one uniform butterfly loop.

Android now also assembles the integer schedule and Float coefficient arrays into
`S5MegpoidNativeFftPlanDescriptorPayload` via
`S5MegpoidNativeFftPlanDescriptorBuilder`. It applies the post-initialization
metadata update to schedule[1] when the suffix-extension branch is entered.
This returns logical payload data only: it does not allocate 32-byte-aligned
native buffers, own native pointers, or execute the FFT.

Android now implements the exact direct 4/8-size arithmetic from
`FUN_18007D700` and `FUN_18007FCA0` in
`S5MegpoidNativeFftSmallButterfly.transformInPlace`. The 4-size branch is
identical for both direction modes; the 8-size branch preserves each
direction's distinct output ordering and signs. The helper touches only the
first `fftSize` Float values and rejects sizes outside 4 and 8. It deliberately
does not implement `FUN_180082A30` real-spectrum pre/post-processing, the
16/32-point coefficient butterflies, the staged large FFT, or transform
normalization. This is a small complex-kernel subset, not a complete FFT executor.

The 16-Float branch is now ported as
`S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace`. It reproduces
`FUN_18007DB00` using coefficient-table element [1] (native byte offset
+0x04), then applies the exact direction-specific reorder observed in
D700/FCA0. The shared arithmetic and both output permutations are tested
against fixed N=16 work vectors. It now also includes the N=32
`FUN_18007E140` branch in
`S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace`. This path
consumes coefficient-table entries [1], [2], and [3], then uses the
direction-specific reorder from D700/FCA0. Tests use the N=32 descriptor
coefficient table and a fixed 1..32 work vector. Larger staged transforms
and the surrounding real-spectrum wrapper remain excluded.

## Inverse transform and waveform assembly — FUN_18012C740

The main render loop in `FUN_1800C7AD0` calls the forward/model phase
transform path (`FUN_18012B310` / `FUN_18012B330`) and later calls
`FUN_18012C740` at `0x1800CCAFD`. The callsite passes render-root +0x80
as the inverse-state wrapper (RCX), render-root +0x4F8 as the source
one-sided spectrum pointer (RDX), and RBX as the current output-frame pointer
(R8). The inverse helper performs a distinct operation:

1. It copies `fftSize / 2 + 1` complex bins into its own work array at
   state +0x38.
2. If its odd-bin flag at state +0x90 is set, it XORs the sign bits of both
   components of bins 1, 3, 5, ...
3. It calls `FUN_180040630` with mode 1, using an executor object at state
   +0x28 and a work-array context beginning at state +0x30 (the Float pointer
   used by the executor is at state +0x38).
4. It divides exactly the first `fftSize` time-domain Float samples by
   `float(fftSize)`.
5. It stores the normalized frame into an overlap-history ring and performs
   frame overlap-add, then applies the output window vector at state +0x60.

The Kotlin helper `S5MegpoidNativeInverseFftFrameNormalizer` now ports only
step 4, preserving the exact Float division and leaving any extra scratch
tail unchanged.

The inverse-state fields observed in C740 are separate from the B620
per-state phase-transform structure:

| Inverse-state offset | Observed use |
|---:|---|
| `+0x08` | FFT size |
| `+0x28` | transform-executor object passed as argument 1 |
| `+0x30` | address of the executor's second-argument context |
| `+0x38` | Float transform work-array pointer |
| `+0x60` | output window vector |
| `+0x78` | overlap-history ring pointer |
| `+0x90` | odd-bin sign-inversion flag |
| `+0x1C` | overlap-history ring mask |
| `+0x20` | overlap-history write cursor |

The history ring is indexed by frame slot and FFT sample:
`((cursor & mask) * fftSize) + sampleIndex`. C740 writes the current frame's
pre-clear output-buffer value multiplied by the normalized inverse-transform
sample into the current ring slot, advances the frame cursor, clears/prepares
the output buffer via `FUN_18000FA00`, sums prior overlapping ring slots,
then multiplies the output frame by the window at +0x60. The arithmetic is
visible, but the precise meaning of the `param_3` pre-clear frame values
and the helper's clear semantics still need decompilation.

The newly traced `FUN_18012C730` is **not** the inverse-state initializer:
it only writes a Boolean flag at +0x1499 in the adjacent phase-state object
used by `FUN_18012B150`. Likewise `FUN_18012B450` and `FUN_18012B470`
copy arrays belonging to that adjacent object. Therefore the inverse-state
allocation/initialization owner is still unknown.

### Output-frame clear before overlap-add

The C740 call passes a zero-valued local as the third argument to
`FUN_18000FA00` and uses `param_3 + frameSampleCount` as the end pointer.
The decompiled helper takes its zero-fill branch and calls
`memset(output, 0, end - output)`, rounded to complete 32-bit words.
Therefore this C740 invocation clears exactly the current frame's
`frameSampleCount` Float values before accumulating prior ring slots.

Android implements this invocation as
`S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace()`. It clears only
the requested frame prefix, preserves any work-buffer tail, and rejects
negative or out-of-range lengths. This helper models the zero-valued call
site only; other fill modes in generic `FUN_18000FA00` are not exposed as
part of the VEA synthesis contract.

### Overlap-add range planning

The C740 overlap loop iterates the configured overlap-frame count and computes
the source/output intersection for each prior frame. With
`M = frameSampleCount`, `H = overlapHalfLimit`,
`N = fftSize`, and `a = alignmentOffset`, iteration `j` computes:

```text
start = max(0, min(H, -((a - j) * M)) + N / 2)
end   = max(0, min(H, (1 - (a - j)) * M) + N / 2)
outputStart = (end <= M) ? (M - end) : 0
sampleCount = end - start
historySlot = (cursorAfterAppend - j - 1) & historyMask
historySampleStart = start
```

Only entries with positive `sampleCount` are accumulated. The source
history index is `start`; the output leading offset is applied only to the
destination pointer. Expanding the native pointer expression cancels the
destination offset:
`(start - outputStart) - outputBase + (outputBase + outputStart + j) = start + j`.
Therefore the history read is
`history[historySlot * fftSize + start + j]`, while the output write is
`output[outputStart + j]`. The Android
`S5MegpoidNativeOverlapAddRangePlanner` returns these independent source and
destination spans plus the unsigned history frame slot, but deliberately does
not allocate or index the underlying history ring. Its tests cover ordinary
spans, nonzero output leading padding, unsigned cursor wrap, empty ranges,
and ring-mask geometry.

### Sample-level overlap-add processor

`S5MegpoidNativeOverlapAddProcessor.processFrame` now ports the observed
C740 order while receiving all memory from its caller:

1. Write `frameValuesToOverlap[i] * normalizedInverseFrame[i]` into
   `history[(cursor & mask) * fftSize + i]` for all `fftSize` samples.
2. Increment the 32-bit unsigned frame cursor.
3. Clear exactly `frameSampleCount` output samples.
4. For every positive overlap span, add
   `history[historySlot * fftSize + historySampleStart + j]` into
   `output[outputSampleStart + j]`.
5. Multiply the output frame prefix by the supplied output-window vector.

The +0x48 frame-value vector, normalized inverse frame, output buffer, output
window, and +0x78 history storage are explicit arguments. This avoids assuming
that the native +0x48 vector aliases the external `param_3` output pointer.
The helper validates the caller-provided ring length against
`(mask + 1) * fftSize`; it does not allocate, clear, or claim ownership of
that storage. Tests cover current-frame write, previous-frame overlap-add,
window application, cursor wrap, and undersized buffers.

The inverse FFT itself, overlap-history allocation/lifetime, and output frame
geometry remain separate questions.

Several index/control fields in this structure are still opaque, and the
complete transform schedule (including the batched implementation) has not
been differentially checked. VEA therefore keeps this B620 complex-spectrum
path separate from `S5MegpoidPhaseTrackAccumulator` and
`S5MegpoidThetaCenterHistoryBuffer`. The latter two now do produce and
select the scalar theta/F0 pair consumed by multipart modulation; they do
not by themselves complete the distinct B620 spectrum transform.

## Android phase-transform history write stage — 2026-12-19

The first stateful storage component for the downstream transform is now
ported as `S5MegpoidPhaseTransformHistoryBuffer`. It models only the
confirmed fields from the per-state object:

| Native state offset | Android representation |
|---:|---|
| `+0x58` | float ring storage |
| `+0x70` | ring mask; capacity is mask + 1 |
| `+0x78` | one 64-bit logical sample cursor / cumulative sample count |

Each input frame is copied in sample order to
`history[((uint32_t)cursor + sampleIndex) & mask]`. The single 64-bit
cursor at `+0x78` advances by the frame length and is not reduced on ring
wrap; the `+0x70` mask is applied only to each physical ring index. The
Android `totalSamplesWritten` property is now an alias of this same cursor,
not an independently stored native field. The implementation validates the
power-of-two mask, finite input values, and counter overflow. Tests cover
multi-frame appends, ring wrap, a frame longer than the retained capacity,
reset, and invalid geometry.

The storage, lag-window selection, reference lookup, phase-difference
input track, direct kernel weights, and recursive weighting recurrence are now
represented in Android as separate helpers. The following native operations
remain outside this component: the per-state descriptor/activation and full
batch scheduler, configured FFT execution, one-sided complex-spectrum copy,
and odd-bin sign inversion. The +0x10/+0x14/+0x18 address roles are known well
enough to calculate the lag window, but complete mode/selector behavior still
needs differential verification. This stage is not yet connected to the
user-note path because the per-state descriptor/activation and transform
geometry must be prepared first.