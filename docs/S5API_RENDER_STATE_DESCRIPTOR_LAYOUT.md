# S5API render-state root: operator descriptors and vector ownership

Date: 2026-11-21

## Evidence scope

This note records offsets relative to the render-state root passed as
param_1 to FUN_1800c7ad0. It does not treat the same numeric offsets in an
unrelated nested object's this-pointer as the same C++ member.

The primary evidence is the callsite in FUN_1800c7ad0, the field-copy logic
in FUN_1800cdbb0 and FUN_1800c47a0, and the cleanup sequence in
FUN_1800becd0.

## Dense projection descriptor at root +0x1F8

FUN_1800c7ad0 passes root +0x1F8 to FUN_1800c5260.

FUN_1800c5260 reads the descriptor as:

| Root-relative field | Meaning |
|---|---|
| +0x1F8 | input feature count K |
| +0x1FC | output feature count M |
| +0x200 | optional-bias flag (byte) |
| +0x208 | weight matrix descriptor, a pointer-pair object |
| +0x218 | bias vector descriptor, a pointer-pair object |

The input tensor descriptor is passed separately from root +0x3D0 and
the output tensor descriptor from root +0x3B0.

The operator computes the row-major matrix product
[M,K] x [K,N] -> [M,N]. If the byte flag at descriptor +0x08 is nonzero,
it adds the bias vector across every position.

FUN_1800cdbb0 copies the two dimension fields and bias flag, then copies the
weight and bias descriptor objects using FUN_1800c0290 at root-relative
+0x208 and +0x218. FUN_1800becd0 destroys the embedded descriptor subobject
at root +0x1F8 through FUN_1800beaa0.

## Global normalization descriptor at root +0x228

FUN_1800c7ad0 passes root +0x228 to FUN_1800c7920.

FUN_1800c7920 reads:

| Root-relative field | Meaning |
|---|---|
| +0x22C | epsilon |
| +0x230 | per-feature scale vector descriptor |
| +0x240 | per-feature bias vector descriptor |

The feature count is carried by the separately supplied input tensor
descriptor (its +0x18 field); its position count is at +0x1C.

The statistics domain is the entire feature-position input tensor. One
global mean and inverse standard deviation are calculated, then each feature
uses its own scale and bias over all positions.

FUN_1800cdbb0 copies the two scalar words at root +0x228/+0x22C and invokes
FUN_1800c0290 for the two vector descriptor objects at +0x230/+0x240.
FUN_1800becd0 releases this embedded subobject through FUN_1800c0110.

## Sequence operator descriptor and workspace arrays

The render-state root owns the following arrays:

| Root-relative member | Element stride | Role established at FUN_1800c7ad0 |
|---|---:|---|
| +0x250 | 0x30 | per-sequence temporal projection descriptors |
| +0x268 | 0x18 | per-sequence temporal projection workspace descriptors |
| +0x280 | 0x30 | per-sequence banked-linear descriptors |
| +0x298 | 0x18 | per-sequence banked-linear workspace descriptors |
| +0x2B0 | 0x28 | alternate banked/operator descriptors |
| +0x2C8 | 0x18 | alternate operator workspace descriptors |

For each adjacent sequence pair, FUN_1800c7ad0 calls FUN_1800c5440 with:
- descriptor = *(root + 0x250) + sequenceIndex * 0x30;
- current input feature descriptor = sequenceFeatures + sequenceIndex * 0x20;
- next output feature descriptor = sequenceFeatures + (sequenceIndex + 1) * 0x20;
- workspace descriptor = *(root + 0x268) + sequenceIndex * 0x18.

The later banked-linear branch calls FUN_1800c6390 with the descriptor at
*(root + 0x280) + reverseSequenceIndex * 0x30 and workspace at
*(root + 0x298) + reverseSequenceIndex * 0x18. When the dispatch flag
selects the alternate branch, it calls FUN_1800c72d0 with the descriptor
at *(root + 0x2B0) + reverseSequenceIndex * 0x28 and workspace at
*(root + 0x2C8) + reverseSequenceIndex * 0x18.

The copy constructor FUN_1800cdbb0 copies descriptor arrays at +0x250,
+0x280 and +0x2B0 using element strides 0x30, 0x30 and 0x28. The
copy-assignment path FUN_1800c47a0 copies workspace descriptor arrays at
+0x268, +0x298 and +0x2C8 using stride 0x18. The two banked workspace
vectors are selected according to the render-state mode flag.

## Residual block records

The same root object separately owns:

| Root-relative member | Element stride | Role |
|---|---:|---|
| +0x2E0 | 0x100 | residual block-data records |
| +0x2F8 | 0x88 | residual block-state records |

FUN_1800cdbb0 copies the block-data vector using FUN_1800afc30 and the
0x100-byte stride. FUN_1800c47a0 copies the state vector using FUN_1800af720
and the 0x88-byte stride.


## Terminal model-output buffers and representation selector

The trailing section of `FUN_1800c7ad0` establishes the terminal buffer
contract after the output-head and optional modulation/carrier branches:

| Root-relative field | Observed role |
|---|---|
| `+0x48` | Byte selector for the final two-plane representation |
| `+0x4F8` | Pointer to the interleaved complex-spectrum output buffer |
| `+0x13E * 4` | Word-index form of the same output-buffer pointer field used by the decompiler |
| `+0x20` | Output-transform descriptor passed to `FUN_18012c740` |

The output-feature buffer contains two contiguous float32 planes, each with
`param[2]` values. The function converts them to `param[2]` interleaved
complex bins and passes the result to `FUN_18012c740` together with the
descriptor at root `+0x20`. The selector at root `+0x48` chooses between
direct real/imaginary planes and log-magnitude/phase planes. Its key is
`d22b2750ccebc1459f7a9d9ea7186bbf` from `FUN_1800e6c20()`; the supplied
AI Megpoid VTB2 contains boolean `true`, selecting log-magnitude/phase.

For the supplied AI Megpoid runtime options, `param[2] = 513`, so the
terminal output contains 513 complex bins / 1,026 float32 values. The
separate output-transform descriptor consumes this frame and produces
`param[3] = 320` time-domain samples.

The output-head descriptors at root `+0x310` and `+0x338` are additional
Dense/global-normalization objects reached after the sequence/residual
operators in the non-carrier branch. Their model-property provenance is not
the same as the pre-residual descriptors at `+0x1F8` and `+0x228`.
The optional multi-part and carrier-mix paths use further state at offsets
around `+0x3400`, `+0x3559`, `+0xD40`, `+0xD6C`, `+0xD74` and
`+0xD80`; their complete ownership and model-value mapping remain under
investigation.

## Object-relative offset caution

FUN_180015d10 and FUN_180016dc0 are destructors for other nested object
types. For those functions' own this-pointers, numeric offsets +0x1F8,
+0x228 and +0x250 occur as vector end pointers in separate [begin,end,
capacity] triples. This does not contradict their render-state-root roles
above; it demonstrates why a global scan matching a numeric offset alone
cannot identify a field. The object base and the owning constructor/destructor
must be established for each access.

The current map proves the render-state member layout and operator call
contracts. It does not yet prove which precise model-tree property keys
populate the dense and normalization descriptors at +0x1F8/+0x228, or
the temporal/banked operator descriptors in the arrays. Those model-value
provenance paths remain the next mapping task.


## VTB2 property provenance: dense projection and global normalization

The model-population trace in \`FUN_1800ced10\` resolves the three exact
property keys used by the operators at root offsets \`+0x1F8\` and
\`+0x228\`. The key generator \`FUN_18001acc0\` formats four 32-bit words
from the embedded constants as zero-padded lowercase hexadecimal words.

| Descriptor | Lookup key | VTB2 role | Construction evidence |
|---|---|---|---|
| Dense weights | \`dd8f659ac91cbd5ef58ebd6ed786339e\` | \`[outputFeature][inputFeature]\` matrix | \`FUN_1800d5970\` -> \`FUN_1800d4610\` |
| Normalization scale | \`6121c88871cfb21dab889701aef1922a\` | Per-feature multiplier | First vector passed to \`FUN_1800d4a90\`, stored at descriptor \`+0x08\` |
| Normalization bias | \`f860a37573c14d61e3a339d70eadd90f\` | Per-feature offset | Second vector passed to \`FUN_1800d4a90\`, stored at descriptor \`+0x18\` |

The dense descriptor is initialized with its bias-enable flag set to zero by
\`FUN_1800c06c0\`; the subsequent \`FUN_1800d4610\` call attaches the dense
weight vector but does not allocate a bias vector. Therefore this dense
projection has no model bias. Its matrix size is the product of the active
input and output feature dimensions supplied by the render-state descriptor.

The normalizer epsilon comes from the float32 bit pattern \`0x358637bd\`,
which is \`1.0e-6\`. The decompiled \`FUN_1800c7920\` reads the vector at
descriptor \`+0x08\` as the scale and the vector at \`+0x18\` as the bias,
then applies the global mean/inverse-standard-deviation transform across the
complete feature-position tensor. The Android index preserves these exact
roles and constructs the dense/normalization stage from these three VTB2
properties when the caller supplies the active descriptor dimensions.

## Per-sequence Temporal and Banked property provenance

The six key factories each return a 16-entry table indexed by adjacent-sequence
index. All table values have now been extracted from their static initializers
and added to \`S5MegpoidSequenceOperatorTensorIndex\`.

| Native factory | Model property role | Consumer / descriptor path |
|---|---|---|
| \`FUN_1800e8620(i)\` | Temporal projection weights | \`FUN_1800d44b0\` -> descriptor +0x10 -> \`FUN_1800c5440\` |
| \`FUN_1800e76c0(i)\` | Temporal optional bias | \`FUN_1800d44b0\` -> descriptor +0x20 when enabled |
| \`FUN_1801256a0(i)\` | Standard banked-linear weights | \`FUN_1800d47c0\` -> per-bank matrices -> \`FUN_1800c6390\` |
| \`FUN_180122880(i)\` | Standard banked-linear optional bias | \`FUN_1800d47c0\` -> output-feature bias when enabled |
| \`FUN_180124740(i)\` | Alternate transition weights | alternate descriptor +0x08 -> \`FUN_1800c72d0\` |
| \`FUN_1801237e0(i)\` | Alternate transition bias | alternate descriptor +0x18 -> \`FUN_1800c72d0\` |

The temporal constructor call is
\`FUN_1800d44b0(descriptor, temporalWeights, temporalBias)\`. The operator
reads weights from descriptor +0x10 and optional bias from +0x20. The native
initializer uses indices from zero to \`param_1[5] - 2\`; the static factory
table has sixteen entries. Android requires the exact weight key for the
requested index and resolves bias only when the render descriptor's
bias-enable flag is true.

The standard banked-linear constructor call is
\`FUN_1800d47c0(descriptor, bankedWeights, bankedBias)\`. Its source tensor is
\`[inputFeature][outputFeature][bank]\`; the native initializer transposes it
to \`[bank][outputFeature][inputFeature]\`. Android performs the same
permutation before calling the existing native banked-linear operator, which
returns \`[outputFeature][position][bank]\`. Bias has one value per output
feature and is broadcast across positions and banks when enabled.

The alternate branch stores its weight and bias references at different
offsets and uses \`FUN_1800c72d0\`. Android indexes those two tensor families,
but does not conflate their interpolation/operator layout with standard
banked-linear execution.

All key constants are extracted from native factory initializers, not
inferred from tensor sizes. Active sequence count, feature dimensions,
kernel size, bank count and optional-bias flags still come from render
descriptor metadata and are not guessed by this index.


## Native sequence/transition counts and reverse feedback order

The supplied AI Megpoid V7 `VTB2` runtime-options tree yields
`param[5] = 4` sequence-feature slots and `param[6] = 2` residual columns.
The initializer allocates four feature slots and builds three forward
Temporal descriptors plus three reverse-transition descriptors. The
residual factory grid contains `param[5] * param[6]` (4 rows × 2 columns).

The verified call order in `FUN_1800c7ad0` is:

| Order | Operator | Sequence slot / residual row |
|---:|---|---|
| 1 | Temporal[0] | slot 0 → slot 1 |
| 2 | Temporal[1] | slot 1 → slot 2 |
| 3 | Temporal[2] | slot 2 → slot 3 |
| 4 | Residual row 3 | initial highest slot, before the reverse-transition sweep |
| 5 | Reverse transition[0] → Residual row 2 | slot 3 → slot 2 |
| 6 | Reverse transition[1] → Residual row 1 | slot 2 → slot 1 |
| 7 | Reverse transition[2] → Residual row 0 | slot 1 → slot 0 |

There are four feature slots, three Temporal transitions, three
reverse-transition stages and eight residual blocks. The initial Residual
row 3 does not have a preceding reverse-transition operator.

The reverse-transition implementation is selected by render-context byte
`+0x59`. Value zero calls standard Banked `FUN_1800c6390` through the
descriptor/workspace arrays at root `+0xA0/+0xA6`. Nonzero calls Alternate
`FUN_1800c72d0) through the separate descriptor/workspace arrays at root
`+0xAC/+0xB2`. These are distinct operator contracts; Alternate must not
be fed into the standard Banked adapter.

The Android `S5MegpoidSequenceTransitionPipeline` currently mirrors the
standard Banked branch only: Dense + Global Normalization, Temporal[0..2],
Residual row 3, then three Banked/Residual pairs. It is not yet a complete
AI Megpoid forward graph. The actual AI Megpoid V7 selected VTB2 subtree
contains three Alternate weight/bias pairs and no standard Banked pairs;
the active `+0x59` Boolean property is being recovered before choosing
and implementing the corresponding Android route.

The pipeline starts at an already prepared feature tensor. Note/phoneme
feature generation and final post-residual decoding remain outside this code.


## Active carrier source-matrix population

The carrier setup branch in `FUN_1800ced10` is gated by the model-context
flag at `+0x3559`. It prepares both the optional fallback Dense descriptor
at `+0xD60` and the runtime-generated active carrier buffers:

- `+0x15E`: two rows of `K` float values, shape `[2][K]`
- `+0x162`: two affine offsets, shape `[2]`
- `+0x166`: two row-sum controls, shape `[2]`

For AI Megpoid, `K=32`. The matrix and controls are built from the four
selected VTB2 tensor records:

| Property factory | Key | Metadata | Builder role |
|---|---|---|---|
| `FUN_1800e9740` | `61ef9b49f8fe353fe0d586220366ce92` | `[2,32,1,1]` | carrier weights `W[r,k]` |
| `FUN_1800e9580` | `0128c19d610695f96c546cb8e04839fd` | `[2]` | carrier bias `b[r]` |
| `FUN_1800e9ac0` | `d55956a69b51b6f6dd43bd0cc2467bcf` | `[32]` | per-input normalization scale `A[k]` |
| `FUN_1800e9900` | `bf96a6e83ab8bb7d33509f2d3a1a348f` | `[32]` | per-input normalization offset `B[k]` |

The loop in `FUN_1800ced10` folds these tensors into the active buffers:

```text
M[r,k] = W[r,k] * A[k]
control162[r] = b[r] + sum_k(W[r,k] * B[k])
control166[r] = sum_k(M[r,k])
```

The two scale/bias vectors are also indexed as the 32-element
post-residual fallback normalizer. Their use in carrier preparation is
independent of whether the non-multi-part output head is selected: the
carrier setup consumes them while the active main output configuration can
still use the four-part head.

Android now reproduces this parameter-folding step in
`S5MegpoidCarrierFusionActiveParameters`, validating exact tensor lengths,
finite values and [2][K] row order. The workspace consumes that model-backed
object and keeps the separate `+0xD60` fallback Dense projection distinct.
The two live carrier normalization scalars are not fixed voicebank
controls. In `FUN_1800C7AD0`, the current feature matrix behind root
descriptor `+0x380` is scanned across
`count = descriptor(+0x20).count * descriptor(+0x60).count` values:

