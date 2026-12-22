# AI Megpoid V7 post-residual output head and spectrum conversion

Date: 2026-11-25

## Evidence and scope

This note records the trailing section of the statically decompiled
`FUN_1800c7ad0` in the supplied `S5API.dll`. The Windows module was not
executed. Offsets below are relative to that function's render-state root
argument, `param_1`. They are not offsets into the separate VTMG model
object.

The trace begins after the 4x2 residual-block feedback loop and continues
through the call to `FUN_18012c740`. It identifies the terminal feature-pair
conversion and output-transform call. The supplied AI Megpoid option values
also establish that its multi-part output-head condition is enabled. The
remaining unknowns are the detailed per-part interpolation/carrier parameters
and the model tensors feeding the second output head.

### Model tensors for the non-multi-part fallback head

The render-state population path constructs the fallback descriptors
unconditionally, even though the forward dispatcher selects them only when
`D01 == false` or `D00 < 2`. Their four VTB2 getter keys and exact
metadata are now recovered:

| Descriptor role | Getter | Lookup key | Metadata / payload |
|---|---|---|---|
| +0xC4 normalization scale | `FUN_1800e9ac0` | `d55956a69b51b6f6dd43bd0cc2467bcf` | `[32]` / 32 F32 |
| +0xC4 normalization bias | `FUN_1800e9900` | `bf96a6e83ab8bb7d33509f2d3a1a348f` | `[32]` / 32 F32 |
| +0xCE Dense weights | `FUN_1800e9e40` | `051fe4a0e8e7e92c3c8791bd28f24da8` | `[8,32,1,1]` / 256 F32 |
| +0xCE Dense bias | `FUN_1800e9c80` | `3a9561654ca2e128021a59d14813a88f` | `[8]` / 8 F32 |

The setter order at `FUN_1800ced10` confirms scale before bias for
`FUN_1800d4a90`, then Dense matrix before Dense bias for
`FUN_1800d4610`. The Dense constructor is called with 32 input features,
8 output features and bias enabled. The normalizer epsilon comes from
float32 bit pattern `0x358637bd` (1.0e-6), and the forward order is global
normalization followed by Dense projection.

Android now indexes and validates these four nested metadata/payload
objects in `S5MegpoidPostResidualFallbackTensorIndex`, and builds a
32→8 stage in the exact native operator order. This is not the active
AI Megpoid head: its VTB2 options set `D00=4` and `D01=true`, selecting
the four-part/8-feature path. The fallback builder refuses to run when
that multi-part branch is selected.

## 1. Post-residual projection and normalization branches

After the temporal/reverse-residual work, the function selects an output-head
branch using root flag `param_1[0xd01]` (byte position `+0x3404`). The
multi-part branch also reads `param_1[0xd00]` (root `+0x3400`) as a loop
count and only enters its multi-part body when the count is at least two.

The non-multi-part fallback path performs a further global feature
normalization and dense projection through descriptors at root `+0x310`
and `+0x338` (`param_1 + 0xc4` and `param_1 + 0xce`, expressed as
32-bit-word indices):

- `FUN_1800c7920(param_1 + 0xc4, inputFeatureBuffer)`
- `FUN_1800c5260(param_1 + 0xce, normalizedFeatureBuffer, outputFeatureBuffer)`

These are additional operators, distinct from the first pre-residual
Dense/normalization descriptors at root `+0x1F8` and `+0x228`. Their
model-property keys, dimensions, and weight provenance have not yet been
mapped. This fallback branch is not the same as the selected D01 multi-part
branch used by the current AI Megpoid options. The debug-dump branch for
render modes 10 and 11 calls the same operators directly while writing
intermediate buffers to the optional trace file; those debug modes must not
be mistaken for separate model architecture.

### AI Megpoid branch selection from the installed VTB2 options

The native model-population routine `FUN_1800ced10` copies the option
`D00` to render-root word `+0xD00` and option `D01` to byte
`+0xD01`. It derives root word `+0xD07` as:

```text
if (D01 && D00 >= 2):
    root[0xD07] = D00 * 2
else:
    root[0xD07] = 2
```

