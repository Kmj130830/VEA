# S5API four-part output modulation

Date: 2026-11-26

## Evidence scope

This note describes static Ghidra analysis of the supplied Windows S5API module and the corresponding Android scalar port. The DLL was not executed as an Android renderer, and no bit-exact native audio comparison is claimed.

## Native option fields

The AI Megpoid V7 post-residual multi-part output path uses two independent
optional booleans. Both are read from the selected
`5be3f5d6495f68286523e230e2d0d9a4 / 154c806ba4d274fad9c7484acdc1779e /`
runtime-options object by `FUN_1800ced10`.

| Render-root field | Getter | Lookup key | AI Megpoid V7 value |
|---|---|---|---|
| `+0x3405` | `FUN_1800e3030` | `7a5a0ba0ba2f00ab8a0a0d538add0e6d` | Boolean `true` |
| `+0x3411` | `FUN_1800e2770` | `ef12c1f702abd89b2e1f07a126cc5411` | Boolean `true` |

Both default to false when absent. The first flag gates the nearest-part
mask; the second selects the threshold rule when D04 is true.

When `+0x3405` is true, native also reads the string property returned by
`FUN_1800e2e70` (key
`184ef4ded83d0b35d809a7f1b09b1066`). It must equal the compiled
identifier `117fd5ea7e76f7852c197a284c4dd3bc`; otherwise the native
initializer raises E101B. The installed AI Megpoid VTB2 contains that exact
string. The Android options loader enforces the same guard and fails closed
when the string is absent or different.

The relevant scalar parameters are loaded into integer-backed root words:
D02 uses native truncation from 133.34 to 133, and D03 is 25. D04 is true.
For the supplied AI Megpoid settings, the active threshold is therefore
`133 + 25 = 158`.

## Per-position and per-part coordinates

For each output position p, let:

```text
step = param[4] / param[1] = 32000 / 1024 = 31.25
f0   = max(F0, 1e-5)
u    = p * step / f0
base(k) = k + 1                    where k = 0..3
```

S5API has three coordinate implementations:

- `FUN_1800c3930` dispatches to `FUN_1800c4080` when
  `FUN_1800dc2e0()` returns zero, and to `FUN_1800c39f0` otherwise.
  Both helpers materialize every part's locations/distances before the
  mask pass.
- The SSE-style `FUN_1800c4080` converts the cycle quotient to int32,
  truncating toward zero:
  `cycle = trunc((u - base(k)) / 4)`.
- The AVX-style `FUN_1800c39f0` uses `vroundps(..., 8)`; with the
  ordinary MXCSR nearest-even mode this is:
  `cycle = roundToNearestEven((u - base(k)) / 4)`.
- The inline scalar fallback uses `roundf((u - base(k)) / 4)`, with
  half values away from zero.

The Windows caller has an `MRW_MODROT_SIMD=0` override to force the inline
scalar path. Otherwise, the callsite first evaluates `FUN_1800dc2e0`:

- `FUN_1800dc2e0` checks CPUID leaf 1 for OSXSAVE, AVX and FMA, verifies
  that XCR0 has the XMM/YMM state enabled, then checks CPUID leaf 7 EBX
  bit 5 (AVX2). It returns nonzero only for the AVX2-capable route.
- When that check succeeds, `FUN_1800c3930` dispatches to the 8-lane
  AVX helper `FUN_1800c39f0`.
- When AVX2 is unavailable, the caller checks the processor feature level
  returned by `FUN_18003cbe0`. Feature level 3 selects the inline scalar
  fallback; other levels use `FUN_1800c3930`, which dispatches to the
  4-lane SSE helper `FUN_1800c4080`.

AI Megpoid has four parts, within both table helpers' supported ranges.
Android does not execute x86 SSE/AVX instructions: its default Kotlin path
reproduces the 4-lane SSE helper's truncation and polynomial semantics as
the portable baseline. Callers can select the AVX helper's nearest-even
rounding mode for comparison, or the inline scalar `roundf` mode.

For the SSE table path:

```text
location(k) = max(base(k), trunc((u - base(k)) / 4) * 4 + base(k))
distance(k) = abs(u - location(k)) * f0
```

For the AVX table path, replace `trunc` with MXCSR nearest-even rounding.
For the inline scalar path, replace it with `roundf`.
The four locations and distances are materialized for all parts before the
mask pass. The SSE and AVX table helpers reduce their phase in turns using
`theta_ctr * 0.15915494 * location(k)` and evaluate the following
quarter-wave polynomial. SSE uses truncation for quadrant reduction; AVX
uses MXCSR nearest-even rounding:

```text
P(z) = ((((0.00016044118*z - 0.004681754)*z + 0.079692625)
          *z - 0.6459641)*z + 1.5707964)

turn = theta_ctr * 0.15915494 * location(k)
D46  = signed(P(x_sin*x_sin) * x_sin)
D4C  = -signed(P(x_cos*x_cos) * x_cos)
```

Here `x_sin` and `x_cos` are produced by the native two-stage
fractional-turn/quadrant reduction; the sign toggles when the reduced
quadrant integer is odd. Android ports the same polynomial in both table
modes, using truncation in `SIMD_SSE_TABLE_TRUNCATION` and nearest-even
rounding in `SIMD_AVX_TABLE_NEAREST_EVEN`. The scalar fallback
`INLINE_SCALAR_ROUNDF` uses native `roundf` for locations and platform
`cos/sin`, matching the inline scalar branch.

For unvoiced frames, rotation is identity: D46=1 and D4C=0.

## Native gain/mask rule

When `+0x3405` is false or the frame is unvoiced, every part's gain is 1.
Otherwise let `nearestOther(k)` be the minimum distance among all other
parts. The scalar branch has this exact two-condition behavior:

```text
isNearest(k) = distance(k) <= nearestOther(k)   // ties are retained
isWithin(k)  = distance(k) <= threshold
gain(k)      = isNearest(k) OR isWithin(k) ? 1 : 0
```

This is **not** an AND gate. Distances inside the threshold keep every
corresponding part active; outside it, only a nearest part stays active.
Ties and threshold equality are retained.

Threshold selection:

- D04 false:
  `threshold = min(D02, max(f0 - 2*step, step))`
- D04 true and `+0x3411` true:
  `threshold = D02 + D03`
- D04 true and `+0x3411` false:
  `threshold = max(f0 - 2*step, D02 + D03)`

## Active feature-plane layout and complex accumulation

The AI Megpoid V7 multi-part branch has D00=4 and D01=true. Its active
post-residual feature width is therefore eight float planes. In
`FUN_1800c7ad0`, the per-part loop advances the first- and second-feature
pointers by `2 * positionCount` values per part. This establishes four
distinct real/imaginary feature pairs:

```text
part 0: [feature row 0 = real0][feature row 1 = imag0]
part 1: [feature row 2 = real1][feature row 3 = imag1]
part 2: [feature row 4 = real2][feature row 5 = imag2]
part 3: [feature row 6 = real3][feature row 7 = imag3]
```

The output feature tensor is feature-major, with positions contiguous inside
each row. The native pointer stride of two rows per part is the evidence for
this mapping. The earlier shared-two-plane interpretation was incomplete and
has been replaced by the four-pair representation in
`S5MegpoidMultipartFeaturePlaneExtractor`.

The coefficient arrays use a separate **part-major** layout:

```text
tableIndex = partIndex * positionCount + position
```

For part k and position p, the corresponding pair is `x[k][p]` and
`y[k][p]`. The native accumulator applies that part's rotation and gain:

```text
scaledReal = x[k][p] * D40[k,p]
scaledImag = y[k][p] * D40[k,p]
out.real[p] += D46[k,p] * scaledReal - D4C[k,p] * scaledImag
out.imag[p] += D4C[k,p] * scaledReal + D46[k,p] * scaledImag
```

The outer loop processes one complete part across positions, then advances
to the next part. Android represents the input as
`S5MegpoidMultipartFeaturePlanes` and accumulates each part's own pair with
`S5MegpoidMultipartOutputModulation.accumulatePartInto()`. The builder
stores every coefficient at `partIndex * positionCount + position`.

The non-multipart fallback and active multipart path use different runtime
descriptors. They share the same four VTB2 source tensors (32-element input
normalization scale/bias, an [8,32] Dense matrix and an eight-element Dense
bias), but the active branch folds them during render-state initialization
into its own matrix and vectors at render-root word indices +0x150, +0x154
and +0x158 (byte offsets +0x540, +0x550 and +0x560). The active fold is:

```text
foldedWeight[o,i] = denseWeight[o,i] * inputScale[i]
foldedBias[o] = denseBias[o] + sum_i(denseWeight[o,i] * inputBias[i])
foldedScale[o] = sum_i(foldedWeight[o,i])
```