```text
mean = sum(x) / count
variance = max(sum(x*x) / count - mean*mean, 0)
invStd = 1 / sqrt(variance + root word 0x15C)
root word 0x16A = int32(mean)
root word 0x16B = int32(invStd)
root byte 0x16C = 1
```

The carrier adapter's `scale` input is the integer value in root word
`0x16B` (byte offset `+0x5AC`), and its `amplitude` input is root
word `0x16A` (byte offset `+0x5A8`). The native carrier affine formula
then uses `adjustment[r] = -scale * amplitude * control166[r] + control162[r]`
and `output[r,n] = output[r,n] * scale + adjustment[r]`. These fields
are calculated from the current frame's feature matrix, not loaded directly
from VTB2. The epsilon source is now resolved: `FUN_1800CED10` calls
`FUN_1800D5A00` on this render root, and that initializer writes bit pattern
`0x358637bd` to root word `0x15C` (byte `+0x570`), i.e. float32
`1.0e-6`. The Android carrier statistics builder uses this as its native
default; its epsilon override is retained only for controlled comparison.

The history lag values are also derived in `FUN_1800CED10`, not arbitrary
caller inputs:
- word `0x181` is zero when byte `+0x5B` is true; otherwise it is
  `max(word 0x14 / 2, word 0x15 / 2)` using integer division.
- word `0x182` starts at zero; when byte `+0x5A` is false and word
  `0x05` is positive, it accumulates
  `sum_i((lagVector[i] / 2) * word 0x06)`, where the lag vector is
  referenced through word `0x16E`.

The remaining source options for words `0x14/0x15`, the flags at
`+0x5A/+0x5B`, and the lag vector at word `0x16E` still need their
exact VTB2/constructor mapping.


## AI Megpoid V7 actual reverse-transition tensor inventory — 2026-11-25

A fresh recursive scan of the selected AI Megpoid VTB2 render subtree
(`MODEL_CONTEXT_KEY / RESIDUAL_RUNTIME_CONFIG_KEY`) compared the six
sequence-factory key families against the actual typed tensor objects.
The model contains three Alternate transition pairs (indices 0..2) and no
matching standard Banked-linear weight or bias leaves for those transitions.

| Transition index | Alternate weight metadata | Alternate bias metadata | Payload |
|---:|---|---|---|
| 0 | `[32,32,3,1]` | `[32]` | 3,072 + 32 F32 |
| 1 | `[32,32,3,1]` | `[32]` | 3,072 + 32 F32 |
| 2 | `[32,32,3,1]` | `[32]` | 3,072 + 32 F32 |

The same selected subtree has Temporal weight and bias pairs at indices
0..2, each with metadata `[32,32,3,1]` and `[32]` respectively.
The standard Banked-linear factories `FUN_1801256a0` and
`FUN_180122880` have no matching populated leaves in this model subtree.
This is a model-data observation, not proof by itself that the runtime
selector is set to the alternate branch.

The dispatcher makes the distinction explicitly from the render-context
byte at `+0x59`: zero selects `FUN_1800c6390` with the standard Banked
descriptor/workspace arrays; nonzero selects `FUN_1800c72d0` with the
alternate descriptor/workspace arrays. The active value written to
`+0x59` for AI Megpoid still needs to be traced. Do not route to the
alternate operator solely because its tensors are present.

Android's sequence tensor index now retains the exact four-axis metadata
for every typed sequence tensor, and verifies that the metadata product
equals the decoded payload element count. This makes the three Alternate
`[32,32,3,1]` matrices and `[32]` biases available to a shape-aware
operator adapter without coercing them into the standard banked format.

`FUN_1800c72d0` is now an explicit Ghidra decompilation seed alongside
`FUN_1800c6390`. Its full arithmetic, padding, output orientation and
bias handling must be recovered before implementing an Alternate CPU/JNI
kernel. Until then, the exact metadata is indexed but no unverified
operator calculation is performed.


## Corrected active reverse-transition selector — 2026-11-25

The optional model flag is now resolved. `FUN_1800e6de0` constructs hash
key `119558af50f9c8919539abd8e064b287`; the root-options initializer checks
for it and writes false when absent, otherwise requires a Boolean and copies
it to root `+0x59`.