The supplied AI Megpoid V7 runtime-options object contains `D00 = 4`
and `D01 = true`. Thus its traced render path enters the multi-part
branch and the derived post-residual head feature width at root word
`+0xD07` is 8. This width is distinct from the final two feature planes
converted to 513 complex spectral bins; it describes the preceding
multi-part output-head representation.

Android now exposes `usesMultiPartOutputHead` and
`postResidualHeadFeatureWidth` on `S5MegpoidRuntimeOptionsDescriptor`.
Tests cover the actual 4-part/8-feature case, disabled mode, one-part
fallback and integer overflow rejection. The active 32-to-8 projection,
four-pair extraction, native 513-bin prefix, part rotation/gain, complex
accumulation and terminal spectral/PCM path are now composed by
`S5MegpoidModelOperatorPreparation`. This is connected execution code,
not yet native numerical parity: its frame-local controls and enabled
carrier source still enter as explicit caller-owned inputs.

## 2. Independent carrier-fusion selector

The model loader separately reads another boolean option through
`FUN_1800dfb50()` and stores it at root byte `+0x3559`. The forward
renderer checks this byte independently of the D00/D01 multi-part selector.
When enabled, it prepares an additional carrier-fusion path; this path
allocates per-frame carrier history at root words `+0xD80` and a second
feature buffer at root word `+0xD74`, with auxiliary dimensions/cursors at
`+0xD7C` and `+0xD7E`.

When the carrier-fusion option is present, the configuration loader also
constructs a fallback Dense descriptor at root word `+0xD60` (byte offset
`+0x3580`) using the shared VTB2 matrix descriptor factory. This descriptor
is used by the fallback sub-branch when the runtime `MRW_CARRIER_FUSE`
switch is disabled, root `+0x16C` is false, or the dynamic source matrix at
`+0x15E` is absent. That fallback copies the current feature tensor, applies
the global normalizer at word `+0xC4`, and projects with `+0xD60`.

The active carrier branch does **not** use the VTB2 `+0xD60` weights as its
projection matrix. It uses a runtime-generated `[2][K]` source matrix at
`+0x15E`, multiplies it by the complete current `[K][N]` feature tensor
with `FUN_1800c3740(M=2,N,K)` to create D74, then applies per-row affine
values derived from scalars at `+0x16A/+0x16B` and two-value vectors at
`+0x162/+0x166`. For the selected AI Megpoid render, N is the full
eight-position-aligned carrier sequence length (520), not the 513-bin
spectral size. D74 is stored as two rows with 520-value stride. The delayed
planar carrier-history slot contains two 513-value planes; the final
complex-mix loop reads only the first 513 values from each D74 row, retaining
the 520-value row stride.

The carrier selector is therefore not implied by D00/D01. The getter
`FUN_1800dfb50()` resolves to key
`66bfcc4a31ba796aca88c5eae36870fc`; the selected AI Megpoid runtime-options
object contains this key with boolean value `true`. Therefore the supplied
bank enables the independent carrier-fusion flag at root `+0x3559`, and the
native setup enters the branch that constructs the optional `+0xD60` Dense
descriptor and carrier-history workspaces. Android now loads this flag from
the selected VTB2 options tree.
### Actual AI Megpoid carrier tensors

The two carrier Dense properties use the exact keys returned by
`FUN_1800e9580()` and `FUN_1800e9740()`:

| Role | Lookup key | VTB2 metadata | Payload |
|---|---|---|---:|
| Carrier weights | `61ef9b49f8fe353fe0d586220366ce92` | `[2,32,1,1]` | 64 × F32 |
| Carrier bias | `0128c19d610695f96c546cb8e04839fd` | `[2]` | 2 × F32 |

Both objects are under the selected residual configuration subtree at
`43726e4ce752ea6cc300dc2fca3e8372`. Each property is an object containing
one integer metadata array at `4ba18a32e4fa1a2f3b293713692a3a2e` and one
typed payload at `0ed3f4c15ca6d021d59b2b1038226a7f`. Android's
`S5MegpoidCarrierFusionTensorIndex` validates the metadata product against
the encoded payload length and retains the native dimensions verbatim.