At render time, S5API calculates one global mean/inverse-standard-deviation
over the complete input feature/position tensor, projects it with
`foldedWeight`, then applies
`inverseStd * projected + ((-inverseStd * mean) * foldedScale + foldedBias)`.
Android builds this active folded projection separately from the direct
fallback-stage API as `S5MegpoidActiveMultipartProjectionStage`. It accepts
the final 32-channel sequence tensor and returns all eight feature planes
without changing the source position count. The remaining upstream task is
producing the actual frame-aligned 32-channel render-context tensor from
note/phoneme timing and the stateful time/history path.

## Android implementation boundary

The Android port currently implements:

- four-part coordinate, distance and threshold/gain table construction;
- SSE-style truncation, AVX nearest-even and scalar `roundf` comparison paths;
- the native polynomial rotation approximation and part-major coefficient layout;
- the folded model-backed 32-to-8 active projection;
- extraction of four part-specific real/imaginary pairs from the eight output planes;
- prefix consumption of the first 513 spectrum bins while retaining the source
  plane stride (520 for the 513-bin AI Megpoid sequence example);
- each part's own complex accumulation with the native rotation signs and order;
- active carrier GEMM input/output with independent carrier-position and spectrum-bin
  geometry, including a 2x520 D74 result whose first 513 values per row feed fusion.

It does not yet implement:

1. The stateful note/phone-to-frame path that creates the actual 32-channel
   render-context input from event features, relative timing and history state.
2. Automatic per-frame F0, theta, gain, amplitude and carrier controls from
   the native render context.
3. Differential comparison of complex spectra, carrier fusion and PCM against
   authorized native reference frames across voiced/unvoiced transitions,
   startup, history wrap and chunk boundaries.

The rotation helpers `FUN_1800c4080` and `FUN_1800c39f0` are coefficient
generators dispatched by `FUN_1800c3930`; they do not resample 520 sequence
positions into 513 bins. No end-to-end vocal render or verified WAV is
claimed by this operator port.

## Regression coverage

Tests cover:

- four-part locations, distances and gain thresholds;
- SSE truncation, AVX nearest-even and inline scalar `roundf` routes;
- the native SIMD quarter-wave polynomial;
- the nearest/threshold OR rule, ties and inclusive threshold equality;
- unvoiced identity rotation;
- part-major coefficient indexing;
- extraction of four real/imaginary feature pairs from eight feature rows;
- complex accumulation signs and arithmetic order.

## Explicit-phone result to independent frame pitch controls — 2026-12-19

`PreparedMegpoidExplicitPhoneSequenceResult.buildFramePitchInputs()` now
exposes the already-recovered F0, voicing-gate and Gaussian-distribution
builders directly from a note/phone sequence result. It requires the captured
phone descriptor +0x30 frame period and explicit caller values for the
distribution width and the minimum/maximum Gaussian frequency bounds.

The method passes the original `alignment.events` to
`S5ApiFramePitchInputsBuilder`. This is intentional: the pitch controls
consume the 0x58 frame-render event preprocessing path, whereas the
Dense-input phone features are built from their separate 0x38 path. It does
not feed the 0x38 prepared feature-event rows back into the 0x58 preprocessor.

The returned value contains:
- frame-indexed F0 in hertz, expanded piecewise-constantly from each source
  event's +0x10 float value;
- the independently recovered per-event 0/1 gate expanded over the same
  ceil-based frame intervals;
- frame-major Gaussian pitch-distribution rows derived from that F0 track.

The different native frame-count rules remain explicit. Pitch F0/gate expansion
uses `ceil(lastEvent.end / framePeriod)`; timed phone ownership uses a
truncating integer conversion. The new method keeps these counts separate.
The float32 period `0.01f` widens to approximately `0.009999999776`, so a
0.49-second event sequence produces 50 pitch frames versus 49 timed-phone
ownership frames. A second test at `0.009f` confirms the distinct 55/54
frame counts for a non-integral boundary.

This narrows the frame-control input gap, but it does not provide the active
`theta_ctr`, native gain/amplitude controls, or the stateful 32-channel
frame-context tensor. In particular, the F0 track alone is not enough to
construct the multipart output rotation table: `thetaCenterRadians` remains
an independent native render-frame value. No VTMG-to-VTB2 mapping or
end-to-end PCM render is implied.