The offline scan in
[workflow run 45590025813](https://github.com/Kmj130830/VEA/actions/runs/45590025813)
found the key at:

`$.5be3f5d6495f68286523e230e2d0d9a4.154c806ba4d274fad9c7484acdc1779e.a4ba655a061e6151f80574e6088492a0.119558af50f9c8919539abd8e064b287`

with Boolean value `true`. This is the same selected option object as the
terminal-spectrum and carrier-fusion flags. For the supplied AI Megpoid V7
model, the active render-root byte is therefore `+0x59 = 1` and the native
dispatcher selects Alternate `FUN_1800c72d0`.

Android reads this exact option through
`S5MegpoidRuntimeOptionsDescriptor.alternateTransitionEnabled`. The
dedicated Alternate sequence pipeline now mirrors the native order:
Temporal[0..2], Residual row 3, then three Alternate/Residual pairs for
rows 2, 1 and 0. The earlier statements above that the active selector
was unresolved are superseded by this section.

The raw VTB2 tensor-axis mapping to the native row-major `[M][3*C]`
weight pointer remains the outstanding model-weight parity check; a
matching element count alone does not prove that axis mapping.

## FUN_1800c0290 descriptor-copy semantics — 2026-12-08

The helper called by `FUN_1800cdbb0` for pointer-pair descriptors at
render-root offsets `+0x208`, `+0x218`, `+0x230` and `+0x240` is not
a tensor/vector deep-copy routine. Disassembly at
`S5API.dll!0x1800c0290` shows a two-word, reference-counted holder copy
assignment.

The Windows x64 argument roles are `RCX = destination` and
`RDX = source`. The relevant instruction sequence is:

```asm
mov   rax, [rdx+0x08]       ; source control-block pointer
test  rax, rax
je    source_is_empty
lock inc dword ptr [rax+8]  ; retain source strong reference

mov   rbx, [rcx+0x08]       ; old destination control block
mov   r8,  [rdx+0x08]
mov   rax, [rdx]
mov   [rcx], rax            ; copy payload pointer
mov   [rcx+0x08], r8        ; copy control-block pointer

; if old destination was non-null:
lock xadd dword ptr [rbx+8], -1
; when the old strong count reaches zero, call control-block vtable +0
lock xadd dword ptr [rbx+0x0c], -1
; when the old weak count reaches zero, call control-block vtable +8
```

This establishes the following member representation and behavior:

- Descriptor word `+0x00` is the managed data pointer.
- Descriptor word `+0x08` is its control-block pointer.
- The control block's counters at `+0x08` and `+0x0c` are adjusted as
  strong and weak lifetime counters.
- Assignment retains the source control block, replaces the two destination
  words, and releases the destination's previous control block.
- The helper does not allocate a new tensor payload, traverse tensor
  elements, or copy their bytes.

Consequently, the render-state clone has a separate root object and separate
descriptor subobjects, but the backing allocations referenced by these four
Dense/normalization vector descriptors are shared through reference-counted
ownership. This is a shallow descriptor copy with retained lifetime, not an
independent copy of the tensor data.

### Scope boundary

This finding applies only to the four pointer-pair descriptor members for
which `FUN_1800cdbb0` calls `FUN_1800c0290`. It does not establish the
ownership policy for the sequence descriptor arrays at `+0x250`,
`+0x280`, `+0x2b0`, the workspace arrays, or the residual block-data and
state vectors at `+0x2e0` and `+0x2f8`. Those use different helper paths
and require separate inspection before classifying them as deep-copied,
shared, or moved.

## Residual block-data vector copy semantics — 2026-12-08

The render-root block-data vector at `+0x2E0` is copied by
`FUN_1800afc30` with an element stride of `0x100`. The function body at
`S5API.dll!0x1800AFC30` treats the vector as a begin/end/capacity triple:
it derives the current size and capacity by dividing pointer differences by
`0x100`, grows/reuses storage as needed, copy-constructs or copy-assigns
the required records, and destroys surplus/old records with
`FUN_1800beb30`. The growth path routes through `FUN_1800d90b0` before
constructing the new records.

The element copy constructor is `FUN_1800bc340`; the element copy
assignment routine is `FUN_1800c0710`. Both show a mixed ownership policy:

- Scalar and flag fields within the `0x100` record are copied into the
  destination record.
- Eleven two-word managed descriptors are retained/shared rather than
  deep-cloned. Their descriptor starts are
  `+0x20`, `+0x38`, `+0x48`, `+0x68`, `+0x78`, `+0x98`,
  `+0xA8`, `+0xB8`, `+0xC8`, `+0xD8` and `+0xE8`.
- In the copy constructor, each non-null control block has its strong
  counter at `control+0x08` incremented with a locked instruction before
  the two descriptor words are copied.
- In the copy-assignment routine, the same descriptor members are assigned
  through `FUN_1800c0290`, which retains the new control block and releases
  the previous one.

This means the copied render root owns a separate `0x100`-stride block
record buffer and separate record objects, while the model/workspace
allocations referenced by those eleven managed members remain shared under
reference-counted lifetime. The operation is therefore **deep at the
outer record-array level but shallow for the record's managed payloads**.
It does not establish that the payload bytes behind those managed pointers
are immutable; it establishes only that these copy helpers do not duplicate
them.

### Evidence boundary

The disassembly was checked from the `S5API.dll` carried in the
[renderer-core analysis artifact, workflow run 48001830996](https://github.com/Kmj130830/VEA/actions/runs/48001830996).
This is static binary evidence; the DLL was not executed. The classification
applies to the `+0x2E0` block-data vector and its `0x100`-byte record
type only. It must not be extrapolated to the `+0x2F8` residual block-state
vector, whose `0x88`-byte elements use the separate
`FUN_1800af720` path.

## Residual block-state vector copy semantics — 2026-12-08

The render-root state vector at `+0x2F8` is copied through
`FUN_1800af720` with an element stride of `0x88`. This helper manages
the outer begin/end/capacity vector and chooses element copy construction
or copy assignment depending on whether destination slots already exist:

- New record slots call the element copy constructor
  `FUN_1800bbcc0`.
- Existing record slots call the element copy-assignment routine
  `FUN_1800c05e0`.
- Surplus destination records are destroyed through
  `FUN_1800be930`.

The `0x88`-byte state record contains four separate 24-byte dynamic-array
descriptors at record-relative offsets:

| Record offset | Copy helper used by constructor | Copy helper used by assignment |
|---|---|---|
| `+0x00` | `FUN_180010ba0` | `FUN_18001a840` |
| `+0x20` | `FUN_180010ba0` | `FUN_18001a840` |
| `+0x50` | `FUN_180010ba0` | `FUN_18001a840` |
| `+0x70` | `FUN_180010ba0` | `FUN_18001a840` |

The two copy paths establish independent backing storage rather than
reference sharing:

- `FUN_180010ba0` initializes a fresh three-pointer array descriptor,
  obtains a new allocation sized from the source begin/end distance
  (divided by four), and copies the source bytes into that allocation.
- `FUN_18001a840` is the corresponding copy-assignment path. It compares
  source element count with destination capacity, allocates or reuses
  destination storage, then copies `count * 4` bytes from the source.
- The record copy constructor and assignment copy the remaining scalar
  fields directly: `+0x18`, `+0x1C`, `+0x38`, `+0x3C`,
  `+0x40`, `+0x44`, `+0x48` and `+0x68`.
- `FUN_1800be930` destroys the state record and releases all four
  dynamically allocated arrays, confirming that the record owns those
  buffers independently.

Therefore the `+0x2F8` vector is a **deep copy at both levels**: it has
a separately managed `0x88`-stride record array, and every record's four
inner 4-byte-element buffers are separately allocated/copied. This differs
from the `+0x2E0` residual block-data records, whose eleven managed
pointer-pair members retain/share their referenced allocations.

The machine code confirms copying in four-byte units; this note deliberately
does not assign a higher-level semantic type (such as float versus integer)
to each inner buffer until its consumers are mapped.

### Evidence boundary

The static disassembly evidence is from the `S5API.dll` in
[renderer-core analysis workflow run 48001830996](https://github.com/Kmj130830/VEA/actions/runs/48001830996):
`FUN_1800af720` at `0x1800AF720`, element constructor at
`0x1800BBCC0`, element assignment at `0x1800C05E0`, array-copy
constructor at `0x180010BA0`, array-copy assignment at
`0x18001A840`, and element destructor at `0x1800BE930`.
The DLL was not executed; this is static code-path evidence, not a
runtime mutation or aliasing test.

### Forward-path consumer of the +0x2F8 state records

The state records are consumed as mutable per-block working state, not
merely retained as copied model descriptors. In `FUN_1800c7ad0`, the
residual-stage loop computes one block index and uses it to select matching
records from both vectors:

- Block-data record:
  `root +0x2E0 + blockIndex * 0x100`
- Block-state record:
  `root +0x2F8 + blockIndex * 0x88`

At callsite `0x1800CAE94`, the forward routine passes those records,
along with the two position/lane workspace slices, to
`FUN_1800c5d50(blockData, workspaceA, workspaceB, stateRecord)`.

Inside `FUN_1800c5d50`, the state record is actively updated:

- It compares cached dimension words at state-relative `+0x18` and
  `+0x1C` with dimensions from the block-data and workspace inputs.
- When the dimensions differ, it writes the new dimension values back to
  the state record.
- It ensures the dynamic array at state-relative `+0x00` has room for
  `blockData[0] * workspaceA[0x1C]` 4-byte elements.
- It ensures the dynamic array at state-relative `+0x20` has room for
  `blockData[0] * blockData[1] * workspaceA[0x1C]` 4-byte elements.
- It then calls `FUN_1800c67e0` with the block-data subobject,
  workspace input, the state record, and the state subobject at
  `stateRecord +0x40`.

This gives the first two internal arrays a confirmed role as shape-sized
working storage owned by each residual state record. Their precise tensor
layout and the roles of the remaining two arrays at `+0x50` and `+0x70`
are still unresolved; the current evidence does not justify naming them
as activations, gradients, or caches more specifically.

The distinction matters for the Android port: the state records must be
mutable and independently owned per block. Sharing their inner buffers
between render-state clones would contradict the native copy path and could
cause one render request to overwrite another request's intermediate state.

## FUN_1800c67e0 history-ring use of the +0x50 state array — 2026-12-08

The focused decompilation of `FUN_1800c67e0` confirms that the dynamic
array at residual state-record offset `+0x50` is the depthwise input-history
ring. The function receives:

- `param_1`: the matching `0x100`-byte residual block-data record;
- `param_2`: the current input workspace descriptor; its position count is
  read at workspace-relative `+0x1C`, and its data pointer is the first
  word of the descriptor;
- `param_3`: the residual state record, whose first dynamic-array buffer is
  used as the convolution result workspace;
- `param_4`: `param_3 + 0x40`, the history-ring control subobject.

Within the control subobject, the helper uses these fields:

| State-record offset | Observed use |
|---:|---|
| `+0x40` | Number of history rows, copied from block-data word `[2]` |
| `+0x44` | Number of float elements in one stored chunk: channels × positions |
| `+0x48` | Next history slot to write |
| `+0x50` | Three-pointer dynamic-array descriptor for the history storage |
| `+0x68` | Cached input position count used to detect shape changes |

When the current position count differs from the cached value at `+0x68`,
the routine updates the row count and chunk stride, resets the write index,
and resizes the `+0x50` storage to
`channels × positions × historyRows` float32 elements. It then copies the
current `channels × positions` input chunk into the active ring slot,
advances the cursor modulo `historyRows`, and constructs the history-row
pointers starting at the oldest retained slot.

The selected history rows and the per-block depthwise filter are then used
by the convolution path. When both filter width and history-row count are
seven, the helper dispatches its specialized 7×7 implementation through
`FUN_18012e0d0`; otherwise it executes its general scalar path. This confirms
why the Android `S5MegpoidDepthwiseHistoryState` stores one chunk per ring
slot and returns the slots in oldest-to-newest order.

### Evidence boundary

This is a static decompilation of `S5API.dll!0x1800C67E0` from
[renderer-core analysis workflow run 48008282355](https://github.com/Kmj130830/VEA/actions/runs/48008282355).
The DLL was not executed. The function directly establishes the behavior of
the `+0x50` history array and its control fields. It does not reference the
separate state-record array descriptor at `+0x70`; that descriptor's
consumer and semantics remain unresolved.

## FUN_1800c5d50 consumer boundary for the +0x70 state array — 2026-12-08

The focused decompilation of `FUN_1800c5d50` was added to the renderer-core
Ghidra export. It confirms that the residual-state record's active working
members used by this function are:

- `+0x00`: first dynamically sized float workspace, sized as
  `blockData[0] * positions`;
- `+0x20`: second dynamically sized float workspace, sized as
  `blockData[0] * blockData[1] * positions`;
- `+0x40` onward: history control subobject, including the history storage
  descriptor at `+0x50`.

`FUN_1800c5d50` calls `FUN_1800c67e0` with the control subobject at
`stateRecord + 0x40`, then consumes the generated history ring and the two
workspace arrays during its statistics, projection and residual-update path.
There is no access to the state-record descriptor at `+0x70` in the
decompiled body.

The recovered forward orchestrator `FUN_1800c7ad0` has one callsite for
`FUN_1800c5d50` in its residual-block loop. It passes the base address of
the matching `0x88`-byte state record, not an adjusted pointer to `+0x70`.
The corresponding callsite is at `0x1800CAE94`. The report's recovered
direct-call references show no other caller of `FUN_1800c5d50`.

### Exact state-record argument mapping in FUN_1800c5d50

The direct decompilation of `FUN_1800c5d50` makes the distinction between
the adjacent arrays explicit. Its fourth argument, `param_4`, is the base
of the `0x88)-byte state record. Pointer arithmetic in the decompiler is
scaled by eight bytes because `param_4` is typed as `undefined8 *`:

| Expression in FUN_1800c5d50 | Record-relative address | Use |
|---|---:|---|
| `param_4` | `+0x00` | First mutable workspace descriptor |
| `param_4 + 4` | `+0x20` | Second mutable workspace descriptor |
| `param_4 + 8` | `+0x40` | Passed to `FUN_1800c67e0` as history-control subobject |
| `param_4[9]` | `+0x48` | History ring write cursor |
| `param_4[10]` | `+0x50` | History-ring begin pointer |
| `param_4 + 14` | `+0x70` | Not read or passed by this function |

The function uses the history stride at record `+0x44` and cached history
position count at `+0x68), then calculates a row address from the
`+0x50` begin pointer. Its convolution and residual-update calculations
use the two workspace descriptors at `+0x00` and `+0x20`. A complete
scan of this function's decompiled body contains no access to
`param_4 + 14`, no read of the three pointer words at `+0x70/+0x78/+0x80`,
and no argument derived from that descriptor.

This confirms that the new `+0x70` allocation in `FUN_1800d5a00` is not
the same buffer as the rolling input-history array consumed by
`FUN_1800c5d50` and `FUN_1800c67e0`.

### Current conclusion

The `+0x70` descriptor is initialized/copied with the rest of each
`0x88`-byte state record and released by its destructor, but it is not
consumed by the presently recovered `FUN_1800c7ad0 -> FUN_1800c5d50 ->
FUN_1800c67e0` residual forward path. Its purpose may belong to a different
path or to a dormant/optional part of the state record; neither is established
by the current evidence. Do not map it to an activation, gradient, or
history buffer, and do not add a speculative Android buffer for it.

### Evidence boundary

Static decompilation of `FUN_1800c5d50` and its caller
`FUN_1800c7ad0` is from
[renderer-core analysis workflow run 48011496735](https://github.com/Kmj130830/VEA/actions/runs/48011496735).
The DLL was not executed. This conclusion is limited to the recovered
residual forward call path and does not rule out a separate consumer outside
that path.

## Initial population of the residual-state +0x70 array — 2026-12-08

The root initializer `FUN_1800d5a00` creates the `+0x2F8` state-record
vector with stride `0x88`. Before constructing new records, it initializes
a stack template for one complete state record. In that template, the
three words of the fourth dynamic-array descriptor at record-relative
`+0x70` are all set to zero:

- begin pointer = null;
- end pointer = null;
- capacity pointer = null.

The initializer then copy-constructs each new `0x88`-byte record from that
template through `FUN_1800bbcc0`. The corresponding constructor uses
`FUN_180010ba0` for each of the four 24-byte array descriptors, so an
empty source descriptor remains empty; no backing allocation is created
for `+0x70` during this initial record construction.

The subsequent recovered residual forward consumer
`FUN_1800c5d50` resizes the arrays at `+0x00` and `+0x20`, and its
history worker `FUN_1800c67e0` uses the separate history descriptor at
`+0x50`. Neither function reads or populates the descriptor at `+0x70`.

### Correction to the initial-empty conclusion

The statement above that `+0x70` remains empty is superseded by the
subsequent population loop later in the same `FUN_1800d5a00` function.
The template is empty only at record construction time. After the
`0x88)-stride records have been created, the function revisits each record
and may allocate and zero-fill its `+0x70` array. The exact later
population path is recorded in the following section.

### Evidence boundary

The initialization sequence is from the static decompilation of
`FUN_1800d5a00` in
[renderer-core analysis workflow run 48011496735](https://github.com/Kmj130830/VEA/actions/runs/48011496735).
The `+0x70` deep-copy and destruction behavior for non-empty descriptors
is established separately by the copy helpers and destructor in the
[renderer-core analysis workflow run 48001830996](https://github.com/Kmj130830/VEA/actions/runs/48001830996).
The DLL was not executed. This conclusion is restricted to the recovered
initialization and residual forward path.
## Direct render-root reference audit for the +0x2F8 state vector — 2026-12-08

In the recovered render hot-path disassembly, the only direct read of the
render-root vector pointer at `+0x2F8` is at instruction
`0x1800CAE7B` inside `FUN_1800c7ad0`. The surrounding instructions show
the state-record address calculation:

```asm
IMUL R9,RDX,0x88
MOV  RCX,RDX
MOV  RDX,[RSI+0x380]
ADD  R9,[RSI+0x2F8]  ; base of the 0x88-byte state-record vector
ADD  RDX,-0x20
SHL  RCX,0x8
ADD  RDX,RDI
ADD  RCX,[RSI+0x2E0] ; matching 0x100-byte block-data record vector
CALL 0x1800C5D50
```

The hot-path report prints this same instruction sequence in two report
sections, but both entries have the identical instruction address
`0x1800CAE7B`; they are not two independent access sites. The state-record
base plus `blockIndex * 0x88` is passed as the fourth argument to the
residual-state consumer.

No other direct `+0x2F8` reference appears in the currently recovered
bounded render hot-path disassembly. This is not a whole-module proof that
no other code accesses the vector: the report is a selected call-path
decompilation, not a complete instruction scan of every S5API function.
The separate lifecycle-function decompilations added to the next analysis
run will help validate construction, copying and destruction, but will not
by themselves prove global absence of another consumer.

### Evidence boundary

Instruction bytes and callsite are from the static render hot-path export
for [renderer-core analysis workflow run 48008282355](https://github.com/Kmj130830/VEA/actions/runs/48008282355),
at instruction address `0x1800CAE7B`. The DLL was not executed.
## Lifecycle detail for the residual-state +0x70 descriptor — 2026-12-08

A direct instruction-level check of the packaged `S5API.dll` refines the
`+0x70` ownership behavior:

1. **Copy construction — `FUN_1800bbcc0` at `0x1800BBCC0`.**
   The record constructor calls `FUN_180010ba0` with destination
   `record + 0x70` and source `record + 0x70`. The helper first initializes
   the destination begin/end/capacity words to null, computes the source
   element count as `(end - begin) / 4`, and returns immediately when that
   count is zero. A non-empty source receives a separate allocation and
   copied four-byte elements.

2. **Copy assignment — `FUN_1800c05e0` at `0x1800C05E0`.**
   The record assignment calls `FUN_18001a840` for the `+0x70` descriptor.
   The helper reuses destination capacity when it is sufficient, and grows
   storage only when the source element count exceeds that capacity.
   It then copies the source element count and sets the destination end
   pointer to `begin + sourceCount * 4`. Thus assigning an empty source
   makes the destination logically empty, but does not itself release an
   existing destination allocation; its capacity may remain available for
   later reuse. If source and destination descriptors are identical, the
   helper returns without changing them.

3. **Destruction — `FUN_1800be930` at `0x1800BE930`.**
   The record destructor calls `FUN_1800be9f0` for the subobject at
   `record + 0x40`. That helper checks the descriptor at subobject `+0x30`
   (record `+0x70`), releases its backing allocation when non-null, and
   zeros its begin/end/capacity words. It then performs the corresponding
   cleanup for the `record + 0x50` history descriptor.

This distinguishes three states that should not be conflated:

- Fresh construction from the native zero template: `+0x70` is null/empty.
- Copy assignment from an empty source into a previously used record:
  `+0x70` becomes size-zero, but may retain its old allocation/capacity.
- Final destruction: any retained non-null allocation is released.

No semantic role for the elements is established. The operations treat
them as four-byte elements and manage their storage; they do not identify
them as activations, gradients, or audio samples.

### Binary provenance

Instruction-level inspection used the `S5API.dll` contained in the
[renderer-core analysis artifact, workflow run 48008282355](https://github.com/Kmj130830/VEA/actions/runs/48008282355).
The extracted module SHA-256 is
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
The relevant function addresses are `0x1800BBCC0`, `0x180010BA0`,
`0x1800C05E0`, `0x18001A840`, `0x1800BE930` and `0x1800BE9F0`.
The DLL was disassembled, not executed.
## Whole-module direct CALL sweep for residual-state lifecycle helpers — 2026-12-08

A separate byte-level sweep of the entire `.text` section of the exact S5API
module used in renderer-core workflow run 48029180816 was performed with
LLVM's x86-64 disassembler. This is a direct `CALL rel32` scan, not a
claim that every indirect reference or all possible data accesses have
been enumerated.

The recovered direct callsites are:

| Target helper | Direct callsite(s) | Containing function(s) |
|---|---|---|
| `FUN_1800bbcc0` (copy constructor) | `0x1800AF796`, `0x1800AF836` | `FUN_1800af720` |
| `FUN_1800bbcc0` (copy constructor) | `0x1800B44C6` | function entry `0x1800B4490` |
| `FUN_1800bbcc0` (copy constructor) | `0x1800D60AB` | `FUN_1800d5a00` |
| `FUN_1800c05e0` (copy assignment) | `0x1800AF7F6` | `FUN_1800af720` |
| `FUN_1800be930` (record destructor) | `0x1800AF90B` | `FUN_1800af720` |
| `FUN_1800be930` (record destructor) | `0x1800B0B48` | function entry `0x1800B0B30` |
| `FUN_1800be930` (record destructor) | `0x1800B3933` | function entry `0x1800B36D0` |
| `FUN_1800be930` (record destructor) | `0x1800BDF29` | function entry `0x1800BDF10` |
| `FUN_1800be930` (record destructor) | `0x1800D978B` | function entry `0x1800D977A` |
| `FUN_1800be930` (record destructor) | `0x1800DAA4A` | function entry `0x1800DAA39` |
| `FUN_1800be9f0` (nested-array cleanup) | `0x1800BE941` | `FUN_1800be930` |

The record-vector copy helper `FUN_1800af720` has one direct `CALL rel32`
caller in this module: `FUN_1800c47a0`, at callsite `0x1800C49C2`.
That caller passes the source and destination vector triples at
object-relative offset `+0x2F8` to `FUN_1800af720`. The offsets establish
the field location within this caller's object, but the numeric offset alone
does not prove that the caller's object base is identical to the primary
render-state root discussed elsewhere in this document. The
`FUN_1800c47a0` function itself is called directly from function entry
`0x1800AEE20` at `0x1800AEE49`.

The root initializer `FUN_1800d5a00` is called directly from
`FUN_1800ced10` at `0x1800D3F6D`. Its `+0x2F8` state-vector growth path
constructs records from the zero-initialized local template described
above.

### What this narrows down

The direct-call graph is consistent with two explicit sources of state-record
contents in the recovered path: fresh records copied from the empty template
during `FUN_1800d5a00`, and existing records copied when the `+0x2F8` vector
is cloned through `FUN_1800c47a0 -> FUN_1800af720`. The copy constructor
and assignment helpers preserve a non-empty `+0x70` allocation if their
source record contains one, but this sweep did not reveal a separate direct
producer that populates `+0x70` before those copies.

This is not proof that no producer exists: a producer may write the descriptor
fields directly, use an indirect call, or reside outside the recovered code
range. The next useful check is the new Ghidra-generated whole-program
call-reference table together with a focused search for writes to the
record-relative descriptor triple at offsets `+0x70`, `+0x78` and `+0x80`.

### Binary provenance

The scanned module is `modules/S5API.dll` from
[renderer-core analysis workflow run 48029180816](https://github.com/Kmj130830/VEA/actions/runs/48029180816),
SHA-256 `9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
The scan covers the executable `.text` section (`VA 0x180001000`,
size `0x19999B`). Function entry ranges were mapped from the PE `.pdata`
runtime-function table. The DLL was disassembled, not executed.
## Offset-collision example: root +0x70 is not state-record +0x70 — 2026-12-08

The raw `.text` scan produces false positives when it searches only for
stores at displacements `+0x70`, `+0x78` and `+0x80`. One confirmed example
is the blank render-root initializer `FUN_1800bca40`:

```asm
1800BCA40: ; RCX = render-root object being initialized
mov qword ptr [rcx + 0x70], rsi
mov qword ptr [rcx + 0x78], rsi
mov qword ptr [rcx + 0x80], rsi
```

These three writes initialize fields of the render-root object itself.
They are not writes to a residual state record selected from the separate
root-relative vector at `+0x2F8`. The fact that the displacement values
match the record-relative descriptor offsets does not establish object
identity or field identity.

A second nearby pattern occurs in code around `0x1800BC165` and
`0x1800BC3F7`: those routines copy multiple pointer/control-block pairs
and increment strong reference counters. That is a different object layout
from the `0x88`-byte residual state record's four dynamic-array descriptors;
it is not evidence that the residual record's `+0x70` array is populated.

Therefore the whole-module candidate-store table is a triage aid only.
Every candidate must be tied back to the `0x88`-byte record base before
being called a producer for the residual-state `+0x70` descriptor.
The corrected Ghidra candidate scan now requires the exact positive
displacement (`+0x70`, `+0x78` or `+0x80`), rejects larger displacements
such as `+0x700`, and excludes RSP/RBP stack-local stores. It still reports
candidates rather than claiming that each match belongs to the target type.

### Evidence boundary

The root-field writes are visible in the disassembly of
`S5API.dll!FUN_1800bca40` at `0x1800BCA40`. The DLL was not executed.

## Confirmed +0x70 producer in FUN_1800d5a00 — 2026-12-08

The later configuration loop in `FUN_1800d5a00` is a direct producer for
the residual-state record's fourth dynamic-array descriptor. This is not
an offset collision: the function first derives the record address from the
root's actual `+0x2F8` vector and the record's `0x88)-byte stride, then
takes `record + 0x70`.

At the inner loop, the index and record base are computed as:

```asm
; recordIndex = outerIndex * root[+0x18] + innerIndex
imul eax, dword ptr [rbx + 0x18]
add  eax, edx
imul rsi, rax, 0x88
add  rsi, qword ptr [rbx + 0x2f8] ; selected 0x88-byte state record
...
lea  r14, [rsi + 0x70]            ; fourth dynamic-array descriptor
```

The function refreshes the record's cached dimensions at `+0x18` and
`+0x1C` from the current model/workspace dimensions. Let:

- `C = record[+0x18]` (the first cached dimension, loaded from `r13d`);
- `N = record[+0x1C]` (the second cached dimension, loaded from `r12d`);
- `P` = the local padding term computed at `rbp - 0x48`. It is zero
  when the two root boundary pointers at `+0x5D0` and `+0x5D8` compare
  equal; otherwise it is the signed boundary difference divided by two.

When the matching block-data value at its third word is positive, the
function ensures that the `+0x70` descriptor can hold:

```text
elementCount = C * (N + 2 * P)
byteCount    = elementCount * 4
```

The implementation is a dynamic `float32)-sized vector operation:

- `FUN_18007a800(record + 0x70, elementCount)` grows the vector capacity
  when required.
- The fill scalar is explicitly zeroed by `xorps xmm8, xmm8` at
  `0x1800D5BB1`.
- The reserve/resize branches clear the active range using zero-fill
  operations (including the zero-valued fill path through
  `FUN_18000fa00` / `FUN_180185196`).
- The vector's end pointer at descriptor-relative `+0x08` is updated to
  the new logical end.

Thus, for the positive block-data gate, `+0x70` is not left empty: it is
materialized as an independently owned, zero-initialized four-byte-element
buffer with the count above. The code establishes its element width and
allocation shape, but not the semantic name of the stored values.

When that block-data gate is non-positive, control branches to the empty
temporary-descriptor path. `FUN_18001a940` is called with destination
`record + 0x70` and the empty temporary descriptor as source. The helper
releases the destination's old allocation, transfers the three descriptor
words, and clears the source descriptor. In that branch the logical array
is empty.

### What remains unresolved

`FUN_1800c5d50` and `FUN_1800c67e0` still do not directly read the
`+0x70` descriptor in the recovered residual forward path. The producer
is now confirmed, but the downstream consumer and the semantic meaning of
the zero-filled channel/padded-position buffer are not yet identified.
Do not label it an activation, gradient, or audio buffer until its reader
is traced. The Android layout must, however, preserve its conditional
allocation, four-byte element width, independent ownership, and exact
shape rule rather than always leaving it empty.

### Instruction-level evidence

The key instructions in `S5API.dll!FUN_1800d5a00` are:

| Address | Observed operation |
|---:|---|
| `0x1800D739B`–`0x1800D73A2` | Derive `root[+0x2F8] + recordIndex * 0x88` |
| `0x1800D7485` | Form `record + 0x70` |
| `0x1800D74AD` | Call vector-capacity growth helper |
| `0x1800D74DE` | Zero-fill allocated storage |
| `0x1800D7509` / `0x1800D7564` | Zero-fill/reinitialize existing storage |
| `0x1800D75C5`–`0x1800D75CD` | Move an empty temporary descriptor into `record + 0x70` in the non-positive branch |

The exact module was taken from
[renderer-core analysis workflow run 48029180816](https://github.com/Kmj130830/VEA/actions/runs/48029180816).
Its SHA-256 is
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
The DLL was disassembled, not executed.


### Whole-module reader scan (2026-12-08)

The corrected Ghidra report from workflow run
[48034553337](https://github.com/Kmj130830/VEA/actions/runs/48034553337)
completed successfully. Its whole-program operand scan found the following
state-record-adjacent references that merit distinction:

- `FUN_1800c05e0` forms `record + 0x70` and passes it to the dynamic-array
  assignment helper. This is copy/assignment lifecycle handling, not a
  numerical consumer.
- `FUN_1800becd0` reads the descriptor words at `+0x70/+0x78/+0x80`,
  obtains the allocation pointer, and clears the `+0x70` pointer field.
  This is consistent with release/cleanup handling; it is not evidence that
  the float elements are consumed by the model.
- The render-state forward worker `FUN_1800c7ad0` has nearby reads of
  `+0x78` and `+0x80`, but no direct `+0x70` data read in the reported
  instruction scan. Those reads must not be misattributed to the residual
  record's fourth array without proving their base object.
- `FUN_1800d5a00` remains the confirmed producer: it computes the record
  address from the `+0x2F8` vector with stride `0x88`, then conditionally
  allocates and zero-fills the `+0x70` float32 vector.

The scan is displacement-based and deliberately reports candidates, not
semantic field identifications. In particular, `+0x70` references in
unrelated root, phone-context, FFT, and DSP objects were excluded from the
state-record conclusion. The consumer of the vector's float payload remains
unresolved. Do not implement a speculative reader or assign an activation /
gradient / audio meaning yet.

Artifact: `VEA-renderer-core-analysis`, artifact ID `16155972909`,
from the successful workflow above. The analysis artifact includes the exact
S5API/VSM modules and Ghidra reports; it does not execute the Windows DLL.

## Result of the whole-module +0x70 access scan — 2026-12-08

The successful Ghidra run 48034553337 produced a whole-program scan of
non-stack memory operands with exact positive displacements +0x70, +0x78
and +0x80. The scan is a candidate generator: a matching displacement is
not enough to identify a residual-state member.

After correlating candidates with the established 0x88-byte record base,
the scan adds no confirmed numerical reader of the +0x70 float payload:

- In FUN_1800d5a00, the record address is derived from
  root[+0x2F8] + recordIndex * 0x88. The function then forms
  record + 0x70 and resizes/zero-fills the float32 vector. This is
  initialization, not a read of existing payload values.
- FUN_1800bbcc0 and FUN_1800c05e0 pass the descriptor to copy helpers.
  These are ownership/copy operations.
- FUN_1800becd0 and FUN_1800be9f0 release the descriptor storage. These
  are destruction operations.
- FUN_1800c5d50 / FUN_1800c67e0 remain the recovered residual forward
  workers, and neither consumes the +0x70 payload.

The scan also reports many unrelated +0x70 reads in phone-context,
FFT/DSP, and other objects. They are not attributed to the residual
record because their base-register provenance does not resolve to a
0x88-byte record selected from root +0x2F8.

Current conclusion: allocation, zero-initialization, copying and cleanup
of the residual-state +0x70 vector are established. Its numerical
consumer is still not found in the analyzed S5API module path. The next
investigation should follow the other state-record lifecycle callers and
their owning object/context, rather than treating every +0x70 operand
as a payload access.

### Evidence

The scan is in the Ghidra report from
[renderer-core workflow run 48034553337](https://github.com/Kmj130830/VEA/actions/runs/48034553337),
artifact ID 16155972909. The workflow completed successfully. The
artifact contains the exact S5API.dll used for analysis. The DLL was
statically analyzed, not executed.

## State-vector growth and destruction helpers — 2026-12-08

The two additional lifecycle callsites in the model-context builder are now tied to the same residual-state vector, rather than treated as unrelated objects.

FUN_1800ced10 and its final call FUN_1800d5a00(param_1) share the same param_1. In both functions, the state-record vector triple begins at param_1 + 0xBE in 32-bit-word indexing, i.e. byte offset +0x2F8. The vector element stride is 0x88.

The relevant helper contracts are:

- FUN_1800b4490(destination, count, template, vector) constructs count records by repeatedly calling FUN_1800bbcc0, advancing the destination by 0x88 each time. The call in FUN_1800d5a00 grows this exact +0x2F8 vector from the initialized record template.
- FUN_1800b36d0(vector, newCapacityOrCount, temporary) reallocates the same 0x88-stride vector. Its move loop transfers the record pointer/descriptor fields into the new allocation, advances source and destination by 0x88, and clears the moved-from pointer fields. The three words at record-relative +0x70/+0x78/+0x80 are among the transferred descriptor fields. This is a move/reallocation path, not a numerical read of the float payload.
- FUN_1800b0b30(first, last, vector) iterates records in the range, calls FUN_1800be930 on each, and advances by 0x88. It is the range-destruction helper used when the state vector shrinks.

This establishes the vector lifecycle more completely: construction from a template, conditional +0x70 population, deep copy, move during capacity growth, and per-record destruction when shrinking. None of these helper paths interprets the float elements stored behind the +0x70 descriptor.

The consumer question therefore remains open. The next search should focus on runtime functions that receive the actual +0x2F8 vector base or an individual record pointer, rather than generic helpers that only copy/move/destroy 0x88-byte records.

### Instruction evidence

The exact module is S5API.dll from renderer-core workflow run 48034553337, SHA-256 9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908.

- FUN_1800b4490 at 0x1800B4490: repeated call to FUN_1800bbcc0, increment RBX += 0x88.
- FUN_1800b36d0 at 0x1800B36D0: computes allocation size using 0x88, then moves records with source/destination increments of 0x88; the descriptor triple at +0x70 is moved as part of the record.
- FUN_1800b0b30 at 0x1800B0B30: calls FUN_1800be930 for each record and increments by 0x88.

Static disassembly only; the DLL was not executed.

## Verified zero-fill register provenance in FUN_1800d5a00 — 2026-12-08

A fresh instruction-level pass over the function entry through the `+0x70` resize loop resolves the fill-value register rather than inferring it from the helper shape. `xmm8` is explicitly cleared by `xorps xmm8, xmm8` at `0x1800D5BB1`. The only other `xmm8` occurrence in the function before the `+0x70` fill site is its callee-save spill at `0x1800D5A2E`; there is no intervening instruction that writes `xmm8` before it is consumed at `0x1800D7489`.

At `0x1800D7489`, the zero float is stored to the local fill scalar. In the capacity-growth branch, `0x1800D74B5` / `0x1800D74BA` transfer the same zero bit pattern to integer registers; the byte-fill helper is called with zero and `4 * elementCount` bytes. In the in-capacity growth branch, the code passes the zero scalar to the resize helper and, where it uses `rep stosd`, the repeated dword value is zero. Therefore the earlier conclusion that newly exposed `+0x70` elements are zero-initialized is now supported by register provenance, not merely by a presumed default value.

The `+0x70` vector count remains `C * (N + 2*P)`, with `C = record[+0x18]`, `N = record[+0x1C]`, and `P` the local half-boundary padding term described above. This still does not establish what later operation reads the buffer or what semantic quantity it represents.

### Exact instruction evidence

- `0x1800D5BB1`: `xorps xmm8, xmm8` — establishes the zero fill scalar.
- `0x1800D7489`: `movss [rsp+0x68], xmm8` — transfers the scalar to the resize helper argument.
- `0x1800D74B5`–`0x1800D74DE`: zero-valued fill path for newly allocated storage.
- `0x1800D7521`–`0x1800D754C`: compares the resize fill scalar with zero and uses zero `rep stosd` for the newly exposed range.

Evidence is the exact `S5API.dll` from renderer-core workflow run 48034553337, SHA-256 `9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`. Static disassembly only; the DLL was not executed.

## Confirmed residual forward consumer does not read record +0x70 — 2026-12-08

The callsite inside `FUN_1800c7ad0` passes an individual residual state record as the fourth argument to `FUN_1800c5d50`:

```c
FUN_1800c5d50(
    blockDataBase + blockIndex * 0x100,
    workspaceA,
    workspaceB,
    stateRecordBase + blockIndex * 0x88);
```

This resolves the consumer's fourth argument to the same `0x88`-byte record selected from the root `+0x2F8` vector. The decompiled body of `FUN_1800c5d50` reads and updates record-local work/history state and calls `FUN_1800c67e0` with the record base and `record + 0x08`. The latter uses the ring-buffer fields passed at that shifted base. Across both recovered bodies, the highest record-relative field reached is within the existing work/history region ending at `+0x50`; neither function forms or dereferences the descriptor at `record + 0x70`.

This is a stronger negative result than merely observing no `+0x70` displacement in an uncorrelated global scan: the actual state-record pointer provenance is established at the `FUN_1800c7ad0` callsite, and the two downstream residual-forward functions are available for inspection. It establishes that the current residual forward block calculation does not consume the `+0x70` float vector. It does not rule out another phase, callback, or helper outside these two functions reading it.

The residual forward operation still uses the other record members: the first work-buffer descriptor, the second work-buffer descriptor, the history control and history ring descriptor. The `+0x70` array is allocated and zero-initialized by `FUN_1800d5a00`, but its consumer is not part of this particular forward block call chain.

### Evidence

- `FUN_1800c7ad0` callsite at `0x1800CAE7B` passes `blockIndex * 0x88 + *(param_1 + 0x2F8)` as the fourth argument to `FUN_1800c5d50`.
- `FUN_1800c5d50` decompilation at `0x1800C5D50` accesses the state record and calls `FUN_1800c67e0(record, record + 0x08)`.
- `FUN_1800c67e0` decompilation at `0x1800C67E0` uses the ring-buffer fields from the shifted record pointer.

Source: `S5API_RENDER_HOT_PATH.md` from renderer-core workflow run 48034553337, artifact ID 16155972909. Static analysis only; the DLL was not executed.

## Copy-assignment caller chain for the residual-state vector — 2026-12-08

The previously identified `FUN_1800c47a0` caller at `0x1800AEE49` was inspected together with the full `FUN_1800af720` body.

`FUN_1800c47a0` is an object copy-assignment routine: its entry uses `RCX` as destination object and `RDX` as source object. At offsets `+0x2F8`, it forms the address of the destination vector triple and the source vector triple, computes the source record count from `(end - begin) / 0x88`, and calls `FUN_1800af720(destinationVector, sourceBegin, count)`. The caller at `FUN_1800aee20` conditionally invokes this assignment after resolving two nested object pointers; the exact higher-level C++ type/name of those pointer owners is not established by this callsite alone.

`FUN_1800af720` implements vector copy assignment with three cases:

- If the destination has insufficient capacity, it grows the vector and copy-constructs the requested records with `FUN_1800bbcc0`.
- If existing destination records can be reused, it copy-assigns each record with `FUN_1800c05e0`.
- If the source is shorter than the destination's existing size, it destroys the excess destination records with `FUN_1800be930` and updates the logical end pointer.

For an existing record, `FUN_1800c05e0` passes its `record + 0x70` descriptor to the generic dynamic-array assignment helper. For a newly constructed record, `FUN_1800bbcc0` invokes the deep-copy constructor for that descriptor. Thus this caller chain preserves the `+0x70` vector contents when cloning/copying the state records, but it still performs generic element copying rather than interpreting the float values.

This confirms another lifecycle route by which a populated `+0x70` array can persist into a copied state object. It does not identify a numerical consumer. Also, although the `+0x2F8` layout and `0x88` stride match the render-state residual vector, the caller's nested pointer-owner type has not been recovered here; do not infer a specific public API object name from `FUN_1800aee20` alone.

### Instruction evidence

- `FUN_1800aee20` calls `FUN_1800c47a0` at `0x1800AEE49` after two pointer-validity checks.
- `FUN_1800c47a0` handles the vector at `+0x2F8` at `0x1800C4987`–`0x1800C49C2`; the source record stride is `0x88`.
- `FUN_1800af720` dispatches to `FUN_1800bbcc0` for newly constructed records, `FUN_1800c05e0` for reused records, and `FUN_1800be930` for excess records being destroyed.

Binary provenance: `S5API.dll` from renderer-core workflow run 48034553337, SHA-256 `9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`. Static disassembly only; the DLL was not executed.

## Parent object copy path for FUN_180126850 — 2026-12-08

A whole-module direct-call scan found one caller of `FUN_180126850`: the
call at `0x180099A97` inside `FUN_180098F20`. The latter is itself a
large object copy-assignment routine. Its entry uses `RCX` as destination
and `RDX` as source, rejects null objects, and first requires the 64-bit
member at object-relative `+0x10` to match. It then copies multiple
fixed-size embedded regions and dynamically sized members from the source
to the destination.

Near the end of this assignment routine, the special-mode branch is taken
only when the copied mode value in `r13d` equals 3. Within that branch, the
routine checks the nested member pointers at object-relative `+0x1A128`
on both destination and source, then calls `FUN_180126850`. The arguments
are those two member pointers. This establishes the parent operation as
conditional deep-copy/assignment of a nested member, rather than a direct
render-frame numerical operation.

The call chain is therefore:

```text
FUN_180098F20  (large object copy assignment; mode == 3)
  -> FUN_180126850 (validates two pointer-to-pointer wrappers)
    -> FUN_1800aee20 (resolves nested objects and conditionally assigns)
      -> FUN_1800c47a0 (copies the object owning +0x2F8)
        -> FUN_1800af720 (copies 0x88-byte records)
          -> FUN_1800bbcc0 / FUN_1800c05e0
             (deep-copy record +0x70 dynamic-array descriptor)
```

The offsets `+0x1A128` and `+0x2F8` are relative to different object
bases and must not be conflated. The chain explains how the residual-state
vector is preserved during a particular parent-object copy path. It still
contains no numerical read of the float payload behind record `+0x70`,
so the downstream-consumer question remains open.

### Instruction evidence

- `FUN_180098F20` entry at `0x180098F20`: destination/source arguments
  are saved from `RCX/RDX`; object-relative `+0x10` is compared.
- `0x180099A74`–`0x180099A97`: mode value is compared with 3, then the
  nested member pointers at `+0x1A128` are validated before the call.
- `FUN_180126850` at `0x180126850`: validates both wrapper arguments and
  calls `FUN_1800aee20` at `0x1801268A1`.
- Whole-module direct-call scan: the only direct call to
  `FUN_180126850` is `0x180099A97`.

Binary provenance: `S5API.dll` from renderer-core workflow run
48034553337, SHA-256
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
Static disassembly only; the DLL was not executed. The C++ type and public
API name of the parent object remain unidentified.

## Public render wrapper to per-frame forward orchestration — 2026-12-08

The render request wrapper chain exposes a concrete route into the model's
per-frame forward worker. The public wrapper `FUN_180126c20` packages its
arguments and calls `FUN_1800aec40`. The latter resolves the render-context
and state pointers from its wrapper structure, then calls
`FUN_1800c4730(renderContext)` to obtain a companion state object.
It reads that object's integer field at `+0x624`, requires it to be at
least one, copies the value into the target state object's `+0x624`, and
then calls `FUN_1800c7ad0` with the resolved model-state pointer and the
three frame arguments.

The instruction-level call setup at `0x1800AEC95`–`0x1800AECBA` confirms
that `FUN_1800c7ad0` is the actual per-frame render-state forward operation
reached through this wrapper. The decompilation of `FUN_1800aec40` also
shows the failure path raising `E100D` when the nested state pointer is
missing and `E1004` when the companion state's `+0x624` value is below one.

This is a render orchestration entry, not evidence that the residual-state
record's `+0x70` float vector is consumed. The known forward worker still
passes each selected record to `FUN_1800c5d50`, whose recovered body does
not access that descriptor. The wrapper trace instead gives a reliable
starting point for mapping the provider-facing render callback and its
frame arguments.

### Related request wrappers

- `FUN_180126c20` forwards to `FUN_1800aec40` (per-frame render orchestration).
- `FUN_180127330` forwards to `FUN_1800aeea0` (copies a scalar into nested
  state field `+0x3678`).
- `FUN_180126e30` forwards to `FUN_1800aed70` (copies a float array from
  nested state offset `+0xA0`).
- `FUN_180126d40` forwards to `FUN_1800aea60`; its inner operation has
  not yet been inspected in this step.

The four wrappers validate the context pointer and nested state pointer
before dispatch. The exact public C++ names and ABI-level semantic names
remain unresolved; the function roles above are based on observed argument
flow and field accesses, not guessed API labels.

### Instruction evidence

- `FUN_180126c20` calls `FUN_1800aec40` after validating its first two
  arguments and building the wrapper argument array.
- `FUN_1800aec40` at `0x1800AEC40`: resolves arguments from the wrapper,
  validates the nested state, calls `FUN_1800c4730`, checks/copies
  `+0x624`, and calls `FUN_1800c7ad0` at `0x1800AECBA`.
- `FUN_180127330`, `FUN_180126e30`, and `FUN_180126d40` dispatch to
  `FUN_1800aeea0`, `FUN_1800aed70`, and `FUN_1800aea60`, respectively.

Binary provenance: `S5API.dll` from renderer-core workflow run
48034553337, SHA-256
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
Static disassembly only; the DLL was not executed.

## Three-argument wrapper FUN_180126d40: float-array transfer — 2026-12-08

The previously uninspected wrapper `FUN_180126d40` has one direct inner
operation: it validates its first two pointer arguments, builds a three-slot
wrapper from stack addresses, and calls `FUN_1800aea60` at
`0x180126ddb`. The third argument is retained in the wrapper as the
third slot; the inner routine uses it as the destination pointer.

In `FUN_1800aea60`, the nested source object is resolved through the first
and second wrapper slots. The inner routine then reads:

- element count from source-object offset `+0x0C` (signed 32-bit);
- source data pointer from source-object offset `+0xB8`;
- destination pointer from the third wrapper slot.

It sign-extends the count, multiplies it by four, and calls the imported
copy helper with destination, source data and byte count. Thus the observed
transfer width is four bytes per element. The function does not perform
floating-point arithmetic on those elements; it copies an opaque 4-byte
array. Although the width is compatible with float32, the element type and
semantic role are not established by this function alone.

This route is distinct from the per-frame render call through
`FUN_1800aec40 -> FUN_1800c7ad0`. It is a provider-facing data-transfer
wrapper, but the source object's public meaning and the relationship of
its `+0xB8` payload to the render-state residual record remain unknown.
In particular, this is not evidence that it reads the residual-state
record's `+0x70` vector: the source base is reached through a different
nested object pointer chain, and no such record-base provenance appears
in this function.

### Instruction evidence

- `FUN_180126d40` validates `RCX` and `RDX`, creates wrapper slots at
  `[rsp+0x50]`, `[rsp+0x58]`, and `[rsp+0x60]`, then calls
  `FUN_1800aea60` at `0x180126ddb`.
- `FUN_1800aea60` at `0x1800AEA84`–`0x1800AEA96` loads the count from
  source `+0x0C`, multiplies by four, loads the source pointer from
  `+0xB8`, and prepares the copy call.
- `0x1800AEA96`: `RCX` is the third-slot destination, `RDX` the source
  data pointer, and `R8` the byte count. The call at `0x1800AEA96` targets
  the module's imported copy-helper thunk at `0x18018518A`.
- The whole-module direct-call scan found this wrapper as the direct caller
  of `FUN_1800aea60`.

Binary provenance: `S5API.dll` from renderer-core workflow run
48034553337, SHA-256
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
Static disassembly only; the DLL was not executed.

## Per-frame caller of the provider array-transfer wrappers — 2026-12-08

The callsite of `FUN_180126d40` is inside the large frame-processing
routine beginning at `S5API.dll!0x1800925F0` (Ghidra/LLVM symbol label
`Func_92864e29`). This identifies the array transfer as part of the
per-frame processing loop, rather than an isolated setup or copy operation.

At callsite `0x1800957C5`, the routine passes:

- the provider/render context's nested object at `context + 0x1A128`;
- the provider handle at `*(context + 0x10) + 0x20E8`;
- a destination address computed as `context + 0x59A4C + slot * 4`.

The adjacent call at `0x18009579B` invokes `FUN_180126e30` with the same
provider handle and nested object, but writes to a separate per-slot region
at `context + 0x1CB40 + slot * 4`. The slot index is derived from the
low six bits of the context's rolling counter at `+0x30B40`, with the
code applying the corresponding ring-slot mask before computing the
per-slot stride.

Combining this caller with the inner `FUN_1800aea60` body establishes that
the `FUN_180126d40` path copies a count-sized, four-byte-element payload
from the nested provider object (count at nested `+0x0C`, data pointer at
nested `+0xB8`) into the current frame-history slot beginning at context
`+0x59A4C + slot*4`. The adjacent `FUN_180126e30` path supplies another
provider array to a different frame-history region. These are frame-loop
outputs and are likely part of the provider's per-frame analysis/result
interface; the exact semantic names of the two arrays are not yet proven.

The same frame routine then computes and stores additional per-slot timing
and scalar values, and advances the rolling counter at context `+0x30B40`.
This provides a useful boundary for the next trace: identify the nested
provider object's producer/populator and determine how its `+0x0C` count
and `+0xB8` data pointer are assigned before this callback is invoked.

This remains separate from the render-state residual record vector at
root `+0x2F8`. No pointer provenance in this call chain ties the nested
provider payload to residual record `+0x70`.

### Instruction evidence

- `0x18009579B`: call `FUN_180126e30` with destination based on
  `context + 0x1CB40 + slot*4`.
- `0x1800957C5`: call `FUN_180126d40` with destination based on
  `context + 0x59A4C + slot*4`.
- `0x1800957A0`–`0x1800957C5`: derive the current context, nested provider
  object and provider handle for the second transfer.
- `FUN_1800aea60`: obtains count from nested object `+0x0C`, source data
  pointer from nested object `+0xB8`, and copies `count*4` bytes to the
  caller-supplied destination.

Binary provenance: `S5API.dll` from renderer-core workflow run
48034553337, SHA-256
`9ec85e74cedb09a858170b321cfaeabc450644ef9269ea42398bf3290ce82908`.
Static disassembly only; the DLL was not executed.

## Provider result-holder construction — 2026-12-08

The frame-loop source argument at `context + 0x1A128` is initialized earlier in
`Func_6b47c126`, not directly inside the frame callback. At
`0x180091D87`–`0x180091D93`, the routine obtains the provider handle
from `[r15 + 0x20E8]`, calls `FUN_1801269F0`, and stores the
returned pointer in `[r14 + 0x1A128]`.

`FUN_1801269F0` allocates an 8-byte holder, calls
`FUN_1800CCCE0(providerHandle)`, and stores that call's return pointer
in the holder at `0x180126A69`–`0x180126A71`. Thus
`context + 0x1A128` points to a one-pointer holder whose pointee is
produced by `FUN_1800CCCE0`. This is the concrete construction path
for the object later passed as the second argument to `FUN_180126D40`.

`FUN_1800CCCE0` itself allocates a `0x37A0`-byte object,
initializes it, calls `FUN_1800C4730(providerHandle)`, passes that
result with the new object to `FUN_1800CDBB0`, then wraps the
resulting object pointer in a separately allocated 8-byte holder. The routine
also contains cleanup of intermediate allocations. The exact class identity
and the relationship between this object's internal fields and the
`+0x0C/+0xB8` array descriptor read by `FUN_1800AEA60` are
not yet proven; the next useful target is `FUN_1800CDBB0` and its
field writes.

### Instruction evidence

- `0x180091D87`–`0x180091D93`: obtain handle, call
  `FUN_1801269F0`, store return at context `+0x1A128`.
- `0x180126A4C`–`0x180126A71`: allocate 8-byte holder and
  store `FUN_1800CCCE0` return value in its first pointer slot.
- `0x1800CCCF9`–`0x1800CCD46`: allocate/zero `0x37A0`
  bytes, obtain `FUN_1800C4730` result, and pass both to
  `FUN_1800CDBB0`.
- `0x1800CCD4B`–`0x1800CCD70`: allocate an 8-byte holder
  and store the newly built object pointer in it.

Static disassembly only; no runtime behavior was executed or inferred from
live memory.

## Inspection of FUN_1800CDBB0 — 2026-12-08

The beginning of `FUN_1800CDBB0` uses `RCX` as destination
(`RDI` after the prologue) and `RDX` as source
(`RBX`). It first validates a nested pointer chain at source
`+0x38` and `[source+0x38]+0x10`, then copies the
source's leading scalar fields to the destination. In particular,
`[source+0x0C]` is copied verbatim to `[destination+0x0C]`
at `0x1800CDBE8`–`0x1800CDBEB`. This instruction does not
derive or calculate that count.

The routine continues through extensive nested-field copying and later
processing loops. In the inspected disassembly range, there is no direct
memory operand `[RDI+0xB8]` or `[RBX+0xB8]`; occurrences
of stack-local `[RBP+0xB8]` are temporary loop variables and must
not be confused with the provider object's `+0xB8` field. The
only visible `[RSI+0x0C]` writes in this function occur in separate
nested processing/control structures and cannot be assigned to the outer
provider object without additional pointer provenance.

Consequently, this inspection establishes that `FUN_1800CDBB0`
copies the incoming `+0x0C` value, but does not yet identify the
producer of the `+0xB8` payload pointer. It also does not prove
that the `+0x0C` field being copied is necessarily the same
subobject field read by `FUN_1800AEA60`; the pointer relationship
must be followed through the `FUN_1800CCCE0` construction call.

Static disassembly only. No runtime execution was performed.

## Provenance of the object passed into FUN_1800CDBB0 — 2026-12-08

The call to `FUN_1800CDBB0` inside `FUN_1800CCCE0` is a
copy/clone operation from the provider's existing companion object, not an
independent population of the `+0x0C` and `+0xB8` fields.

`FUN_1800C4730(providerHandle)` first dereferences the handle at
`[providerHandle]`, then checks the nested chain
`[object+0x38]` and `[[object+0x38]+0x10]`. If valid, it
returns the original `object` pointer unchanged. Therefore the
`RDX` source argument to `FUN_1800CDBB0` is the existing
provider companion object reached through the handle.

`FUN_1800CDBB0` copies scalar `+0x0C` from that source
object to the newly allocated destination. It also delegates multiple
embedded members to copy helpers. At offsets `+0xA0` and
`+0xB8` it passes the addresses of the source and destination
members to `FUN_18001A840`, rather than directly assigning a
single pointer-sized value. This is consistent with copying an embedded
container/descriptor, but the exact member type and helper semantics remain
unresolved.

This narrows the producer question: the array descriptor used by
`FUN_1800AEA60` is inherited from the existing companion object
through this clone path. The actual writer that originally populates that
companion object's `+0xB8` member must be found upstream of
`FUN_1800C4730`; `FUN_1800CDBB0` itself is not the
producer.

### Instruction evidence

- `FUN_1800C4730` at `0x1800C4734`–`0x1800C4750`:
  handle dereference, nested validity checks, return original object pointer.
- `FUN_1800CCCE0` at `0x1800CCD38`–`0x1800CCD46`:
  call `FUN_1800C4730` and pass its return as `RDX` to
  `FUN_1800CDBB0`.
- `FUN_1800CDBB0` at `0x1800CDBE8`–`0x1800CDBEB`:
  copy source `+0x0C` scalar to destination.
- `FUN_1800CDBB0` at `0x1800C47ED`–`0x1800C480E`:
  copy members at `+0xA0` and `+0xB8` through
  `FUN_18001A840`.

Static disassembly only; no runtime execution was performed.

## Type evidence for the provider +0xB8 member — 2026-12-08

The helper used to copy the source and destination members at `+0xB8`
is `FUN_18001A840`. Its implementation confirms that the member is a
dynamic array descriptor for four-byte elements, rather than a single pointer
field.

The helper receives descriptor addresses in `RCX` (destination) and
`RDX` (source). It reads the begin, logical-end, and capacity-end
pointers at descriptor offsets `+0x00`, `+0x08`, and
`+0x10`. It computes the source element count as
`(source.end - source.begin) / 4`. If destination capacity is
insufficient, it grows the destination and copies `count * 4`
bytes. Otherwise it reuses the existing allocation and copies into it,
updating the destination logical-end pointer. Thus the `+0xB8`
member is a vector-like container of opaque 4-byte values.

This is stronger than the earlier inference that `+0xB8` was merely
some embedded container: its element width and descriptor layout are now
confirmed. It still does not establish whether those four-byte values are
float32, integer values, or another packed scalar representation. The
provider's original companion object remains the source of the vector, so
the producer/writer that fills its begin/end range is still the next target.

### Instruction evidence

- `0x1800C4800`–`0x1800C480E`: `FUN_1800CDBB0`
  passes addresses of source and destination `+0xB8` members to
  `FUN_18001A840`.
- `0x18001A852`–`0x18001A879`: helper reads descriptor
  begin/end/capacity pointers and derives element counts using a four-byte
  stride.
- `0x18001A887`–`0x18001A8A8`: insufficient-capacity path
  allocates and copies `4 * count` bytes.
- `0x18001A8B5`–`0x18001A90B`: reuse-capacity path copies
  existing and appended portions, then updates destination logical end.

Static disassembly only; no runtime execution was performed.

## Boundary check: S5API readers versus original provider writer — 2026-12-08

A targeted whole-module call/reference review found that the object returned
by `FUN_1800C4730` is consumed by a family of thin S5API accessors
around `0x1800AE700`–`0x1800AEA60`. These accessors repeatedly
resolve the same object through `FUN_1800C4730` and read individual
scalar fields (for example `+0x0C`, `+0x10`, and fields in
the `+0x600` range) or copy the `+0xB8` vector through
`FUN_1800AEA60`. This accessor family is evidence that S5API exposes
the companion object's fields through a provider-facing wrapper layer.

The `+0xB8` member's copy helper `FUN_18001A840` has many
callers in S5API, but the calls include unrelated object-copy paths and do
not identify the original producer of this particular provider object's
vector. A broad scan for raw stores to displacement `+0xB8` also
returns many unrelated structures; displacement-only matches are not valid
field provenance. No writer has therefore been attributed to the specific
object returned by `FUN_1800C4730`.

Current boundary conclusion: within the inspected S5API path, the companion
object is resolved from the provider handle, then read and cloned. The
original population of its `+0xB8` vector may occur in the provider
implementation or another module, rather than in the S5API accessor/clone
functions. This is a working boundary hypothesis, not proof that S5API never
writes the member. The next trace should follow creation/registration of the
provider handle at `[providerHandle]` and identify the concrete
provider implementation/module behind it.

### Instruction evidence

- `0x1800C4730` is called by the accessor family at
  `0x1800AE714`, `0x1800AE784`, `0x1800AE7F4`,
  `0x1800AE874`, `0x1800AE8F4`, `0x1800AE964`,
  `0x1800AE9F4`, and `0x1800AEA98`.
- `0x1800AE8F4` reads a 32-bit value from the resolved object at
  `+0x0C`; `FUN_1800AEA60` obtains the vector payload via
  `+0xB8`.
- `FUN_1800CDBB0` copies the object and delegates `+0xB8`
  to `FUN_18001A840`; this is clone behavior, not original
  population evidence.

Static disassembly only. No runtime execution was performed.

## Provider-handle owner initialization — 2026-12-08

The provider handle used by the frame callback is assigned during setup
routine `Func_47a12a73`. At `0x18008ABE1` it calls
`FUN_180126940` and stores the returned pointer at
`[r14+0x20E8]`. The same field is subsequently passed as the
provider-handle argument to `FUN_1801269F0`, `FUN_1801270A0`,
and `FUN_1801272B0`.

`FUN_180126940` allocates an 8-byte holder and a separate
`0x37A0`-byte object, zeroes the object, invokes
`FUN_1800BCA40` as its initializer, and stores the initialized
object pointer in the holder. It returns the holder pointer. This establishes
the construction of the handle owner object; it does not by itself identify
the companion object returned later by `FUN_1800C4730`.

`FUN_1800BCA40` initializes a large object field-by-field. Among
the initial writes, it sets many pointer-sized fields to null, including
the field at `+0xB8` of this `0x37A0` object. Do not
conflate that `+0xB8` with the four-byte vector descriptor at
`+0xB8` in the separate companion object read by
`FUN_1800AEA60`: the two offsets belong to different base objects
and have not been shown to alias.

After the handle is stored, setup code calls `FUN_180127220(handle, text)`
and `FUN_180127630(handle, 0)`. These appear to be subsequent
configuration calls on the newly created handle. Their internal effects
remain to be traced; the next narrow target is the handle's initialization
and configuration path, especially `FUN_180127220` and
`FUN_180127630`, to determine how it acquires or creates the
companion object.

### Instruction evidence

- `0x18008ABE1`–`0x18008ABED`: call
  `FUN_180126940` and store returned handle at
  `[r14+0x20E8]`.
- `0x18012694A`–`0x180126996`: allocate holder and
  `0x37A0` object, zero object memory, call constructor
  `FUN_1800BCA40`, store object pointer in holder.
- `0x1800BCA40` at `0x1800BCAD6`: initialize this
  object's `+0xB8` pointer-sized field to null.
- `0x18008ACF9` and `0x18008AD07`: invoke configuration
  wrappers on the stored handle.

Static disassembly only; no runtime execution was performed.

## Effect of initial handle configuration wrappers — 2026-12-08

The two setup calls following `FUN_180126940` do not directly populate the companion object's `+0xB8` vector.

`FUN_180127220(handle, text)` validates the handle holder, builds a temporary string/conversion object through `FUN_1800B8F60` and `FUN_1800CED10`, then passes the converted value into `FUN_1800DC4B0`. Its visible effect is string/configuration handling; the function does not access the companion object's `+0xB8` descriptor.

`FUN_180127630(handle, 0)` validates the handle holder and calls `FUN_1800AF230`. That helper sets a boolean-like flag at handle-owner `+0x618` from the supplied integer argument. If the owner has a non-null resource at `+0x78`, it creates an 8-byte replacement resource and calls `FUN_180129240` with values read from the owner, including fields at `+0x04`, `+0x0C`, `+0x10`, `+0x61C`, `+0x620`, and `+0x3418`; it then replaces and releases the previous `+0x78` resource. This is a configuration/resource-refresh path, not an observed write to the separate companion object's `+0xB8` vector.

The setup sequence therefore establishes the handle owner and applies configuration, but the current evidence does not show either wrapper creating the companion object returned by `FUN_1800C4730`, nor filling its four-byte vector. The next trace should follow the handle owner's resource/companion creation path, starting with `FUN_180129240` and the owner field `+0x78`, while keeping that resource distinct from the companion object's `+0xB8` member until pointer provenance connects them.

### Instruction evidence

- `FUN_180127220` at `0x180127284` calls `FUN_1800AF170` with temporary wrapper slots; `FUN_1800AF170` performs string conversion/handling through `FUN_1800B8F60`, `FUN_1800CED10`, and `FUN_1800DC4B0`.
- `FUN_180127630` at `0x180127693` calls `FUN_1800AF230`.
- `FUN_1800AF230` at `0x1800AF252` writes the boolean-like value to owner `+0x618`; at `0x1800AF263`–`0x1800AF2C3` it prepares parameters and calls `FUN_180129240`; at `0x1800AF2C9`–`0x1800AF2E6` it replaces and releases the previous owner `+0x78` resource.

Static disassembly only; no runtime execution was performed.

## FUN_180129240 resource factory inspection — 2026-12-08

The call from `FUN_1800AF230` to `FUN_180129240` creates a separate configuration/resource object; it is not a direct constructor for the companion object whose `+0xB8` vector is read by `FUN_1800AEA60`.

`FUN_180129240` receives a caller-allocated output holder in `RCX`, allocates an internal `0x14A0`-byte object, and passes that object plus scalar/flag parameters to `FUN_180128C40`. It then stores the returned object pointer into the caller's holder (`[holder]`) and returns the holder address. Thus the caller's 8-byte allocation is an owning pointer slot, not the resource object itself.

`FUN_180128C40` initializes the `0x14A0` object. It stores three integer parameters at offsets `+0x00`, `+0x04`, and `+0x08`, a float parameter at `+0x0C`, and initializes several embedded pointer/array descriptors. It also calls helper routines to prepare internal arrays and computes size/count-related fields at `+0x10`, `+0x14`, `+0x18`, and `+0x20`. The visible implementation is therefore a structured processing/configuration object with internal buffers, not a trivial resource token.

Important separation: the `+0xB8` field under investigation belongs to the provider companion object reached through `FUN_1800C4730`. The `0x14A0` object created here is stored under the handle owner's `+0x78` resource slot. No pointer flow in this call chain connects this resource object's internal arrays to the companion object's `+0xB8` vector. This route is therefore not yet the missing writer; it is a distinct configuration resource path.

### Instruction evidence

- `FUN_180129240` at `0x180129265`–`0x1801292C2`: allocate `0x14A0` bytes, marshal arguments, call `FUN_180128C40`, and retain its returned pointer.
- `FUN_180129240` at `0x1801292CA`–`0x1801292CD`: store the created object pointer in the caller-provided holder and return that holder.
- `FUN_180128C40` at `0x180128C6C`–`0x180128C7F`: initialize the first four scalar fields.
- `FUN_180128C40` at `0x180128CF9`–`0x180128D35`: initialize embedded descriptors and pointer fields in the `0x14A0` object.
- `FUN_180128C40` at `0x180128D5D`–`0x180128EAF`: call buffer/array preparation helpers and compute internal count/capacity fields.

Static disassembly only; no runtime execution was performed.

## Companion-link field remains unset in fresh handle constructor — 2026-12-08

A focused re-check of `FUN_1800BCA40`, the initializer for the `0x37A0`-byte handle-owner object, shows that its `+0x38` pointer field is explicitly initialized to null (`mov qword ptr [rcx+0x38], rsi`, with `RSI` cleared). This matters because `FUN_1800C4730` later dereferences the handle to obtain this owner object and validates the chain through owner `+0x38` and then nested `+0x10` before returning the owner pointer.

Therefore, a freshly constructed handle owner does not yet satisfy the companion-validity condition checked by `FUN_1800C4730`. The companion chain must be established later by another initialization/configuration step, or by an external provider-side operation. The two setup wrappers already inspected (`FUN_180127220` and `FUN_180127630`) do not show a write to this owner `+0x38` field. No writer is attributed yet; displacement-only matches in unrelated functions were excluded.

This is a useful lifecycle constraint: the `+0xB8` vector accessor can only succeed after the owner `+0x38 -> +0x10` chain becomes valid. The next step is to trace the remaining handle setup/update wrappers and identify the first operation that installs owner `+0x38`, rather than continuing to analyze the separate `+0x78` transform-resource factory.

### Instruction evidence

- `FUN_1800BCA40` at `0x1800BCA73`: writes the cleared `RSI` value to owner `+0x38`.
- `FUN_1800C4730` checks owner `+0x38`, then the nested object's `+0x10`, before returning the owner pointer.
- Setup calls `FUN_180127220` and `FUN_180127630` were inspected in the preceding entry; neither was found to install owner `+0x38`.

Static disassembly only; no runtime execution was performed.

## Provider owner `+0x38` installation traced through the name/config setter — 2026-12-08

The previously missing write to the handle-owner object's `+0x38` field is in `FUN_1800CED10`, reached from the public wrapper `FUN_180127220` through `FUN_1800AF170`.

Argument provenance is explicit:

1. `FUN_180127220(handle, text)` builds a two-slot wrapper whose first slot points to its saved `handle` argument and whose second slot points to its saved `text` argument (`0x180127284`–`0x180127298`).
2. `FUN_1800AF170` dereferences the first slot twice: `rax = [wrapper+0x00]`, `rdx = [rax]`, then `rbx = [rdx]` (`0x1800AF17F`–`0x1800AF18C`). Since the wrapper slot points to the saved handle argument and the handle is the 8-byte holder, `RBX` is the initialized `0x37A0` handle-owner object.
3. After preparing a temporary parsed value via `FUN_1800B8F60`, `FUN_1800AF170` passes `RCX=RBX` (the owner object) and `RDX=&stack_temp` to `FUN_1800CED10` (`0x1800AF1B8`–`0x1800AF1C0`).
4. `FUN_1800CED10` allocates a `0x30`-byte subobject, initializes its vtable and fields, copies the prepared 32-byte value into its `+0x10` and `+0x20` regions, then installs `owner+0x38 = subobject+0x10` and `owner+0x40 = subobject` (`0x1800CED8B`–`0x1800CEDF9`). The old `owner+0x40` object is released through `FUN_1800D9E60` when non-null (`0x1800CEDF9`–`0x1800CEE09`).

This closes the earlier lifecycle gap: the initial constructor `FUN_1800BCA40` zeros owner `+0x38`, and the setup-time call `FUN_180127220` subsequently installs the nested subobject through `FUN_1800CED10`. `FUN_1800C4730` later loads `owner+0x38` and tests the qword at `(owner+0x38)+0x10`, which corresponds to the first qword in the subobject's `+0x20` region. The copy into that region comes from the parsed temporary value, so the validity check depends on the parsed content, not merely on the pointer being allocated.

The field is therefore a shared subobject view: `owner+0x38` points 0x10 bytes into the allocation, while `owner+0x40` retains the allocation base for ownership/release. This also explains why the clone routine `FUN_1800CDBB0` copies both `+0x38` and `+0x40` and increments the shared control block at `+0x40`.

### Evidence boundary

This proves the setter and pointer relationship. It does not yet establish the semantic meaning of the parsed 32-byte payload, nor does it prove that this `+0x38` subobject itself produces or owns the separate `+0xB8` 4-byte-element vector. The vector's writer remains a distinct unresolved question.

Static disassembly only; no runtime execution was performed.

## Original +0xB8 vector size initialization through FUN_1800D5A00 — 2026-12-08

The provider companion object's vector is now linked to its initial
configuration path.

At the end of `FUN_1800CED10(int *param_1, ...)`, the routine calls
`FUN_1800D5A00(param_1)` with the same object pointer. In
`FUN_1800D5A00`, the following fields are addressed through that
`int *` base:

- `param_1[3]` is the 32-bit count at byte offset `+0x0C`;
- `param_1 + 0x2e` is byte offset `+0xB8), the three-pointer
  vector descriptor previously read by `FUN_1800AEA60`.

The normalization call is:

```c
local_158 = local_158 & 0xffffffff00000000; /* low 32-bit fill value = 0 */
FUN_18007b870(param_1 + 0x2e, (longlong)param_1[3], &local_158);
```

`FUN_18007B870` interprets its first argument as a dynamic-array
descriptor with begin/end/capacity pointers and a four-byte element stride.
It adjusts the logical end to the requested element count and delegates
growth/fill work to `FUN_18000D410`; when reusing sufficient storage it
uses `FUN_18000FA00` with the supplied zero value. The precise allocator
growth helper `FUN_18000D410` has not yet been independently decompiled.

This is the first direct producer-side evidence for the same object-relative
`+0xB8) member consumed by `FUN_1800AEA60`: the vector is sized to the
same `+0x0C` count that the accessor later copies, with a zero fill value.
It establishes initialization/normalization, not the final runtime contents.
No non-zero write to this exact vector has yet been proven; frame-time
updates, if any, must be traced separately.

### Evidence chain

```text
FUN_1800CED10(owner, parsedConfig)
  -> FUN_1800D5A00(owner)
       -> FUN_18007B870(owner + 0xB8, owner[+0x0C], zero)
  ...
FUN_1800AEA60(owner)
  -> copy owner[+0x0C] * 4 bytes from owner + 0xB8
```

The pointer identity follows from the unchanged `param_1` passed at the
`FUN_1800CED10 -> FUN_1800D5A00` call and the provider-owner resolution
already established for `FUN_1800AEA60). Element semantics remain opaque:
four-byte width is proven, but float32 versus integer/packed scalar meaning
is not.

## Superseding trace: per-frame excitation writer for companion +0xB8 — 2026-12-08

The earlier producer question is now resolved. The vector at byte offset
`+0xB8` on the per-frame clone is not left as a zero-filled configuration
array: `FUN_1800C7AD0` writes the generated excitation samples into it on
each frame, before the public getter copies it out.

### Frame writer chain

`FUN_1800C7AD0` receives the clone object as `param_1`. Its leading
frame-preparation calls include:

```c
FUN_18012B150(*(undefined8 *)(param_1 + 0x1e),
              *(undefined8 *)(param_1 + 0x22), ...);
FUN_18012B470(*(undefined8 *)(param_1 + 0x1e),
              *(undefined8 *)(param_1 + 0x28));
FUN_18012B450(*(undefined8 *)(param_1 + 0x1e),
              *(undefined8 *)(param_1 + 0x2e));
```

Because this function views the clone as `int *`, `param_1 + 0x2e`
is its vector member at byte offset `+0xB8`.

`FUN_18012B150` generates the current frame's sample block by calling
`FUN_18012AD70` with a temporary `float[1024]` buffer. It then copies
`count * 4` bytes from that temporary buffer into the resource's sample
buffer at resource byte offset `+0x1480` (integer-word offset
`+0x520`). The routine also appends the values to its circular history
buffer and, on its enabled transform path, applies the window and forward
FFT for the separate spectrum output.

`FUN_18012B450` is the direct writer for the clone's `+0xB8` vector:

```c
memcpy(clone + 0xB8,
       *(void **)((int *)resource + 0x520),
       (longlong)*(int *)resource << 2);
```

The source count and destination vector length both correspond to the
render-state sample count at `+0x0C). The debug-instrumentation branch
inside `FUN_1800C7AD0` independently labels this exact vector
`"excitation"` and passes the same `param_1[3]` count to
`FUN_1800CCDB0`. Together with the float stores in `FUN_18012AD70`,
this establishes the element type and semantic role: **`+0xB8` is the
per-frame float32 excitation sample block**.

### Getter order and clone identity

The render wrapper `FUN_1800AEC40` passes the object held by the clone
holder to `FUN_1800C7AD0` as its first argument. The subsequent wrapper
`FUN_180126D40` passes that same holder to `FUN_1800AEA60`; the latter
dereferences the holder and copies from the clone's `+0xB8` member.
The enclosing frame loop therefore performs the write before the read:

```text
FUN_180126C20
  -> FUN_1800AEC40
      -> FUN_1800C7AD0(clone)
          -> FUN_18012B150
              -> FUN_18012AD70 -> float32 excitation samples
          -> FUN_18012B450 -> clone +0xB8
FUN_180126D40(clone holder, destination)
  -> FUN_1800AEA60 -> copy clone +0xB8, count * 4 bytes
```

This closes the earlier uncertainty about whether the per-frame callback
returns an initially zeroed vector: it returns the excitation block written
by that frame's forward-preparation path.

### Match to the existing Kotlin excitation implementation

The native algorithm in `FUN_18012AD70` matches the structure already
implemented by `S5MegpoidExcitationGenerator`: continuous phase
accumulation, optional phase wrapping, interpolated F0/noise/harmonic gains,
the periodic pulse-shaping term, and a cached-pair Gaussian noise term.
`FUN_180127720` is the Gaussian sampler; it draws two 24-bit uniform values
from the MT19937 stream, applies the Marsaglia polar transform, and caches
the second result. `FUN_180127A40` initializes the MT19937 state using
seed `0x2A` on the observed Megpoid resource-construction path.

One configuration detail matters for exact stream parity:
`FUN_180128C40` forwards its sixth argument into
`FUN_180127A40`'s optional initial-phase flag. The normal setup path
calls `FUN_180127630(handle, 0)`, which sets owner `+0x618` false;
`FUN_1800AF230` forwards that flag to the resource constructor. Therefore
the normal Megpoid path starts phase at zero and does not consume an extra
MT value before Gaussian generation. When the flag is enabled, the
constructor consumes one 24-bit uniform draw and stores the continuous float value
`uniform * 2π` as a float phase before the Gaussian stream begins.

The Kotlin factory now shares a single MT19937 instance between this
optional initial-phase draw and the Gaussian sampler, with
`randomizeInitialPhase=false` as the default for the observed setup.
Tests cover both the normal zero-phase path and the flag-enabled stream
ordering. The remaining parity check is against a live native render; no
vendor runtime was executed during this static analysis.
## Frame producer for provider +0xB8: excitation samples — 2026-12-08

The `+0xB8` vector is not merely a zero-filled configuration array. Its
per-frame producer is now identified in the render-state forward path
`FUN_1800C7AD0`.

The setup path first sizes the vector at root `+0xB8` to the root's
`+0x0C` sample count in `FUN_1800D5A00`, with a zero fill value. During each
forward call, `FUN_1800C7AD0` invokes the following sequence using the
excitation-transform state pointer stored at root `+0x78`:

1. `FUN_18012B150(state, input, frameValue)` generates the excitation frame.
   It calls `FUN_18012AD70`, writes the generated `count` float-sized samples
   into the transform state's internal buffer at state `+0x1480`, and updates
   its history/FFT state.
2. `FUN_18012B470(state, otherDestination)` copies the transform state's
   other frame buffer for a separate output.
3. `FUN_18012B450(state, destination)` copies `count * 4` bytes from
   `*(state + 0x1480)` to `destination`.

At the callsite in `FUN_1800C7AD0`, `destination` for step 3 is
`*(root + 0xB8)`, i.e. the begin pointer of the root's three-pointer vector
descriptor. `FUN_18012B450` obtains its copy length from the transform
state's leading count field. The transform state is constructed in
`FUN_1800AF230` using root `+0x0C` as that count, matching the vector length
established by `FUN_1800D5A00`.

The forward routine's optional diagnostic path subsequently calls
`FUN_1800CCDB0(root, "excitation", *(root + 0xB8), root[3])`.
This independently labels the exact same root vector as `excitation` and
uses the root's `+0x0C` count. The provider accessor
`FUN_1800AEA60` reads that count and copies the same vector's
`count * 4` bytes to its caller.

The resulting data path is:

```text
FUN_1800D5A00
  -> size and zero-fill root +0xB8 for root +0x0C samples

FUN_1800C7AD0
  -> FUN_18012B150
       -> FUN_18012AD70 generates excitation samples
       -> transform-state +0x1480 receives count * 4 bytes
  -> FUN_18012B450
       -> copy transform-state +0x1480 to root +0xB8 begin pointer
  -> optional diagnostic labels root +0xB8 as "excitation"

FUN_1800AEA60
  -> copy root +0xB8, root +0x0C * 4 bytes to caller
```

This closes the original producer question: the provider's `+0xB8` vector is
the per-frame excitation-sample output. The actual copy into the provider
vector is performed by `FUN_18012B450`; `FUN_18012B150` is its sample
generator/internal-buffer writer.

### Initial phase flag on the default Megpoid path

The excitation transform constructor `FUN_180128C40` forwards its
single-byte `param_6` to `FUN_180127A40` as the initial-phase enable flag.
The default owner setup calls `FUN_180127630(handle, 0)`, which sets owner
`+0x618` to false. When `FUN_1800AF230` refreshes the transform resource
at owner `+0x78`, it passes that flag into `FUN_180129240` and onward to
`FUN_180128C40`. Therefore the normal AI Megpoid path starts at phase zero
and does not consume an extra MT19937 value before Gaussian excitation.
The optional nonzero flag path does consume one value and stores
`int(unitRandom * 2π)` as the initial phase.

Static Ghidra decompilation only; no live S5API execution or PCM comparison
was performed.

## Native excitation constructor dimensions and frame window — 2026-12-08

The normal AI Megpoid setup supplies enough information to construct the
excitation-to-FFT frame session without guessing the hop or window:

- `FUN_1800AF230` calls `FUN_180129240` with the render-root
  `+0x0C) sample count, `+0x04) geometry/FFT length twice, and
  `+0x10) as a float scale.
- `FUN_180128C40` forwards the sample count and the integer-converted
  `+0x10) scale to `FUN_180127A40`. Its `-1.0f) period argument
  selects the fallback `periodScale = phaseScale * 0.5f). For the
  supplied Megpoid model, these are 320 samples, 32,000 and 16,000.
- The same constructor calls `FUN_18012A9A0(window, root+0x04,
  root+0x61C, root+0x3418)`. The normal blank-root defaults for
  `+0x61C) and `+0x3418) are both zero, selecting the full-length
  Hann branch over 1,024 samples:
  `0.5 - 0.5 * cos(i * 2π / 1023)`.