The call sequence resolves the layout: `FUN_1800bbf10` constructs the
optional fallback carrier Dense descriptor with the shared input width and
two output features, then `FUN_1800d4610` receives the 64-element tensor
from `FUN_1800e9740()` as the matrix before the two-element tensor from
`FUN_1800e9580()` as the bias. The metadata `[2,32,1,1]` therefore gives
a row-major `[output=2][input=32]` fallback matrix; `[2]` is its bias.
Android validates these roles and exposes them through
`prepareCarrierFusionFallbackDenseProjection()`. The active branch instead
uses the dynamic source matrix at root `+0x15E` and the generic GEMM path.

## Sequence position geometry before the multi-part head

For the selected AI Megpoid Alternate branch, the current VTB2 topology has
three stride-2 Temporal stages with kernel size 3 followed by three
position-doubling Alternate stages. For an input sequence of N positions,
each Temporal stage computes `floor((N - 1) / 2) + 1 = ceil(N / 2)` and each
Alternate stage doubles that count. The complete sequence path therefore
returns `8 * ceil(N / 8)` positions.

Examples from the recovered operators:

| Input positions | Temporal positions | Alternate positions |
|---:|---:|---:|
| 49 | 25 → 13 → 7 | 14 → 28 → 56 |
| 513 | 257 → 129 → 65 | 130 → 260 → 520 |

The spectral output descriptor separately requires 513 one-sided complex
bins for a 1024-point FFT. The native output path does not resize 520 feature
positions into 513. In `FUN_1800c7ad0`, it first runs the final 32-channel
sequence slot through `FUN_1800c7920` and the active 32-to-8
`FUN_1800c5260` projection. The resulting eight feature planes retain the
520-position plane stride. The active four-part loop then iterates exactly
`param[2] = 513` bins and reads the first 513 values from each real/imaginary
plane; the seven trailing alignment positions are not read.

For part k, the eight-plane source offsets are `2 * k * sourcePositions`
and `(2 * k + 1) * sourcePositions`, where `sourcePositions = 520`. The
spectral-bin loop reads offsets 0 through 512 within each plane and writes
513 interleaved complex values to the terminal output buffer. This is a
native prefix-consumption rule, not linear interpolation or arbitrary
resampling.

The carrier Dense branch has a distinct but related geometry. Its native
callsite at `1800cba6d` invokes `FUN_1800c3740(2, uVar16, iVar15, 1.0f)`,
where `uVar16` is the carrier sequence-position count and `iVar15` is the
32-feature input width. It reads the complete final `[32][520]` sequence
tensor and produces D74 as `[2][520]`. The affine pass also iterates all
520 positions. In the final delayed complex mix, the loop count is instead
the spectral-bin count (513): it reads D74 row 0 at offsets 0..512 and row 1
at offsets `520..1032`, while the two D80/D86 history planes each contain
513 values. Thus D74's row stride is 520; D80/D86's plane length is 513.
Do not compact the carrier Dense input or replace the D74 row stride with
513.

Android now mirrors both layouts independently:
`S5MegpoidMultipartFeaturePlaneExtractor.extractPrefix()` preserves the
520 source stride while extracting the 513 values consumed by the
four-part spectrum accumulator. For carrier fusion,
`S5MegpoidCarrierFusionFrameInput` retains the complete `[32][520]`
sequence tensor; `S5MegpoidCarrierFusionWorkspace` allocates D74 as
`[2][520]` and the carrier history planes as 513 values each. Its final
complex mix reads the second D74 row at the 520-value offset and processes
only 513 bins. The runtime's
`createCarrierFusionWorkspaceForSequenceOutput()` obtains the carrier
stride from the actual sequence output and keeps the model spectral-bin
count separate. The modulation table is built for the spectral-bin count,
not the padded sequence-position count.

The prefix is only the final output-layout bridge. It does not replace the
upstream note/phone alignment, timed feature generation, or model sequence
execution. Those remain separate input-side requirements.

## Alternate transition weight layout and descriptor path

The selected AI Megpoid V7 branch builds its three Alternate operator records
inside `FUN_1800ced10`. For each reverse-transition index, native obtains the
weight key from `FUN_180124740(index)` and the bias key from
`FUN_1801237e0(index)`, then resolves each property through
`FUN_1800d5970`. The property lookup reaches the typed value payload at
`+0x40` through `FUN_1800c0960`.

The Alternate record is assembled as two shared float-vector references:
`FUN_1800b8b20` wraps the retrieved weight and bias vectors, and
`FUN_1800c0320` moves those references into record offsets `+0x08`
(weights) and `+0x18` (bias). The constructor path does not call the
Banked packing helper `FUN_1800d47c0`; that helper belongs to the distinct
Banked-linear branch and performs its own bank-axis rearrangement.

At execution, `FUN_1800c72d0` reads the stored weight-vector pointer
directly and calls `FUN_1800c3740` with:

```text
M   = outputFeatures
N   = 2 * inputPositions
K   = inputFeatures * 3
lda = K
ldb = N
ldc = N
```

Its weight pointer is the GEMM A matrix, with one contiguous row per output
feature and three adjacent kernel taps for each input feature. The operator
first interpolates every input position to two positions (0.75 current plus
0.25 adjacent sample), builds zero-padded left/centre/right windows, performs
the GEMM, and adds one bias value per output feature.

For the installed AI Megpoid V7 tensors, metadata `[32,32,3,1]` gives
3072 values and matches a row-major `[output=32][input=32][tap=3]`
matrix, flattened as `[output][input * 3 + tap]`. Bias metadata is
`[32]`. Android's `S5MegpoidAlternateTemporalProjection` uses that
same layout; `S5MegpoidSequenceOperatorTensorIndex` validates the native
metadata and element count, decodes the three index pairs, and passes the
decoded weight arrays to the projection without Banked packing.
`S5VoicebankModelPackage.createMegpoidV7AlternateSequenceTransitionPipeline()`
builds all three such stages and connects them to the reverse sequence
pipeline.

Regression tests verify the 3072/32 tensor shapes, equality of decoded
weight/bias arrays with the source float vectors, the per-input-channel
tap flattening order, edge interpolation, zero-padded windows, GEMM result,
and bias addition. The native typed-vector helper
`FUN_180010ba0` is included in the current Ghidra follow-up to verify its
copy semantics independently; no extra axis transform is currently
implemented or assumed in the Android load path.

## 3. Multi-part feature/modulation branch

When root `+0x3404` is enabled and the count at root `+0x3400` is at least
two, the function prepares per-part interpolation/control buffers from the
render state, calls `FUN_1800c3930`, and then iterates the configured parts
while accumulating complex-valued output pairs. A second flag at root
`+0x3559` gates an additional carrier-mix path.

The latter reads a retained carrier frame/history window and combines its
real/imaginary values with the per-part output. The function's optional
diagnostic labels include `Xcarrier_real`, `Xcarrier_imag`,
`free_real_modN`, `free_imag_modN`, `mask_g_modN`,
`XmodN_real` and `XmodN_imag`. These names support identifying the
buffer roles as carrier and per-part complex feature streams, but do not
establish the full user-facing meaning of each scalar control.

The complex modulation accumulator has a common scalar equation now ported
as `S5MegpoidOutputHeadKernels.accumulateComplexModulatedOutput`; the
CPU-dispatched native AVX2 and general paths implement the same equation:

```text
x = gain * feature0
y = gain * feature1
out.real += modulationReal * x - modulationImag * y
out.imag += modulationImag * x + modulationReal * y
```

The affine vector operation used by the carrier path is also ported as
`applyAffineInPlace`, matching `value = value * scale + bias` from
`FUN_1800cea30` / `FUN_1800ceba0`. These are portable scalar reference kernels; the ISA-specific
`FUN_1800c4080` and `FUN_1800c39f0` coefficient generators are already
represented by `S5MegpoidMultipartOutputModulationBuilder` through its SSE
truncation and AVX nearest-even modes. They are dispatched by
`FUN_1800c3930`; they generate rotation/gating tables rather than resampling
the sequence positions. The remaining carrier work is runtime population of
the active conditioned input and per-frame source/control scheduling, plus
differential validation of the history/fusion path. The supplied AI Megpoid
model has carrier fusion enabled.

## Carrier workspace and native history mixing layout

The carrier-history buffer is not stored as bin-interleaved `[real,imag]`
pairs. The native capture loop in `FUN_1800c7ad0` copies two source values
per bin into separate halves of `D86`, then copies the entire flat buffer
into `D80`. The confirmed per-slot layout is therefore:

```text
D80 slot = [firstPlane[0..bins), secondPlane[0..bins)]
slotStride = 2 * bins
historySlots = root[0x181] + root[0x182] + 1
```

The write cursor is `root[0xD7E]`; after each frame, native increments it
and wraps at `root[0xD7C]`. When reading the carrier frame for fusion, native
uses:

```text
selectedSlot = (writeCursor - root[0x182] - root[0x181] - 1) mod historySlots
```

Because `historySlots = root[0x181] + root[0x182] + 1`, this selects the
oldest ring slot at the current write cursor. Android's
`S5MegpoidCarrierFusionWorkspace` mirrors the two-plane storage, write
cursor, oldest-slot order and reset behavior.

### Final carrier-history accumulation

For each spectrum bin, native reads carrier history as
`carrierFirst = slot[bin]` and `carrierSecond = slot[bins + bin]`, and the
carrier Dense output as two rows `denseFirst` and `denseSecond`. It
accumulates the complex product into the terminal interleaved output:

```text
out.real += denseSecond * carrierFirst - denseFirst * carrierSecond
out.imag += denseFirst * carrierFirst + denseSecond * carrierSecond
```

Android implements this in
`S5MegpoidCarrierFusionWorkspace.accumulateDelayedCarrierFrameInto()`.
Tests cover the planar ring layout, wraparound, delayed-slot selection,
complex multiplication, zero-initialized slots and reset. This does not yet
create the carrier-conditioned 32-feature Dense input or recover the
normalization vectors feeding the `+0xC4` descriptor.

## 4. Terminal two-plane to complex-spectrum conversion

Immediately before the inverse-FFT/output-transform call, the function reads
two contiguous real feature planes from the output feature buffer. Each
plane has `param_1[2]` float values. It writes `param_1[2]` complex values
to the interleaved output buffer at root `+0x13e * 4` (byte offset
`+0x4F8`).

The representation selector is the byte at root `+0x48`
(`param_1[0x12]`). Both branches are direct observations:

### Selector off: direct complex pair

```text
spectrum[2*i]     = featurePlane0[i]
spectrum[2*i + 1] = featurePlane1[i]
```

### Selector on: log magnitude and phase

```text
magnitude = min(exp(featurePlane0[i]), 100)
real      = magnitude * cos(featurePlane1[i])
imag      = magnitude * sin(featurePlane1[i])
spectrum[2*i]     = real
spectrum[2*i + 1] = imag
```

The native branch uses float32 `expf`, `cosf`, `sinf`, and an upper
magnitude limit of 100. No lower clamp is visible in this terminal loop;
underflow to zero is therefore preserved.

This establishes two possible two-plane representations. Although
`FUN_1800bca40` initializes root byte `+0x48` to zero, the subsequent
`FUN_1800ced10` model-option loader overwrites it using the boolean property
returned by `FUN_1800e6c20()`. That getter resolves to key
`d22b2750ccebc1459f7a9d9ea7186bbf`, which is present with value `true` in
the selected AI Megpoid runtime-options object. The supplied bank therefore
uses log-magnitude/phase encoding. `S5MegpoidRuntimeOptionsDescriptor`
loads this key and `PreparedMegpoidRuntime` passes the selected encoding to
the spectral output session.

## 5. Inverse transform and output block

The resulting interleaved spectrum is passed with the output-transform
descriptor pointer at root `+0x20` to:

`FUN_18012c740(transformDescriptor, interleavedSpectrum, outputBlock)`

The output block contains `param_1[3]` samples. For the supplied AI Megpoid
runtime options, the separately recovered descriptor fields provide
`param[1] = 1024` (FFT size), `param[2] = 513` (one-sided complex bins),
and `param[3] = 320` (output samples per frame). These dimensions agree
with the terminal buffer geometry: 513 complex values, 1026 interleaved
float32 values, then 320 time-domain samples from the inverse/overlap stage.

The existing Android `S5MegpoidSpectralOverlapAdd` ports the latter
inverse-FFT and overlap-add component. The newly added
`S5MegpoidSpectrumFrameEncoder` ports the two terminal feature-pair
representations, and `PreparedMegpoidSpectralOutputSession` can now accept
the two model output planes and pass their encoded complex spectrum into the
existing overlap-add processor.