- `FUN_18012B150` generates exactly the sample count stored in the
  excitation state, appends those 320 values to its zero-initialized
  circular history, multiplies the latest 1,024-sample history frame by
  the Hann window, and calls the 1,024-point forward FFT.

Thus the normal native excitation session uses hop `param[3] = 320),
FFT/window length `param[1] = 1024), zero initial history, and the
full-length Hann window. The Android runtime now derives all of these from
its checked runtime-options descriptor rather than asking the caller to
supply unrelated transform constants. Alternate window-core/shape modes
remain separate paths and are not enabled by the observed normal defaults.

### Initial-phase machine-code clarification

The decompiler represents the phase field as an integer because the owning
state was typed as an `int *`. The instruction sequence at
`0x180127C5B)–`0x180127C7A), however, shifts the MT output,
converts it to single precision, multiplies by the two float constants
(`2^-24` and `2π`), and stores it with `movss` at state offset
`+0x20`. Therefore the optional initial phase is the continuous float
`uniform * 2π`, not an integer-truncated angle. The normal setup flag
remains false, so its default initial phase is zero and no phase-only MT
draw precedes Gaussian sampling.

## Native excitation circular-history alignment — 2026-12-08

The sample history in `FUN_180128C40` has independent write and FFT-read
cursors. With `fftSize = 1024` and `hopSamples = 320`:

- `blocks = ceil(1024 / 320) = 4`;
- the native mask bound is
  `1024/2 - 1 + (blocks + 1) * 320 = 2111`;
- rounding that bound to an all-ones mask gives `4095`, so ring
  capacity is `4096`;
- write cursor starts at `0`;
- FFT-read cursor starts at
  `-(blocks * 320 + 1024/2) = -1792`.

`FUN_18012B150` writes the current 320-sample excitation block at the
write cursor, reads 1,024 values starting at the independent FFT-read cursor,
multiplies by the native Hann window, runs the forward FFT, and advances the
read cursor by 320. This is not equivalent to simply taking the latest 1,024
samples after each append.

The Android `S5MegpoidForwardExcitationSession` retains its generic
latest-window mode for standalone use and exposes `nativeHistoryAlignment`
for the recovered S5API cursor/ring behavior. The prepared AI Megpoid runtime
selects native alignment. Tests verify both the generic behavior and the
native 4096-element ring / `-1792) starting cursor.
## Kotlin bridge for the provider excitation vector — 2026-12-08

`S5MegpoidForwardExcitationSession.processFrame()` retains the exact newly
generated hop before the FFT-history update. Its `copyLastExcitationSamples()`
method returns a defensive copy of that hop. This corresponds to the native
buffer copied by `FUN_18012B450` into provider `+0xB8`: exactly
`root[+0x0C]` float32 samples, not the `fftSize`-length window and not the
FFT spectrum returned by `processFrame()`.

The session resets this hop to a zero-filled array, and callers cannot mutate
the retained native-equivalent payload through the returned array. Unit test
`exposesExactGeneratedHopForProviderExcitationVectorCopy` checks payload size,
sample values, defensive-copy isolation, and reset behavior.
## Native Megpoid per-frame excitation gain defaults — 2026-12-08

The `FUN_1800C7AD0` callsite supplies the three float controls consumed by
`FUN_18012AD70` through `FUN_18012B150`:

- F0 is the frame's incoming float in `XMM2`; `FUN_1800C7AD0` saves and
  restores it before calling the transform.
- Noise gain is loaded from render-root `+0x614` into `XMM3`.
- Harmonic gain is the immediate single-precision constant
  `0x3dcccccd` (0.1), stored in the fifth-argument stack slot.

`FUN_1800BCA40` initializes root `+0x614` with bits `0x3c23d70a`,
which represent float32 `0.01`. The constructor evidence and the
`FUN_1800C7AD0` callsite together establish the normal default controls:
`targetNoiseGain = 0.01f` and `targetHarmonicGain = 0.1f`. F0 remains
per-frame input; it is not a fixed voicebank constant.

The Kotlin native session exposes `processNativeFrame(targetF0)`, which
uses these defaults and retains the generated hop for
`copyLastExcitationSamples()`. Lower-level `processFrame(...)` remains
available when explicitly supplied gains are needed.

Instruction evidence:

- `FUN_1800BCA40` at `0x1800BCA40` stores `0x3c23d70a` at root `+0x614`.
- `FUN_1800C7AD0` at `0x1800C7BC5` loads root `+0x614` into `XMM3`.
- `FUN_1800C7AD0` at `0x1800C7BB9` loads `0x3dcccccd`; at
  `0x1800C7BD8` it places the value into the fifth-argument stack slot.
- `FUN_18012B150` at `0x18012B179`–`0x18012B193` forwards the float
  controls to `FUN_18012AD70`, whose third, fourth and fifth parameters
  are respectively F0, noise gain and harmonic gain.

Static disassembly only; values are not inferred from a live render.
## Conditional skip of the excitation FFT — 2026-12-08

`FUN_1800C7AD0` computes a frame flag and writes it to transform-state
`+0x1499` through `FUN_18012C730` before calling `FUN_18012B150`.
The flag is true when all of the following conditions hold:

- root `+0x3400` is at least 2;
- bytes at root `+0x8B9`, `+0x8BB`, and `+0x36C9` are false;
- root pointer `+0x8B0` is null; and
- either byte `+0x36C8` is false, or the pointers at root `+0x3700`
  and `+0x3708` are equal.

`FUN_18012B150` always generates the excitation hop into its local buffer,
copies it to transform-state `+0x1480`, and appends its samples to the
circular history. It then checks state byte `+0x1499`:

- false: apply the window, advance the frame cursor, run the forward FFT,
  and copy the one-sided spectrum to the supplied spectrum destination;
- true: advance the frame cursor and return without windowing or FFT.

The outer `FUN_1800C7AD0` still calls `FUN_18012B450` afterward, so the
generated excitation hop is copied into provider `+0xB8` in either mode.
This confirms that excitation payload production and excitation-spectrum
production are separate outputs with a conditional FFT stage.

`S5MegpoidForwardExcitationSession.processFrame()` currently always runs its
FFT and therefore models the non-skipped branch. Its
`copyLastExcitationSamples()` payload remains the direct equivalent of
provider `+0xB8` regardless of the native FFT gate. The Android port has not
yet connected the above root flags to a frame-level skip decision; do not
treat the returned excitation spectrum as valid for a native frame whose
`+0x1499` gate is true.

Static disassembly evidence:

- `FUN_1800C7AD0` at `0x1800C7B5C`–`0x1800C7BA7` evaluates the root flags;
- `0x1800C7BB4` calls `FUN_18012C730` with the resulting byte;
- `FUN_18012B150` at `0x18012B1EE` branches on transform-state `+0x1499`;
- the true branch adds the hop count to the frame cursor and returns;
- the common caller invokes `FUN_18012B450` at `0x1800C7BFE` after
  `FUN_18012B150`, independent of the FFT branch.
### Gate-field population: confirmed owners and remaining unknowns

The displacement scan of the supplied `S5API.dll` correlates several gate
fields to their owners. The scan itself is displacement-only; the
assignments below are accepted only where the containing function and
object base are established by the surrounding decompilation:

- Root `+0x3400` is assigned by `FUN_1800CED10` from an integer-valued
  property (`FUN_1800E2070` lookup helper); missing property defaults to 0.
- Root bytes `+0x8B9`, `+0x8BA`, and `+0x8BB` are assigned by
  `FUN_1800CED10` from three boolean-valued model properties. Missing
  properties default to false. The key-preimage helpers for `+0x8B9` and
  `+0x8BB` are `FUN_1800E23F0` and `FUN_1800E6670`, respectively.
- Root `+0x8B0` is initialized to null by `FUN_1800BCA40`. In
  `FUN_1800D5A00`, a non-null value is treated as a `FILE*`, closed with
  `fclose`, and reset to null before the state refresh.
- Root `+0x36C8` and `+0x36C9` are initialized to zero by the root
  constructor. Their non-default writes occur in `FUN_1800CD0F0`.
- Root pointer fields `+0x3700` and `+0x3708` are initialized to null by
  the root constructor and are updated/compared by `FUN_1800CD0F0`.

This confirms that the FFT gate combines three distinct sources: model
configuration fields (`+0x3400`, `+0x8B9`, `+0x8BB`), an optional file
handle (`+0x8B0`), and mutable render-state flags/range pointers
(`+0x36C8`, `+0x36C9`, `+0x3700`, `+0x3708`).

### Golden-injection and golden-dump gate controls

The Ghidra decompilation of `FUN_1800CD0F0` resolves the mutable fields
used by the skip predicate. This routine is called by `FUN_1800D5A00`
on the normal render-state preparation path:

- It clears the previous per-track FILE handles and resets root `+0x36C8`.
- It empties the pointer ranges at `+0x3700/+0x3708`,
  `+0x3718/+0x3720`, `+0x3730/+0x3738`, `+0x3748/+0x3750`,
  `+0x36B0/+0x36B8`, and `+0x3660/+0x3668` before reading environment
  overrides.
- When `MRW_GOLDEN_INJECT` is non-empty, it builds injection-file paths
  including `prior.bin` and the associated parameter/binary files. If the
  selected range is usable, it calculates the stride at root `+0x36F8`
  and sets root byte `+0x36C8` to 1.
- When `MRW_GOLDEN_DUMP` is non-empty, it sets root byte `+0x36C9` to 1
  and stores the supplied path string at root `+0x36D0`.

Consequently, `+0x36C8` is the golden-injection active flag and
`+0x36C9` is the golden-dump active flag. With neither environment
variable set, `+0x36C8/+0x36C9` remain zero and the injection pointer
range `+0x3700/+0x3708` remains empty. This explains why the
`+0x36C8 == false || +0x3700 == +0x3708` sub-condition is normally
true without requiring an app-specific special case.

The root `+0x8B0` member is a `FILE*` output handle. At the start of
`FUN_1800D5A00`, any existing handle is closed with `fclose` and the field
is cleared. At the end of that function, if the `std::string` at root
`+0x638` has nonzero length (its size is checked at `+0x648`), the
string's data is passed to `fopen(path, "wb")` and the returned handle is
stored at `+0x8B0`. Thus the FFT predicate's `+0x8B0 == null` condition
means this optional per-render file output is not active.

The blank root is allocated zero-filled before `FUN_1800BCA40`, which
initializes the `+0x638` string as empty. The whole-module operand scan for
`+0x638/+0x640/+0x648/+0x64c` found no independent writer for this
render-root string: after base correlation, the only root-owned operations
are initialization in `FUN_1800BCA40`, string copy in
`FUN_1800CDBB0`, and read/open in `FUN_1800D5A00`. Apparent stores in
`FUN_18009C9E0`, `FUN_18009B7B0`, `FUN_180035B70`, and
`FUN_180059C90` use different frame/DSP object bases and are not setters
for the render-root string.

The recovered high-level AI Megpoid setup creates a blank root, populates
the selected VTB2 options, and refreshes it through `FUN_1800D5A00`; no
path setter is called in that chain. Consequently the path remains empty,
and `FUN_1800D5A00` does not open `+0x8B0`. A copied render root can
preserve a non-empty path from its source, so this conclusion is for the
normal newly initialized AI Megpoid path, not every possible host-created
or externally configured render root.

### Default AI Megpoid gate result

For the supplied AI Megpoid V7 model, the model-owned terms evaluate true:
`+0x3400=4`, `+0x8B9=false`, and `+0x8BB=false`. In the ordinary
initialization path described above, `+0x8B0=null`. When neither
`MRW_GOLDEN_INJECT` nor `MRW_GOLDEN_DUMP` is set,
`+0x36C8=false`, `+0x36C9=false`, and the injection range is empty.
Therefore the complete native predicate selects the no-FFT branch for
the excitation transform. The excitation hop is still generated and
copied to provider `+0xB8`; only the excitation window/FFT stage is skipped.

This is a static default-path conclusion. A non-empty root output path,
golden-dump mode, or a non-empty golden-injection range changes the gate
and must be represented explicitly rather than silently treated as the
default.

These are diagnostic/golden-data controls, not the model's learned
voice parameters. The remaining unresolved part of the skip predicate is
the actual AI Megpoid values behind model properties for root `+0x3400`,
`+0x8B9`, and `+0x8BB`.

The exact hashed VTB2 property keys are now recovered from the three
key-helper decompilations:

| Render-root field | Key helper | VTB2 property key | Missing-property default |
|---|---|---|---:|
| `+0x3400` | `FUN_1800E2070` | `f4e011d914c8e2b43b6001d3b1b25d61` | integer 0 |
| `+0x8B9` | `FUN_1800E23F0` | `cbd2fdc974d29ff082731867aaf987ef` | false |
| `+0x8BB` | `FUN_1800E6670` | `c66fd316423b92858a57f3d97e637544` | false |

These keys are direct properties of the nested runtime-options object
selected by `FUN_1800CED10`. Its complete VTB2 path is
`$/5be3f5d6495f68286523e230e2d0d9a4/154c806ba4d274fad9c7484acdc1779e/a4ba655a061e6151f80574e6088492a0`.
The Android package exposes this node as `runtimeOptionsTree`, and
`S5MegpoidNativeFftGateModelOptions` parses these three fields from that
object. The corrected archive inspection of the supplied AI Megpoid V7
`AI_Megpoid.vtb2` reports:

| Render-root field | Actual AI Megpoid value |
|---|---:|
| `+0x3400` | `4` |
| `+0x8B9` | `false` |
| `+0x8BB` | `false` |

Therefore the model-only part of the native skip predicate
(`+0x3400 >= 2 && !+0x8B9 && !+0x8BB`) is **true** for this voicebank.
This is not yet a complete skip decision: root `+0x8B0` must be null and
the mutable golden-injection/dump state must also satisfy its separate
predicate. Android currently parses the model-owned portion only and does
not suppress the FFT based on this partial result.

Evidence: `FUN_1800CED10` decompilation stores the integer/boolean model
properties; `FUN_1800BCA40` zero-initializes the root pointer/flag fields;
`FUN_1800D5A00` applies the `FILE*` cleanup; and the instruction scan
shows `FUN_1800CD0F0` as the writer of `+0x36C8/+0x36C9/+0x3700/+0x3708`.
Static analysis only; no target function was executed.
### Android port status: model gate plus default runtime state

VEA now represents the complete predicate with
`S5MegpoidNativeFftGateModelOptions` and `S5MegpoidNativeFftGateState`.
`S5VoicebankModelPackage` reads the model-owned options from its selected
`runtimeOptionsTree`. `PreparedMegpoidRuntime` supplies the normal Megpoid
runtime state (no root output handle, golden dump disabled, no active
golden-injection range) to the native excitation session.

`S5MegpoidForwardExcitationSession.processNativeProviderFrame()` now
matches the two native branches:

- FFT gate false: generate the hop, append history, apply the frame window,
  advance the read cursor, and return the one-sided excitation spectrum;
- FFT gate true: generate the same hop, append history, advance the read
  cursor, and return before windowing/FFT. The provider hop is still
  available as `providerExcitationSamples`; `interleavedSpectrum` is null.

The spectrum-only helper `processNativeFrame()` rejects a frame whose
native gate selects the no-FFT branch, instead of returning an invented
zero spectrum. The lower-level `processFrame(...)` remains an explicit
always-FFT analysis path.

Unit tests cover the full gate predicate, file-output/golden-mode overrides,
and equivalence of generated provider samples, history and cursors between
the skip and non-skip branches. This does not implement the separate neural
forward pass or final spectrum/PCM renderer.

## Per-state phase-transform object construction and dispatch — 2026-12-19

The render-root phase-transform object used by `FUN_1800c7ad0` is now
traced to its actual creator. During render-root setup,
`FUN_1800d5a00` calls the exported-wrapper target
`FUN_1801292f0`; this wrapper allocates a 0xB8-byte concrete state and
forwards the twelve constructor parameters to `FUN_180128ee0`.
The pointer-wrapper destructor `FUN_180129a80` calls
`FUN_180129910` on the concrete state before the wrapper releases it.

The Windows x64 call setup at `FUN_1800d7e82` and
`FUN_1800d8104` establishes the following constructor argument map.
Argument 1 is the out-pointer wrapper and is not part of the concrete state
configuration:

| `FUN_1801292f0` argument | Source in `FUN_1800d5a00` | Source render-root byte offset | Current interpretation |
|---:|---|---:|---|
| 2 | `root[3]` | `+0x0C` | sample/output frame length |
| 3 | `root[1]` | `+0x04` | native geometry value |
| 4 | `root[1]` | `+0x04` | the same geometry value, passed a second time |
| 5 | `float(root[4])` | `+0x10` | preserved native float scalar |
| 6 | `root[0x187]` | `+0x61C` | frame-window core length |
| 7 | `(byte)root[0x188]` | `+0x620` | alternating complex-bin sign flag |
| 8 | `root[0xD06]` | `+0x3418` | frame-window shape mode |
| 9 | `root[0xD00]` in multi-state mode, otherwise zero | `+0x3400` | state count |
| 10 | next state index (wraps to zero), otherwise zero | local loop state | per-state selector/index |
| 11 | `(float)*(double *)(root + 0x3560)` | `+0x3560` | an independent double converted to float; semantic name unresolved |
| 12 | `root[0xD5A]` | `+0x3568` | an independent int32; semantic name unresolved |

The single-state call at `0x1800d7e82` explicitly zeroes arguments 9
and 10. In multi-state mode, the loop sets argument 9 to the number of
states and argument 10 to the cyclic next-state index. The transform state
pointers are stored in the render-root vector `+0x3420..+0x3428`;
each output descriptor is 0x18 bytes and the descriptor vector is rooted
at `+0x3438`. The single-state path stores its object pointer at
`+0x3328` and creates the associated output descriptor at `+0x3330`.

The root constructor `FUN_1800bca40` zero-initializes these state/vector
pointers and initializes `+0x36C8` to zero. The render-state refresh and
copy paths `FUN_1800d5a00`, `FUN_1800becd0`, `FUN_1800c47a0`, and
`FUN_1800d8940` create, replace, copy or destroy these resources.
`FUN_1800c7ad0` invokes the per-state scalar or batch phase transform
using the object and output regions. Thus this transform is part of the
active render-state forward path, not a detached diagnostic object.

**Still unresolved:** the meanings of constructor arguments 11 and 12,
the full field layout written by `FUN_180128ee0`, the exact role of its
0xB8-byte allocation members, and whether all transform-state configurations
can be reconstructed from the current VTB2 package alone. The follow-up
Ghidra trace now includes `FUN_180128ee0` and `FUN_180129910`; until
that report is inspected, the Android implementation must retain these
fields explicitly rather than assigning guessed names or defaulting them.


### Concrete `FUN_180128ee0` state fields recovered — 2026-12-19

The follow-up decompilation of `FUN_180128ee0` now establishes the
0xB8-byte object's state layout up to its embedded FFT executor boundary.
Offsets below are byte offsets from the concrete state pointer (not the
one-qword wrapper returned by `FUN_1801292f0`).

| State offset | Native initialization/use | Android interpretation |
|---:|---|---|
| `+0x00` | constructor argument 2 | frame hop/sample count |
| `+0x04` | constructor argument 3 | window geometry |
| `+0x08` | constructor argument 4 | FFT size |
| `+0x0C` | `(int)constructor argument 5` | frequency-geometry scalar for interpolation |
| `+0x10` | `ceil(windowGeometry / frameSampleCount) + 1` | phase-history lag block count |
| `+0x14` | `(fftSize - frameSampleCount) / 2` | centered history-window left padding |
| `+0x18` | `fftSize / 2` | half-spectrum size |
| `+0x20` | vector built by `FUN_18012a9a0` | frame-window coefficients |
| `+0x38` | `FUN_18004e580(..., fftSize, fftSize)` | embedded FFT executor/plan object |
| `+0x40` | passed as the output/work argument to `FUN_180040630` | FFT working/output descriptor; exact internal ownership pending |
| `+0x48` | separately aligned allocation, released by destructor | FFT-owned aligned storage; semantic subrole pending |
| `+0x58` | ring vector allocated with `mask + 1` float elements | raw phase history |
| `+0x70` | mask from the native OR-shift expansion | phase-history ring mask |
| `+0x78` | initialized to zero, advanced per frame | 64-bit logical sample cursor |
| `+0x80` | constructor argument 7 | odd complex-bin sign inversion flag |
| `+0x84` | constructor argument 9 | interpolation shape count |
| `+0x88` | constructor argument 10, falling back to argument 9 when below one | interpolation offset |
| `+0x8C` | zero, set when recursive mode is configured | recursive interpolation selector |
| `+0x90` | recursive coefficient A (Double) | recursive interpolation coefficient A |
| `+0x98` | recursive coefficient B (Double) | recursive interpolation coefficient B |
| `+0xA0` | optional vector allocated to `windowGeometry` floats | recursive raw-kernel buffer |

The exact phase-history ring mask seed is
`(lagBlocks + 1) * frameSampleCount + leftPadding + fftSize + frameSampleCount - 1`,
where `lagBlocks = ceil(windowGeometry / frameSampleCount) + 1`.
The native code spreads the highest set bit through the unsigned word with
OR-shifts by 1, 2, 4, 8 and 16. The ring capacity is then `mask + 1`.
The Android `S5MegpoidNativePhaseTransformStateConfiguration` now ports
this equation and the same bit expansion. Its 1024-point / 320-sample
geometry yields lagBlocks 5, leftPadding 352, and mask 4095. The additional
1024/512 test crosses the rounding boundary and also yields mask 4095.

The frame window is created with
`S5MegpoidFrameWindowBuilder.build(windowGeometry, windowCoreLength, windowShapeMode)`,
matching `FUN_18012a9a0(state + 0x20, argument 3, argument 6, argument 8)`.
The existing Android builder therefore supplies the concrete frame-window
values to the new state-configuration object; it does not allocate the
native vector descriptor or FFT executor.

For the recursive branch, a positive argument 11 requires argument 12 to
equal 1 or native raises `E101B`. The constructor computes:
`t = tan(argument11 * pi / argument5)`,
`A = 1 / (1/t + 1)`,
and `B = -((1 - 1/t) / (1/t + 1))`.
When argument 11 is not positive, the recursive flag and both coefficients
remain zero. The Android config preserves that distinction and exposes the
exact A/B values to the already ported recursive interpolation kernel.

The batched path passes the state count as argument 9 and the cyclic next
state index as argument 10. Native only replaces argument 10 with argument
9 when the index is below one; otherwise the index is preserved. The
effective interpolation offset is therefore the next-state index for
indices 1..N-1, and N for the wrap-to-zero case. The Kotlin builder now
models this fallback exactly rather than using `max(stateCount, index)`.

**Remaining execution boundary:** `FUN_18004e580` constructs the embedded
FFT plan/executor at state `+0x38`, and `FUN_18002ace0` destroys it.
Their implementations are now included in the next focused Ghidra run.
Until that report is inspected, the Android config describes the plan size
but does not claim to allocate the same native plan object or reproduce its
workspace ownership.