The active value of root `+0x48` is loaded by `FUN_1800ced10` from the
boolean key returned by `FUN_1800e6c20()`. The installed AI Megpoid VTB2
contains that key with value `true`, so its selected mode is
`LOG_MAGNITUDE_PHASE`. Android reads this setting from the same runtime
options object and passes it to `processModelOutputPlanes()`. The direct
complex mode remains available for other banks/configurations.

## 6. Remaining output-head work

1. Complete the note/phone-to-frame input path. The current timed event map and prepared phone features do not yet reproduce all native frame-history selectors, relative-time inputs and active render-context feature generation.
2. Keep real per-frame F0/theta controls aligned with the prepared sequence/output path. The delayed theta/F0 ring pair now has a typed handoff into multipart modulation, but the native render-frame schedule and amplitude/control-array producers are not yet reproduced.
3. Complete the selected carrier-source dispatch and history scheduling, including the runtime values used by the active conditioned carrier input and the scalar/vectorized generator route.
4. Compare the 32-to-8 projection, 513-bin complex spectrum, carrier fusion and overlap-add output against authorized native reference frames, including voiced/unvoiced transitions, startup, history wrap and chunk boundaries.
5. Only after those differential checks, connect the complete note-to-frame path to `SynthesisEngine.render()` and enable WAV export.

Until these are resolved and tested on Android ARM64, `SynthesisEngine.render()`
must remain unavailable and must not emit placeholder audio.



## 7. Per-part rotation and gain tables — 2026-11-25

The scalar multi-part modulation path has now been recovered and ported.
It computes the four part locations/distances from the output position, the
FFT/output geometry ratio, F0 and `theta_ctr`; creates the cosine/sine
rotation coefficients; and applies the native nearest-part/threshold gain
rule before complex accumulation.

The two option getters are:
- `FUN_1800e3030` -> key
  `7a5a0ba0ba2f00ab8a0a0d538add0e6d` -> root `+0x3405`.
- `FUN_1800e2770` -> key
  `ef12c1f702abd89b2e1f07a126cc5411` -> root `+0x3411`.

Both are present as Boolean `true` in the selected AI Megpoid runtime
options object. When +0x3405 is true, native also requires the string value
at key `184ef4ded83d0b35d809a7f1b09b1066` to equal
`117fd5ea7e76f7852c197a284c4dd3bc`. The Android loader validates this
exact identifier and refuses to prepare the mask mode when it is absent
or differs.

The native threshold for AI Megpoid is D02 + D03 = 133 + 25 = 158
(D02 narrows to an int-backed word before use), because D04 and +0x3411
are both true. For a voiced frame with nearest-part masking enabled,
the native rule is `distance <= threshold OR isNearestPart`, with ties
retained and the threshold comparison inclusive. This corrects the earlier
rough interpretation of the mask as a nearest-part AND threshold rule.

Android now provides:
- `S5MegpoidMultipartOutputModulationBuilder` for part-major
  four-part location, distance, gain and rotation arrays.
- `S5MegpoidMultipartFeaturePlaneExtractor` for the active eight-plane
  tensor layout: four consecutive real/imaginary pairs, one pair per part.
- `S5MegpoidMultipartOutputModulation.accumulatePartInto()` and
  `accumulateAllPartsInto()` for native per-part complex accumulation.
- `S5MegpoidRuntimeOptionsDescriptor.buildMultipartOutputModulation()`
  and `PreparedMegpoidRuntime.prepareMultipartOutputModulation()`, which
  obtain both selectors and D-values from the selected VTB2 options.

See `S5API_MULTIPART_OUTPUT_MODULATION.md` for the recovered formula and
test matrix.

The active eight-plane projection, four-pair extraction, native
513-position prefix consumption, part modulation and complex accumulation
now have Android implementations. The SSE/AVX helper pair
`FUN_1800c4080` / `FUN_1800c39f0` is already represented by the portable
modulation builder; it is not a missing sequence resampler. The remaining
end-to-end dependencies are actual note-to-frame model input, per-frame
render controls, carrier source/history scheduling and differential
comparison against native complex spectra and PCM. This advances the
post-residual output bridge but does not claim a complete vocal renderer.

