# S5API VSM frame post-processing trace

Date: 2026-11-28

## Scope

This note records a static trace of the generic S5API/VSM frame post-processing
functions `FUN_180076080` and `FUN_180077520`. The observations come from
Ghidra decompilation of the supplied S5API module and are not runtime audio
measurements. These functions must not be confused with the AI Megpoid VTB2
four-part spectral head at `FUN_1800c7ad0`; no direct mapping between their
operator objects and the nine named `VOCALOID7.vtmg` tensors has been proven.

## Call boundary

Two distinct call contexts were recovered:

- `FUN_18003ab70` calls `FUN_180076080` while building the S5API timed
  phone/event feature path.
- `FUN_18003e920` first runs two `FUN_18007a0a0` projections, adding their
  residual vectors and applying tanh after each. It then appends the supplied
  frame feature tail, applies the caller scale, and calls
  `FUN_180076080` with the state at `param_1 + 0x1c`. When its optional final
  output pointer is non-null, it follows with `FUN_180077520`.

The latter wrapper is therefore a concrete producer/consumer boundary for the
stateful frame graph; it is not simply another spelling of the VTB2
post-residual output head.

## FUN_180076080: stateful feature preparation

The static body shows this sequence:

1. Copy the incoming feature vector into the first circular buffer described
   by the workspace at `param_2`, then advance that ring's write cursor.
2. Run the `param_1[4]` operators referenced through `param_1 + 0x1c`.
   Each is called through vtable slot `+0x30`, receiving the state/config
   block at `param_1 + 0x46`, a delayed source position in the first ring,
   the configured feature widths and a scratch output buffer.
3. When `param_1[0x1f]` is nonzero, add the configured residual vector from
   `param_1 + 0x22`. Append the resulting vector to the next circular
   buffer descriptor at `param_2 + 8`.
4. Copy the supplied frame/control vector into a temporary buffer. When the
   frame selector argument is negative, select the indexed history frame
   directly from the state buffer at `param_1 + 0x14`. Otherwise, blend the
   two selected history frames using the interpolation weight clamped to
   `[0,1]`.
5. If the flag at `param_1[0xc]` is set, run the optional operator at
   `param_1 + 0x30` through vtable slot `+0x28`.
6. Iterate `param_1[2]` stage descriptors. Each descriptor has a 0x38-byte
   stride and contains an operator list, an optional residual, additional
   side-input/skip references, and a terminal operator. The inner operators
   use vtable slot `+0x30`; the terminal operator is dispatched through
   `+0x28` or `+0x30` according to the native mode field.
7. Intermediate results are copied into additional workspace history rings.
   The body also applies branch-selected vector transforms and writes the
   final prepared frame state.

Important state fields visible in the decompilation include:

| State | Native location / evidence |
|---|---|
| Initial operator list | pointer at `param_1 + 0x1c`, count `param_1[4]` |
| Stage descriptor list | pointer at `param_1 + 0x24`, count `param_1[2]`, stride 0x38 |
| Optional pre-stage operator | pointer at `param_1 + 0x30`, enabled by `param_1[0xc]` |
| History/config block | `param_1 + 0x14`, `param_1 + 0x46` |
| Workspace ring descriptors | `param_2`, `param_2 + 8`, and later ring slots |

The exact byte/element semantics of every descriptor member are not fully
recovered. These offsets are retained as observations, not renamed into
unverified semantic field names.

## Partially recovered 0x38-byte stage-record layout

A closer read of the stage loop in `FUN_180076080` narrows several record
members beyond the earlier generic description. The offsets below are relative
to one stage-record base; they are not offsets from the outer state object.

| Record byte offset | Observed use in `FUN_180076080` | Confidence / boundary |
|---:|---|---|
| `+0x00` | Pointer to the inner operator pointer array. The loop reads `param_1[6]` entries and invokes each through vtable slot `+0x30`. | Directly observed |
| `+0x0c` | Nonzero residual-enable flag. | Directly observed |
| `+0x18` | Pointer to the residual vector added to the stage scratch vector when `+0x0c` is nonzero. | Directly observed |
| `+0x20` | Intermediate operator object, called through vtable slot `+0x30` after residual addition when the selected input width is nonzero. | Directly observed |
| `+0x28` | Pointer to the side-input descriptor array. The loop reads `param_1[8]` entries. | Directly observed |
| `+0x30` | Pointer to an indirection slot yielding the terminal operator object. The terminal call uses vtable `+0x28` in mode 1 and vtable `+0x30` otherwise. | Directly observed; pointer is double-indirected |

The descriptor stride is `0x38` bytes. The low dword at `+0x08` and the
qword at `+0x10` are not assigned meanings from this function and remain
opaque. The flag at `+0x0c` is the only member of the `+0x08` qword that this
path reads.

### Side-input record

The pointer at stage-record `+0x28` addresses an array with `0x18`-byte
records. For each side-input record, the current function reads:

| Side-input byte offset | Observed use | Confidence / boundary |
|---:|---|---|
| `+0x00` | Feature width copied into each row by the frame-state constructor. | Direct constructor store |
| `+0x04` | Number of rows materialized in this side-input matrix. | Direct constructor store |
| `+0x08` | Row stride in float elements, padded up to an 8-float boundary. The selected row is addressed as `rowIndex * rowStride + featureIndex`. | Direct constructor store and runtime read |
| `+0x10` | Base pointer to the float side-input matrix. | Direct constructor store and runtime read |
| `+0x0c` | Not consumed by the constructor or this frame-processing path. | Opaque |

The selected row index comes from the caller-provided integer array at
`param_5`; this trace does not infer what that index means semantically.
Side-input values are accumulated into the stage scratch vector.

The native side-input accumulation is a straight strided-row gather/add. For
each side-input descriptor, the caller-supplied row index selects the row and
the descriptor's +0x08 stride is measured in float elements. The stage scratch
vector determines the consumed feature count; values beyond that width in the
selected source row are not read. Android now provides
`S5ApiFrameSideInputAccumulator.addSelectedRow()` for this arithmetic. It
validates row geometry and all selected values before mutating the destination,
and tests cover non-tight row strides, multiple side inputs, invalid indices,
non-finite values and overflow. The helper accepts Android-owned arrays only;
it does not dereference the x64 data pointer snapshot.

### Stage execution order confirmed by the same loop

For each stage, the function zeroes a scratch vector of `2 * param_1[5]` floats,
runs the delayed-history inner operators from `+0x00`, conditionally adds the
residual vector, runs the `+0x20` intermediate operator, accumulates the
selected side-input rows, applies the native fast-tanh transform, and writes
the intermediate vector to a workspace history ring when the stage is not the
last stage. It then dispatches the terminal object reached through `+0x30`
according to the mode described above.

This is a partial layout, not a complete native structure definition:
unread bytes, allocation ownership, exact operator vtable signatures, and the
construction path for these records remain unresolved. The x64 pointer values
are process addresses in the inspected S5API build and are never portable
Android model data.

### Counts and per-stage selectors live in the enclosing state

The same decompilation keeps the loop counts outside the 0x38-byte record:

| Enclosing-state expression | Observed role |
|---|---|
| `param_1[2]` | Number of 0x38-byte stage records traversed |
| `param_1[5]` | Base channel width; the per-stage scratch allocation is `2 * param_1[5]` float32 values |
| `param_1[6]` | Number of delayed-history inner operators in each stage's `+0x00` operator array |
| `param_1[8]` | Number of side-input descriptors in each stage's `+0x28` array |
| `*(int *)(*(longlong *)(param_1 + 0x26) + stageIndex * 4)` | Per-stage integer selector used as the initial delay offset when reading the history slots for that stage |

These values are not fields inside the 0x38-byte descriptor. The stage
selector is stored in a separate integer array indexed by the stage-loop
index; inner-operator and side-input counts are shared enclosing-state
values. The Android snapshot class therefore intentionally exposes only the
record's pointer/flag fields and does not invent per-record count properties.

The stage scratch buffer is zeroed and processed as
`2 * param_1[5]` floats; the optional stage residual at record `+0x18`
is also added across that full width. This differs from the earlier,
pre-stage residual at outer-state `param_1 + 0x22`, which is added to the
first-chain output across `param_1[5]` floats. Side-input rows accumulate
over the full `2 * param_1[5]` scratch width, using the external row-index
array passed as `param_5`. The Android side-input helper therefore takes the
destination width from the caller's actual scratch array rather than assuming
it from the descriptor.

### Android evidence snapshot

`S5ApiX64FrameStageDescriptorSnapshot` and
`S5ApiX64FrameSideInputDescriptorSnapshot` expose only the offsets above.
They retain pointer values as opaque 64-bit bit patterns, preserve unknown
bytes, require the exact `0x38` / `0x18` record sizes, and never dereference
native addresses. They are evidence/layout helpers, not an execution bridge
and not a claim that S5API's x64 pointers can be copied into an Android
process.

## FUN_180077520: vector projection stack

This function is a separate vector-to-vector stack which consumes the prepared
frame vector from `FUN_180076080`.

1. Select the first projection object for the requested branch index from the
   pointer table at `param_1 + 0xc8`; call its vtable slot `+0x28`.
2. If the first descriptor's bias-enable flag at `+0x0c` is set, add its
   bias vector at `+0x18`.
3. Apply the configured activation:
   - `param_1 + 0xf4 == 1`: `2 / (exp(-2*x) + 1) - 1` (tanh form);
   - otherwise: leaky ReLU with slope 0.01;
   - if `param_1 + 0xfc` is set, cap the leaky-ReLU result at 4.
4. For each remaining hidden projection (count = first-stage count minus one),
   call the branch-indexed operator, add its optional bias, and apply the same
   hidden activation.
5. Run the branch-indexed final projection from `param_1 + 0xd0`, add the
   optional final bias when enabled, and apply tanh only when
   `param_1 + 0xf8 == 1`.
6. Copy the resulting output vector into the caller's final output buffer.


### BlockMatrix virtual dispatch and native tile extents

The focused constructor scan found two unnamed read-only pointer tables
referenced at `0x18001e5a3` and `0x18001e5aa` inside
`FUN_18001e360`. Their +0x30 entries resolve to
`FUN_180072870` and `FUN_1800723b0`, respectively. Both are blockwise
dispatch wrappers rather than standalone dense-dot kernels: the wrapper
iterates 96-element extents and routes the trailing extent through specialized
child-object virtual methods for widths 32, 64 or 96.

Android now represents the verified extent schedule with
`S5ApiBlockMatrixNativeDispatch.plan()`. It emits consecutive 96-wide
main-loop extents followed by a 32- or 64-wide tail when present; a standalone
or final 96-wide extent is also represented. The planner deliberately does
not compute input/weight/output pointer offsets or claim GEMM semantics. The
child vtable methods invoked by these wrappers still determine the true
operator arithmetic and buffer ABI, so the existing stage executor continues
to accept an injected operator until those methods are recovered.

## Native delayed-frame ring contract and Android port

The history descriptors used by `FUN_180076080` share a compact ring
contract. The write path uses element count, per-slot stride, a monotonic
cursor, a power-of-two slot mask and a data pointer. Immediately after
appending a frame, the initial operator loop reads:

```text
slot = (writeCursor - operatorIndex - 1) & slotMask
source = ringData + slot * slotStride
```

The nested stage operator lists read the following workspace ring using the
per-stage integer delay step stored in the enclosing state at
`param_1 + 0x26`:

```text
slot = (writeCursor - operatorIndex * stageDelayStep - 1) & slotMask
source = ringData + slot * slotStride
```

The first operator in either list sees the frame just written. For a nested
stage, operator index one may skip multiple history slots; the selector is a
32-bit integer stored outside the 0x38-byte stage record. The native allocator
uses it to size the history ring, so a valid ring requires a non-negative
delay step; zero is valid and yields a one-slot ring. Android validates that
constraint before allocating. Zero-filled slots supply startup history until
older frames have been written.

`S5ApiFrameHistoryRing` now ports this generic buffer behavior. Its
`elementCount`, `slotStride`, and power-of-two `historySlots` explicitly
represent the native descriptor rather than guessing dimensions from a
Megpoid VTB2 tensor. The tests cover delayed reads, zero-filled startup,
wraparound, oldest-to-newest snapshots, per-slot padding and reset.

The separate parameter-owned frame history at `param_1 + 0x14` follows a
different rule. When `param_8 < 0`, native code copies the physical history
frame selected by `param_7`. Otherwise it blends frame `param_7` with frame
`int(param_8)`, using `param_9` clamped to `[0,1]`. Android now exposes
this as `S5ApiFrameHistoryInterpolator`, with separate direct-selection and
blended-selection paths and tests for both endpoints and clamping.

Neither helper invokes the native operator objects or runs the nested
0x38-byte stage descriptors. Those remain separate stateful parts of
`FUN_180076080`.



### Native history workspace geometry — constructor trace

The allocator `FUN_18005cba0` consumes the frame state constructed by
`FUN_180060270`. Its inputs establish the workspace layout:

- The first ring uses input width `FUN_18004d660()`, stride
  `alignUp(width, 8)`, and capacity `nextPowerOfTwo(initialOperatorCount)`,
  where `initialOperatorCount = state[4]`.
- One subsequent ring is allocated per nested stage. Each uses element width
  `state[5]`, stride `alignUp(state[5], 8), and delay step from the
  external integer array at `state + 0x26`.
- For each stage ring, the maximum requested history age is
  `(state[6] - 1) * delayStep`; capacity is
  `nextPowerOfTwo(maximumAge + 1)`. When the maximum age is zero, the native
  ring has exactly one slot (mask 0), not two.
- The stage count is `state[2]`; the 0x38-byte stage-record array starts at
  `state + 0x24`. The delay selector array is allocated separately.

The same stage loop establishes the history flow. Before the nested loop, the
pre-stage residual output is appended to stage ring 0. Stage `i` reads ring
`i`; after scratch activation, if it is not the final stage, the first `C`
floats of its `2*C` activated scratch vector are appended to ring `i+1`.
The terminal operator still receives the complete scratch vector. In the
combined Android workspace, these are indices `i+1` and `i+2` because
ring zero is the separate initial input history. The final stage has no next
history ring. `appendInitialStageInput()` and
`S5ApiFrameStageScratchExecutor.executeAndAdvanceHistory()` now implement
these transfers.

Android now exposes `S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState()`
to convert those explicit constructor values into an ordered list of ring
specifications. Ring 0 is the initial input history; ring `stageIndex + 1`
is the history used by that nested stage's inner operator list. The builder
never reads native pointers or guesses the model's input width.

### Numeric side-input row materialization

The constructor trace also identifies `FUN_1800656e0` as a second numeric
side-input path. For property type 4, it reads a two-dimensional numeric
array with explicit row and feature counts, casts each double to float32,
and writes each row using `alignUp(featureWidth, 8)` as its stride. This
agrees with the side-input descriptor fields at +0x00/+0x04/+0x08/+0x10.
Android's `S5ApiFrameStageSideInput.fromCompactNumericRows()` now mirrors
that layout for already-decoded compact row-major input. Its `DoubleArray`
overload also reproduces the native double-to-float32 conversion before
padding. It pads each row to an eight-float boundary, selects the requested
row, and retains the full padded backing store. The separate property-type-3 path maps encoded
labels through the state callback at +0x208 and is not treated as numeric
copying by this helper.

### Per-frame side-input row indices — Android implementation

The side-input descriptor stores matrix geometry and backing storage, but
not the selected row. Native `FUN_180076080` receives the row-index array
through its separate `param_5` argument for each frame call. Android now
mirrors that lifetime: `S5ApiFrameStageSideInput` owns only feature width,
row count, stride and matrix values; `execute()` takes one row index per
side-input descriptor in `sideInputRowIndices`. The ordered stage executor
takes one such array per stage in `sideInputRowIndicesByStage`. Consecutive
frame tests reuse the same matrix while selecting different rows, and missing
or out-of-range row selectors are rejected before persistent ring state is
mutated.

### Per-stage scratch executor — Android implementation

The completed caller trace confirmed that nested stage operators do not use the
unit-step delay rule of the first operator list. Their enclosing-state selector
is loaded from the integer array at `param_1 + 0x26`, and operator index `i`
reads delay age `i * stageDelayStep`. The history ring/workspace now exposes
`readDelayedWithStep()` and atomic `appendAndReadDelayedWithStep()` while
preserving the old unit-step APIs for the initial list.

Android also adds `S5ApiFrameStageScratchExecutor` for the recovered portion
of one 0x38-byte stage:
- allocate a zeroed scratch vector of `2 * channels`;
- call each injected inner operator in list order with its stepped history row
  and the shared scratch vector;
- add the optional full-width residual at record `+0x18`;
- invoke the optional `+0x20` operator only when its input vector is non-empty;
- accumulate each externally selected, strided side-input row;
- apply `S5ApiFrameMath.nativeStageActivation()` to the first C values and preserve the trailing C values unchanged.

The operator callbacks remain injected because the native vtable object
construction, signatures, and VTB2/VTMG parameter mapping have not been
recovered. The single-stage `execute()` method stops before the mode-dependent
terminal operator at `+0x30`. Its `executeAndAdvanceHistory()` companion
performs the verified non-final history-ring write.

### Native BlockMatrix16/32 storage and setter dispatch

The focused vtable scan recovers two constructor-installed block-matrix
tables. Their storage width and setters distinguish the classes:

| Class | Vtable | +0x10 initialize | +0x18 setter | +0x20 setter | +0x28 operation | +0x30 operation |
|---|---:|---|---|---|---|---|
| BlockMatrix32 | `0x18019c1d8` | `FUN_18004f220` | mapped float32 `FUN_180078930` | direct float32 `FUN_1800788e0` | `FUN_180071f90` | `FUN_180072870` |
| BlockMatrix16 | `0x18019c218` | `FUN_18004f0a0` | direct 16-bit `FUN_1800787d0` | mapped 16-bit `FUN_180078750` | `FUN_180071ac0` | `FUN_1800723b0` |

The initialization methods share the same blocked row geometry. They store
row count at object +0x08, column count at +0x0c, block count at +0x10,
last-block base row at +0x14, final block width at +0x18, and backing
storage at +0x20. Rows are grouped in blocks of 96. A partial tail is padded
to 32 rows for 1..32 remaining rows, 64 for 33..64, and 96 for 65..95.
An exact multiple of 96 uses a full 96-row final block.

The native element offset for row r and column c is:

```text
blockIndex = r / 96
rowWithinBlock = r % 96
blockWidth = (blockIndex == lastBlock) ? lastBlockWidth : 96
elementOffset = blockIndex * columnCount * 96
              + rowWithinBlock + c * blockWidth
```

The 32-bit initializer allocates float32 storage; its direct setter writes
four bytes. The 16-bit initializer allocates two-byte storage; its direct
setter writes a raw 16-bit value and the mapped setter obtains that value
through the render-context callback at +0xe8. The BlockMatrix32 mapped setter
uses a separate callback at +0xf0. The actual conversion policy of those
callbacks remains external, so Android exposes them as injected mappers and
does not assume that +0xe8 is IEEE binary16 rounding.

Android now provides `S5ApiBlockMatrixLayout`,
`S5ApiBlockMatrix32`, and `S5ApiBlockMatrix16`. They mirror the exact
96-row tiling and storage offset, allow direct or callback-mapped values,
and preserve native block-ordered backing storage.

The native matrix methods at vtable +0x28 and +0x30 have now also been
recovered as block dispatchers. For both storage widths they pass each
complete 96-row matrix block to one context function pointer, then select a
dedicated 32-row or 64-row tail function pointer (or reuse the 96-row
function for a full-size tail). The pointer arithmetic is:
`weightOffset = blockIndex * columnCount * 96` elements and
`outputOffset = blockIndex * 96` float elements. The input vector and
column-count argument are shared across all blocks.
The output pointer must have capacity for the padded row extent
(`lastBlockBaseRow + lastBlockWidth`), not merely the logical row count:
the final specialized kernel writes its full 32-, 64- or 96-row tile.

Android now exposes these exact dispatch boundaries via
`S5ApiBlockMatrix32KernelContext` / `S5ApiBlockMatrix16KernelContext`.
The contexts keep the two native virtual slots separate and select the
full-block or tail kernel by the verified row count. The kernels remain
injected because their context-specific function pointers are initialized by
`FUN_18004f2d0); that initializer and the actual SIMD/scalar kernel math are
the next analysis target. The dispatcher does not claim native numeric parity.

### Type-4 numeric property loading — FUN_18001e360

A separate native loader branch accepts a type-4 property whose values are
stored as doubles. It reads three dimensions from its arguments:
`param_6` is the row count, `param_5` is the column count and `param_7`
is the number of BlockMatrix objects in the bank. It allocates
`param_7` matrices and calls each vtable +0x10 initializer with
(rowCount=param_6, columnCount=param_5).

The write loop visits rows, then columns, then source matrix values. The
flattened source index is:

```text
sourceOffset = ((row * param_5) + column) * param_7 + sourceMatrixIndex
```

For each row/column cell, however, the destination BlockMatrix pointer
walks from `param_7 - 1` down to zero. Thus source matrix index zero is
written into destination matrix `param_7 - 1`, and the bank order is
reversed. Each double is cast to float32 before dispatch through the
matrix vtable +0x20 setter. BlockMatrix32 writes the float directly;
BlockMatrix16 passes the float through the render-context +0xe8 conversion
callback before storing the 16-bit value.

Android now provides `S5ApiBlockMatrixBank` with two evidence-backed
factories:
- `fromNativeDoublePropertyFloat32()` reproduces the double-to-float32
  conversion, [row][column][matrix] source order and reverse destination-bank
  mapping for BlockMatrix32.
- `fromNativeDoublePropertyFloat16()` performs the same traversal while
  requiring the caller to inject the context-specific float-to-16-bit
  conversion callback for BlockMatrix16.

The generic loader supports the recovered type-4 numeric property contract.
It does not imply that any particular VTB2/VTMG property key uses this branch,
nor does it resolve the remaining model key-to-stage descriptor mapping.
### Type-3 packed numeric properties — FUN_18001e360

The type-3 branch is a different source representation from type 4. The
four-byte format tags in S5API.dll read-only data are exactly `*F32`
(`0x2a 0x46 0x33 0x32`) and `*F16`
(`0x2a 0x46 0x31 0x36`). The bytes after the tag are packed values in
the same `[row][column][matrixIndex]` order and are written to destination
matrix pointers in reverse bank order.

- `*F32`: reads one raw float32 value per element and calls BlockMatrix
  vtable +0x20. If the active render context creates BlockMatrix32, this is
  a direct float32 write. If it creates BlockMatrix16, the +0x20 method routes
  through the context's float-to-16 conversion callback.
- `*F16`: reads one raw 16-bit value per element and calls vtable +0x18.
  The observed matching direct-storage path is BlockMatrix16, which writes
  the raw short bits. Android rejects an *F16-to-BlockMatrix32 combination
  rather than reinterpret raw half bits as a float or invent a conversion.

The two data tags are distinct from the destination storage precision flag at
render-context +0x220. The factory `FUN_180073c20` applies the same
`(flag & 0xfffffffd) == 0` selection as the type-4 path: it constructs
BlockMatrix16 when true and BlockMatrix32 otherwise. `FUN_180073cb0`
allocates the pointer bank.

Android now provides
`S5ApiBlockMatrixBank.fromNativeType3PackedProperty()` for these tagged
byte payloads. It validates the tag, exact payload size, dimensions and the
supported source/destination precision combination. It retains the reverse
bank mapping and requires the context conversion callback for *F32-to-16
writes. Tests cover both tags, reverse order, callback conversion and rejected
format combinations.

The tags prove the type-3 storage format, not which Megpoid VTB2/VTMG key
uses it. No singer tensor has been connected to this loader solely from its
tag or element count.


### CPU-selected DSP context — FUN_18004f2d0

The frame-state constructor calls `FUN_18004f2d0(state + 0x118)` before
using its BlockMatrix operators. The function reads CPUID leaf 0 and leaf 1,
conditionally reads leaf 7, calls `FUN_18003cbe0`, writes a profile tag at
context +0x108, and populates function-pointer slots. The recovered profile
tags are 0, 1 and 3. Their selection predicates include the leaf-7 EBX bit 5,
leaf-1 returned-word bits 12/29, the leaf-1 returned-word bit 26, and the
result of `FUN_18003cbe0`. These are recorded as literal predicates; this
trace does not equate them to an Android CPU feature profile.

The pointers used by the BlockMatrix wrappers map to these context slots:

| BlockMatrix method | Context slot | Tail/function role |
|---|---:|---|
| 32-bit `+0x30` | `+0x08` | 32-row tail |
| 32-bit `+0x30` | `+0x20` | 64-row tail |
| 32-bit `+0x30` | `+0x28` | full 96-row block and 96-row final block |
| 32-bit `+0x28` | `+0xa0` | 32-row tail |
| 32-bit `+0x28` | `+0xa8` | 64-row tail |
| 32-bit `+0x28` | `+0xb0` | full 96-row block and 96-row final block |
| 16-bit `+0x30` | `+0x38` | 32-row tail |
| 16-bit `+0x30` | `+0x68` | 64-row tail |
| 16-bit `+0x30` | `+0x70` | full 96-row block and 96-row final block |
| 16-bit `+0x28` | `+0xb8` | 32-row tail |
| 16-bit `+0x28` | `+0xc0` | 64-row tail |
| 16-bit `+0x28` | `+0xc8` | full 96-row block and 96-row final block |

The context initializer's actual function assignments are:

| BlockMatrix method | Context slot | Profile 0 | Profile 3 | Profile 1 |
|---|---:|---|---|---|
| 32-bit `+0x30`, 32 rows | `+0x08` | `FUN_1800a65f0` | `FUN_180072b50` | `FUN_1800a4c80` |
| 32-bit `+0x30`, 64 rows | `+0x20` | `FUN_1800a6c70` | `FUN_180072b70` | `FUN_1800a4fe0` |
| 32-bit `+0x30`, 96 rows | `+0x28` | `FUN_1800a7790` | `FUN_180072b90` | `FUN_1800a52e0` |
| 32-bit `+0x28`, 32 rows | `+0xa0` | `FUN_1800a7e60` | `FUN_1800735e0` | `FUN_1800a5370` |
| 32-bit `+0x28`, 64 rows | `+0xa8` | `FUN_1800a81c0` | `FUN_180073600` | `FUN_1800a5650` |
| 32-bit `+0x28`, 96 rows | `+0xb0` | `FUN_1800a87d0` | `FUN_180073620` | `FUN_1800a56c0` |
| 16-bit `+0x30`, 32 rows | `+0x38` | `FUN_1800a6790` | not assigned here | not assigned here |
| 16-bit `+0x30`, 64 rows | `+0x68` | `FUN_1800a6f90` | not assigned here | not assigned here |
| 16-bit `+0x30`, 96 rows | `+0x70` | `FUN_1800a7c60` | not assigned here | not assigned here |
| 16-bit `+0x28`, 32 rows | `+0xb8` | `FUN_1800a7ff0` | not assigned here | zero |
| 16-bit `+0x28`, 64 rows | `+0xc0` | `FUN_1800a84d0` | not assigned here | zero |
| 16-bit `+0x28`, 96 rows | `+0xc8` | `FUN_1800a8c70` | not assigned here | zero |

“Not assigned here” means only that this initializer branch does not write
that slot; it does not prove the method is never called through another
constructor or context. The native BlockMatrix16 mapped-float setter also
uses context +0xe8, which this initializer sets to a code label only in
profile 0 and leaves null in profiles 1 and 3. The float32 mapped setter uses
context +0xf0, which is populated in all three branches by profile-specific
code pointers.

This establishes why one hard-coded CPU dispatch table would be incorrect.
Android uses injected `S5ApiBlockMatrix32KernelContext` and
`S5ApiBlockMatrix16KernelContext` instances; the caller must provide kernels
valid for its own process/ABI. The x64 function addresses above are analysis
identifiers only and must never be called from the Android process.

The focused decompilation of `FUN_1800a65f0` (BlockMatrix32 +0x30,
32-row kernel) shows a strided matrix-vector product. For output row r,
the weight at `weightOffset + feature * outputRows + r` multiplies
`input[feature]`. The running accumulator is initialized from the existing
output row. The +0x28 counterpart `FUN_1800a7e60` uses the same layout but
starts its accumulator at zero. The 64/96 variants have the same operation
with different output-row widths.

The BlockMatrix16 +0x30 kernel `FUN_1800a6790` uses F16C
`vcvtph2ps` on the weight vectors before applying the same accumulation.
Its +0x28 counterpart `FUN_1800a7ff0` starts from zero. This confirms IEEE
binary16-to-binary32 conversion on the read path. It does not yet prove the
separate float-to-half encoding callback used by the mapped setter.

Android now provides `S5ApiBlockMatrixPortableKernels`:
- `float32Context()` supplies portable scalar kernels for vtable +0x28
  (overwrite) and +0x30 (accumulate).
- `float16Context()` supplies the same two semantics after IEEE binary16
  decoding.
- `S5ApiIeee754Half.toFloat()` handles normal, subnormal, signed-zero,
  infinity and NaN bit patterns.

The implementation uses the native feature-major-within-block offset and
output row order. It is a mathematical scalar reference/fallback, not a
bit-exact AVX2/SSE port; floating-point reduction order and FMA behavior can
differ. Android can now execute the verified matrix-vector operation without
borrowing the PC's CPUID profile or x64 function pointers.

`S5ApiFrameBlockMatrix32VectorOperator` and
`S5ApiFrameBlockMatrix16VectorOperator` adapt these storage/dispatch objects
to the voicebank-neutral `S5ApiFrameVectorOperator` interface. They allocate
the padded native output extent, invoke the selected +0x28/+0x30 operation,
and return only the logical output rows. Thus they can be used by the existing
projection stack when actual BlockMatrix weights and dimensions are supplied.
No VTMG named-layer or frame-stage descriptor is auto-bound by these
adapters; the constructor/loader mapping remains a distinct task.

The actual math inside the selected target functions (including the full
96-row and 32/64-row specializations) is now the next focused comparison.
No multiplication/accumulation parity is claimed merely from this pointer
assignment trace.

### Ordered stage-chain execution

`S5ApiFrameStageSequenceExecutor` accepts the prepared C-wide frame written
to the first nested-stage history ring after the initial input-ring and
operator path. It validates every stage plan before changing persistent
workspace state, then executes the nested scratch stages in order. Each
non-final stage writes the activated first-C values to the following stage
ring. The final result retains the full 2*C scratch vector, including the
linear trailing C values consumed by its terminal operator.

The sequence executor does not reset the workspace between frames; its owner
resets it at utterance boundaries. It still stops before the per-stage +0x30
terminal-object dispatch. In native mode 1 that object is invoked through
vtable +0x28 and the routine copies its separate output ring. In other modes
it is invoked through vtable +0x30 with the activated scratch vector,
frame-width scalar, stage delay selector and output-history descriptor.
Those object-specific signatures and output rings remain separate work.

### BlockMatrix adapters for stateful frame stages

`S5ApiFrameBlockMatrix32VectorOperator` and
`S5ApiFrameBlockMatrix16VectorOperator` can now be wrapped as
`S5ApiFrameStageInnerOperator` or
`S5ApiFrameStageIntermediateOperator` by
`S5ApiFrameBlockMatrixStageAdapters`. The adapter requires output width to
equal the complete 2*C scratch vector and adds the projected output into that
scratch. It uses the injected BlockMatrix vtable +0x30 path already recovered
for inner/intermediate operations. This makes the CPU matrix-vector kernels
usable inside the existing frame-stage executor when callers provide a
verified matrix, dimensions and input-history frame.

The adapter does not build the 0x38-byte descriptor, resolve its native raw
pointer fields, or bind a VTB2/VTMG tensor to an operator. Those constructor
and weight-association tasks remain separate.

## Android implementation added

The native first/hidden projection helper `FUN_18007a0a0` was also
recovered. Its scalar path reads the descriptor's dense matrix in
`[inputFeature][outputFeature]` order with `outputFeatures` as the row
stride, and accumulates one input vector into the output vector. When the
output width is divisible by 64 it dispatches through the aligned function
pointer stored at state offset +0x398. Android now provides
`S5ApiFrameInputMajorDenseVectorOperator` for the exact input-major layout;
an optional `S5ApiFrameAlignedDenseKernel` can supply that accelerated
branch when its constructor and ABI are recovered. The default scalar path
matches the native non-aligned accumulation order.

The fast activation helper `FUN_18003be50` was recovered as well. It
approximates exp, constructs an IEEE-754 float bit pattern in its low 32-bit
return value, and is used by the `FUN_180076080/FUN_180077520` vector
activation path. `S5ApiFrameMath` now preserves the double-literal
polynomial, final integer conversion and float-bit reinterpretation. This is
kept separate from the `tanhf` calls in `FUN_18003e920`, which use
`S5ApiFrameMath.standardTanh()`.

The focused machine-instruction window at `FUN_180076080`
(`0x1800767fa` and `0x180076813`) further resolves its stage activation:
the first fast-exp call receives the current scratch value with its sign bit
flipped (`-x`), while the second receives the same value multiplied by
`-2`. The result is therefore `sigmoid(x) * tanh(x)`. Only the first C
values receive this transform; the trailing C values remain unchanged for the
terminal operator. Android implements this in
`S5ApiFrameMath.nativeStageActivation()`.

The instruction window also establishes the first fast-exp input: the native
call receives the current scratch value with its sign bit flipped, so the
factor is sigmoid(x) = 1 / (fastExp(-x) + 1), not an unknown external scale.
Android's `nativeStageActivation()` combines that sigmoid factor with
`nativeTanh(x)`. This stage activation remains distinct from the
full-vector `FUN_180077520` activation and the final post-stage activation
controlled by state +0x3c/+0x3f.

Two reusable components now port the arithmetic around this stateful
frame path:

- `S5ApiFrameHistoryRing.kt` ports the native append and delayed-slot read
  contract for a power-of-two vector ring. Its `readDelayedWithStep()` and
  `appendAndReadDelayedWithStep()` methods model the nested stage-list
  selector; unit-step behavior remains the default for the initial operator list.
- `S5ApiFramePreProjectionChain.kt` implements the two
  `FUN_18007a0a0` projection calls from `FUN_18003e920`, including the
  separate residual vector and tanh after each projection. It then appends
  the caller-supplied tail, multiplies only that tail by the supplied scale,
  and optionally appends the scale as the final sentinel element.
- `S5ApiFrameInputMajorDenseVectorOperator.kt` implements the native
  `[inputFeature][outputFeature]` matrix layout and optional 64-wide dispatch.
- `S5ApiFrameMath.kt` ports the fast exponential/bit-pattern activation used
  by 076080/077520 separately from platform tanhf.
- `S5ApiFrameProjectionStack.kt` implements the vector-stack arithmetic from
  `FUN_180077520` as a voicebank-neutral component:
  - `S5ApiFrameVectorOperator` is the operator boundary for native
    vtable-backed layers.
  - `S5ApiFrameDenseVectorOperator` provides a row-major dense implementation
    using the existing GEMM contract.
  - `S5ApiFrameProjectionLayer` owns optional bias handling.
  - `S5ApiFrameProjectionStack` executes projection, bias, hidden activation,
    final projection, optional final bias and optional final tanh in native order.

Unit tests cover two residual/tanh pre-projections, tail-only scaling and the
optional scale sentinel, delayed ring slots, wraparound and startup zeros; first/hidden vector projections, the 0.01 leaky-ReLU
and clamp mode, a stack with no hidden projection, disabled bias, dimension
validation and non-finite inputs.

These classes intentionally stop at operator injection. They do not yet load
the native vtable objects or infer their weights from a same-named Megpoid or
VTMG tensor.

## Prepared Android frame-session integration

`S5ApiFrameModelFrameSession` now owns the persistent multi-ring workspace and
loads the root initial-operator bank plus the optional parameter-history and
pre-stage values when `create()` is called. The optional pre-stage
matrix dimensions are derived from the caller prefix width, the native
parameter-history row width and the final frame-vector width. Model-owned
weights are decoded once per session; `processFrame()` advances the
history rings and executes the nested stage and terminal operators.

For the `FUN_18003e920` caller path, `processProjectedFrame()`
runs the two residual/tanh projections, builds the Gaussian pitch tail,
applies the tail scale and optional scale sentinel, then submits the prepared
vector to the same frame session. `S5ApiFramePitchDistributionBuilder`
also exposes `buildFrameMajor()`, which fills the flattened
`[frame][pitchBin]` matrix directly without a temporary array per frame.
`processProjectedFrameFromPitchMatrix()` selects one of those precomputed
rows for a streaming tick. Both paths retain the native Gaussian divide order
and use explicit F0/grid inputs; they do not infer a pitch track from the
project's MIDI pitch points.

The decompilation obtains each F0 scalar from a frame-indexed source array
(`local_288`) returned through `FUN_1800782e0` and
`FUN_180078590` before the Gaussian loop. Those two helper bodies and the
mapping from VEA note pitch/expression events to that native source array are
not included in the focused trace. Therefore the Gaussian transform itself
is ported, but automatic per-frame F0 interpolation and the upstream
pitch-event-to-F0 buffer are still explicit caller inputs.

The projection stack remains optional because its branch-indexed operator
table at `param_1 + 0xc8), final projection table at `param_1 + 0xd0`,
and their runtime selection values have not yet been mapped to the installed
model tensors.

The generic frame graph is no longer an unbound synthetic tree: the
hash-validated AI Megpoid V7 VTB2 model contains the native mode-3-selected
frame object consumed by the `FUN_180060270` schema. Android now resolves that
mode and object path, indexes its nine stage records, reads the native 418-wide
initial input, 64-channel stage geometry, 128-wide terminal output, the
per-stage delay vector, and the hashed weight members. It decodes the initial,
inner and terminal BlockMatrix banks and creates the nine runtime stage plans
directly from those model objects. The supplied frame object has no stage
side-input objects; the current preparer rejects trees that do contain them.

This closes the model-backed assembly boundary for the generic S5API frame
path: native model-context selection -> timed-phone rows plus the four-value
suffix -> initial operator bank -> persistent history rings and nine stage
plans -> terminal projection -> optional `FUN_180077520` vector projection.
The generic frame path is now confirmed inside the AI Megpoid VTB2 package,
but it is not yet proven to be the complete VTB2/VTMG acoustic forward graph.
The nine named VTMG layer tensors remain a separate graph until a direct
call/dataflow mapping joins them to these frame operators. No spectral-bin
interpretation or PCM/WAV output is inferred from this frame-session work.

## Remaining integration work

1. Recover the branch-indexed `FUN_180077520` first/hidden projection table
   at `+0xc8` and final projection table at `+0xd0`, including the
   selected branch index, matrix geometry, precision and bias-enable flags.
2. Map those projection operators to exact VTB2/VTMG tensor references and
   verify whether they consume the 128-wide terminal feature vector or a
   different branch-specific vector. Do not assume that matching layer names
   or Dense dimensions establish this binding.
3. Differentially validate the 418-wide frame input, history startup,
   stepped delay reads, nine stage outputs and terminal vector against
   authorized native reference vectors.
4. Establish how this frame path joins the separate VTB2 Temporal/Alternate/
   Residual sequence graph and the Megpoid-specific spectral head before
   connecting any output to the inverse FFT/overlap-add PCM path.

No end-to-end synthesis or native numeric parity is claimed by this component.


## Event-row gathering into frame order — Android implementation

The timed alignment arrays identify the source phone-event row for every
render frame. VEA now exposes that gather operation as
`S5ApiFrameAlignedPhoneFeatureMatrixBuilder`:

- Input: the row-major event feature matrix from `FUN_18006c720` and the
  `eventIndexByFrame` array from the recovered timing map.
- Output: a row-major frame matrix in which each frame receives a copy of
  the feature row belonging to its selected source event.
- The builder validates every selected event index against the event-matrix
  row count and checks allocation geometry before copying.
- `toFeatureMajor()` exposes the same data in feature-by-frame order for
  downstream vector/matrix operators.

The optional `PreparedMegpoidExplicitPhoneSequenceResult.frameAlignedPhoneFeatureMatrix`
property makes this intermediate result available only when the caller
provided the native frame period and event-control value. Relative start,
event duration and event control remain separate timing metadata; this
builder does not fold them into phone-feature rows. The prepared generic
`S5ApiFrameModelFrameSession` can now accept an aligned row explicitly,
but it still requires a caller-supplied projection chain and separate native
frame selectors. It does not map those operators to VTB2 weights or claim an
acoustic spectrum or PCM output.


## Aligned phone-row input to the prepared frame session

`S5ApiFrameModelFrameSession.processAlignedPhoneFrame()` now accepts
the frame-major matrix produced by `S5ApiFrameAlignedPhoneFeatureMatrixBuilder`
together with the matching `S5ApiTimedPhoneFrameAlignment`. It verifies
that their frame counts agree, selects one phone-feature row by frame index,
selects the pitch-distribution row with the same index, and passes the caller-
supplied `S5ApiFramePreProjectionChain` through the prepared session.
The session then advances its persistent ring/stage state for that frame.

The relative-start, event-duration and event-control arrays remain separate
members of the timing map. This bridge does not append them to the phone
feature row or infer the native `FUN_180076080` history-selector arguments.
The caller still supplies the verified projection chain, pitch matrix and
frame-state selectors. This creates a tested data path from aligned event rows
into the generic frame executor, but it does not prove that this generic graph
is the active AI Megpoid VTB2/VTMG forward network.

## Native frame-batch warmup, output latency and tail flush

A closer read of FUN_18003ab70 establishes a batch policy around the stateful
frame session, separate from the single-frame FUN_18003e920 wrapper:

1. It obtains a history-prime count from FUN_180028cf0 and calls
   FUN_180076080 that many times with the first prepared input row. This
   priming loop does not call FUN_180077520.
2. It reads an output-latency count from the selected render-state +0xE0
   entry, then executes latency + frameCount ticks.
3. The input row index is min(tick, frameCount - 1), so the final prepared
   input row is repeated while the output latency is flushed.
4. Each tick calls FUN_180076080 followed by FUN_180077520. Results are copied
   only after the latency ticks have elapsed, yielding exactly frameCount
   output vectors.

Android now exposes this policy as
`S5ApiFrameModelFrameSession.processAlignedFrameBatch()`. The caller supplies
the prepared [frame][feature] matrix, history-prime count and output-latency
count from the active render state. The implementation repeats the first row
for history priming without running the optional vector projection, then
clamps trailing ticks to the final input row and returns only the post-latency
FUN_180077520 vectors. The result is a copy-isolated feature-vector batch.

The two native counts remain explicit runtime inputs: they are not inferred
from phone count, pitch distribution width, FFT size or a voicebank tensor.
The native caller also passes one fixed frame selector followed by the fixed
`-1` and `0` controls to FUN_180076080 during both warmup and output ticks.
Android therefore keeps `parameterHistoryFrameIndex`, `parameterHistoryParam8`
and `parameterHistoryParam9` constant across the batch; it does not accept
per-frame selector arrays. The batch helper also requires its input width to
equal the prepared session's initial history-ring width. It does not build the
FUN_18006c720 input matrix, derive F0, or supply the missing
model-object/BlockMatrix operator bindings.

This batch loop belongs to the generic S5API frame path. It does not establish
that the generic frame model tree or its injected vector operators are the
active AI Megpoid VTB2/VTMG network; that mapping remains a separate blocker.

## Multi-ring history workspace and atomic delayed-input snapshots

The native `FUN_180076080` path receives a workspace descriptor area with
an input history ring at `param_2`, a following ring at `param_2 + 8`, and
additional rings used by intermediate stages. Android now provides
`S5ApiFrameHistoryWorkspace` to own multiple independent rings using the
verified per-ring element count, slot stride and power-of-two capacity.

`appendAndReadDelayed` performs the input-ring append and captures the
requested delayed frames under one synchronized operation. Its returned
indices match the recovered native history read rule: operator index 0 gets
the frame just appended, index 1 gets the preceding frame, and older startup
slots remain zero-filled. The snapshot owns its arrays, preventing a
caller/operator from modifying either the ring or another operator's input.
The workspace also resets all ring cursors together at an utterance boundary.

The workspace preserves both delayed-index modes: unit-step reads for the
initial operator list and stage-specific stepped reads for nested lists. It
remains buffer orchestration only; it does not execute the vtable operators or
map their parameters to the nine VTMG layers.


## Phone-feature render-context initializer: FUN_180056d60

A static read of `FUN_180056d60` identifies a phone/render-context
structure writer. It is not itself a VTB2 model operator. The recovered
direct writer callsites are:

- `Func_47a12a73` at `0x1800873a0` allocates its own working object
  (`lVar28 = FUN_180012530(...)`) and calls
  `FUN_180056d60(lVar28 + 0x288, ...)` from that object. This is an
  internal S5API helper, not the `Func_133d38ab` export callback.
- `Func_5fd62874` calls `FUN_180056d60(RBX + 0xD0, ...)` at
  `0x18008eeb7`, then continues through `FUN_180057880`; this is a
  separate pre-projection setup path.

The two direct timed-phone event-builder callers are separate:
`Func_133d38ab` calls `FUN_18003ab70(param_1 + 0x288, ...)` at
`0x1800845f8`; `Func_417eec3e` calls it at `0x180086187` with
`R14 + 0xD0`. Neither direct event-builder function contains a
`FUN_180056d60` call. The matching `+0x288` or `+0xD0` offsets do not
prove pointer identity with either writer object. The initializer or prior
population of those event-builder descriptors remains unresolved.

The initializer writes these offsets relative to that descriptor base:

| Context offset | Initializer argument | Current interpretation |
|---:|---|---|
| `+0x10` | `param_9` | Phone category width |
| `+0x14` | `param_10` | Minimum phone duration |
| `+0x18` | `param_11` | Maximum phone duration |
| `+0x1C` | `param_12` | Following-phone context count |
| `+0x20` | `param_13` | Preceding-phone context count |
| `+0x24` | `param_15` | Leading-marker flag-pair enable |
| `+0x25` | `param_16` | Phone-feature layout mode |
| `+0x26` | `param_17` | Auxiliary byte; mode-0 feature builder does not consume it |
| `+0x28` | `param_18` | Opaque dword; meaning not established |
| `+0x2C` | `param_14` | Opaque dword; meaning not established |
| `+0x30` | `param_19` | Frame period in seconds |

The category-map container is transferred into the descriptor separately.
The two context flags are written at `+0x34` and `+0x35`. When the first
flag is set, the initializer creates a nested frame-model object at
`+0x38`; when the second is set, it creates an additional object at
`+0x260`. A further nested frame-model object at `+0x3E8` is always
initialized. These nested objects are separate from the scalar phone
descriptor fields above.

Android's `S5ApiDefaultPhoneFeatureDescriptor.fromNativeBytes()` already
decodes the established phone fields and optional frame period. It also
preserves the raw 32-bit values at `+0x28` and `+0x2C`, and the raw
context flag bytes at `+0x34` and `+0x35`, when each complete field is
present in a supplied capture. The dwords are exposed as
`opaqueDwordAt28` and `opaqueDwordAt2C`; the two flag bytes remain
`contextFlagRawAt34` and `contextFlagRawAt35`. The caller-side storage
sources are known for the `Func_5fd62874` path, but the opaque dwords' runtime
consumers remain unclassified. Tests cover partial captures where only part
of the extended descriptor is present.

The caller-side register/stack setup is now recovered for
`Func_5fd62874` at callsite `0x18008eeb7`. That path passes descriptor
base `RBX + 0xD0`; the native source offsets are recorded in
`MEGPOID_RENDER_INPUT_BOUNDARY.md`. In brief, the category width comes from
the phone-map length plus one, the duration bounds are copied from caller
`+0x48/+0x4C`, context counts from `+0xA0/+0x9C`, layout/flag bytes from
`+0xA8..+0xAA`, opaque dwords from `+0xAC/+0xA4`, and the +0x30 interval
is computed as `(float)caller[+0x50] / caller[+0x54]`. Context flags at
descriptor `+0x34/+0x35` are copied from caller `+0xCE0/+0xCE1`.

This does not yet establish that the `RBX + 0xD0` descriptor instance
belongs to the same outer owner pointer as the other
`Func_417eec3e`/`Func_133d38ab` timed-phone paths. The latter paths have
independent calls and different context offsets. Android therefore preserves
the descriptor fields and exposes caller-sourced inputs, but does not copy
this one caller's values into every track or voicebank. The meanings of the
two opaque dwords also remain unresolved even though their source offsets
are now known.

### Distinct timed-phone caller objects

The decompiled owners and callsite windows establish these independent
pointer expressions:

| Owner/caller | Operation | Callsite | Pointer expression | Evidence boundary |
|---|---|---:|---|---|
| `Func_47a12a73` | `FUN_180056d60` writer | inside owner | `lVar28 + 0x288` | `lVar28` is separately allocated by `FUN_180012530` in this helper |
| `Func_133d38ab` | `FUN_18003ab70` consumer | `0x1800845f8` | `param_1 + 0x288` | No matching writer call in this function |
| `Func_417eec3e` | `FUN_18003ab70` consumer | `0x180086187` | `R14 + 0xD0` | No matching writer call in this function |
| `Func_5fd62874` | `FUN_180056d60` writer | `0x18008eeb7` | `RBX + 0xD0` | Separate pre-projection setup path; followed by `FUN_180057880` |

No pointer identity or shared lifetime is inferred between any of these
objects. In particular, the equal `+0x288` displacement in `Func_47a12a73`
and `Func_133d38ab` is not evidence that they share a base pointer.

`Func_5fd62874` also fills its own pre-projection configuration object at
`local_700 + 0x10..0x3C` through a separate set of hashed option getters.
Those members are not the phone descriptor at `local_700 + 0xD0`.
The getter-to-member storage map is visible in the decompilation, but the
property-key formatting and semantic names have not yet been established.
Do not use those intermediate settings as replacements for the final
descriptor arguments listed above.

`+0x38` and `+0x3E8` remain nested frame-model objects created by the
`FUN_180056d60` writer path. This descriptor trace belongs to the generic
S5API phone-feature area; it does not prove that those generic frame-state
objects are the installed AI Megpoid VTB2/VTMG graph.

### Recovered 128-bit option-key serialization

The hashed getter keys are now recoverable rather than opaque. Each getter
initializes four 32-bit words in memory, then calls `FUN_18001acc0` to
append them to a string stream. That formatter calls
`FUN_180081e20`, whose body sets `ios_base` format flags with
`setf(0x800, 0xE00)`: hexadecimal output is selected. It then applies
zero fill and width 8 before streaming each 32-bit word. The words are read
in ascending memory order and concatenated as four lowercase eight-digit
hex words, with no separators.

This yields the following exact property keys for the separate
`Func_5fd62874` pre-projection settings object:

| Local offset | Getter | Serialized option key |
|---:|---|---|
| `+0x10` | `FUN_180020920` | `903afc65900371c7521ac167421196a6` |
| `+0x14` | `FUN_18001b7e0` | `205192c4ec6717232a8e5e2515841a42` |
| `+0x18` | `FUN_180026b40` | `f98f2b4f4eab060dad241d3e4fb1c4dc` |
| `+0x1C` | `FUN_180025c00` | `4736d5027136dcf78ab9c95afeb80c60` |
| `+0x20` | `FUN_180022580` | `448fd0f22c1b2b605620c05573cc8e72` |
| `+0x24` | `FUN_180026500` | `247b045e04f6487dcfb608c0b3032090` |
| `+0x28` | `FUN_1800231e0` | `261f1380d42e2f213c24cebcd910b312` |
| `+0x2C` | `FUN_18001c370` | `85efe6152f9e3f24ffd2c93ad0723832` |
| `+0x2D` | `FUN_180021990` | `2381e7bbfcd94b5216dbe6a4bb1b7afd` |
| `+0x2E` | `FUN_180022f20` | `e83443935681d2961b3aeeab091ae287` |
| `+0x2F` | `FUN_180022000` | `880de6be11c3ca24e86b84f46c87ab46` |
| `+0x30` | `FUN_18001c210` | `3e96eca8502acdf637c6e4920132463a` |
| `+0x34` optional | `FUN_18001fab0` | `beeee793796004f3bd2d7ac4c7f4241b` |
| `+0x38` optional | `FUN_180021000` | `706fd568a47ad07752ac44272476923d` |
| `+0x3C` optional | `FUN_180020500` | `e02dc5431a3e98293ab80801cc8513b2` |

These are exact lookup identifiers, not semantic setting names. The
corresponding typed payload is reached through
`FUN_1800d5970` / `FUN_1800c0960`, and the native caller then reads or
narrows the payload into the local settings fields described above. The
keys can now be searched directly in the supplied model/configuration data;
their human-readable meanings remain unassigned until a matching property
record and consumer are established.

## Func_5fd62874 pre-projection settings block is a separate object

In `Func_5fd62874`, the phone/render-context structure writer at
`FUN_180056d60` is called with `local_700 + 0xD0`. Before that call, the
function fills a separate, large render/pre-projection settings object
(`local_700`). Do not confuse the settings block at offsets `+0x10..+0x3C`
with the descriptor passed at `local_700 + 0xD0`.

When the branch selector at `local_700 + 0xCE4` is zero, the function
queries the nested settings object using fixed hash-key getter functions.
The resolved scalar value is read from the selected option object's
`+0x40` payload member and then stored at the local context offset:

| Local settings offset | Getter | Native read / stored form |
|---:|---|---|
| `+0x10` | `FUN_180020920` | F64 payload → int32 |
| `+0x14` | `FUN_18001B7E0` | F64 payload → float32 |
| `+0x18` | `FUN_180026B40` | F64 payload → float32 |
| `+0x1C` | `FUN_180025C00` | F64 payload → float32 |
| `+0x20` | `FUN_180022580` | F64 payload → float32 |
| `+0x24` | `FUN_180026500` | F64 payload → float32 |
| `+0x28` | `FUN_1800231E0` | F64 payload → float32 |
| `+0x2C` | `FUN_18001C370` | byte payload → byte |
| `+0x2D` | `FUN_180021990` | byte payload → byte |
| `+0x2E` | `FUN_180022F20` | byte payload → byte |
| `+0x2F` | `FUN_180022000` | byte payload → byte |
| `+0x30` | `FUN_18001C210` | byte payload → byte |

The following three fields use optional properties and explicit defaults:

| Local settings offset | Default if absent | Getter | Read / stored form |
|---:|---:|---|---|
| `+0x34` | int32 `1` | `FUN_18001FAB0` | F64 payload → int32 |
| `+0x38` | not written if absent | `FUN_180021000` | F64 payload → float32 |
| `+0x3C` | byte `0` | `FUN_180020500` | byte payload → byte |

The 12 required getter routines and their direct assignment offsets are
visible in the `Func_5fd62874` decompilation. Their property-key formatter
and lookup helper are now explicit Ghidra targets; until that helper trace
completes, the getter function names are used as stable identities and no
human-readable property names are invented.

These intermediate settings do not directly supply the final phone
descriptor arguments. The descriptor writer call takes its values from
other prepared fields at `local_700 + 0x48/+0x4C/+0x50/+0x54`,
`+0x9C/+0xA0/+0xA4`, `+0xA8..+0xAA`, and `+0xAC`, together with the
phone-category map and its derived size. The independently established
callsite source table remains the authoritative map for the
`FUN_180056d60` arguments. Semantic meanings for the intermediate settings
block remain unresolved; it is not merged into the Android phone descriptor.

## Nine-layer VTMG base-graph matrix contract — 2026-12-03

The callsite windows captured in `FUN_180068190` identify the arguments
passed to `FUN_180064670` for all nine named `VOCALOID7.vtmg` layers.
The native x64 argument mapping is:

| Argument | ABI location | Meaning in this call path |
|---|---|---|
| `param_1` | RCX | VTMG base-graph destination object |
| `param_2` | RDX | decoded VTMG object/property owner |
| `param_3` | R8 | layer property key (`pre1`, `conv1`, etc.) |
| `param_4` | R9D | input column count |
| `param_5` | stack `+0x20` | output row count |
| `param_6` | stack `+0x28` | independent matrix-plane count |
| `param_7` | stack `+0x30` | destination slot in the base-graph object |
| `param_8` | stack `+0x38` | native allocation/context argument |

The first dimensions are sourced from the caller's retained values:
`ESI=32` is the base channel width, `EDI=82` is the first pre-layer
input width, `EDI=64` is later set to `2 * ESI` for convolution output
rows, and `R14D=26` supplies the conditioning input width. The final
layer uses a fixed output row count of 3.

| Layer | Call site | Output rows | Input columns | Matrix planes | Weight values | Destination slot |
|---|---:|---:|---:|---:|---:|---:|
| `pre1` | `0x1800690ac` | 32 | 82 | 1 | 2624 | `+0x10` |
| `pre2` | `0x180069149` | 32 | 32 | 1 | 1024 | `+0x20` |
| `conv1` | `0x1800691f8` | 64 | 32 | 3 | 6144 | `+0x30` |
| `cond1` | `0x18006929c` | 64 | 26 | 1 | 1664 | `+0x40` |
| `conv2` | `0x180069340` | 64 | 32 | 3 | 6144 | `+0x50` |
| `cond2` | `0x1800693e4` | 64 | 26 | 1 | 1664 | `+0x60` |
| `conv3` | `0x180069488` | 64 | 32 | 3 | 6144 | `+0x70` |
| `cond3` | `0x18006952f` | 64 | 26 | 1 | 1664 | `+0x80` |
| `linear` | `0x1800695e3` | 3 | 32 | 1 | 96 | `+0x90` |

These native calls confirm output-row/input-column orientation and the
number of parallel matrix planes. `FUN_180064670` reads each source tensor
in `[row][column][matrix]` order. For matrix plane `m`, the source index
is:

```text
sourceIndex = ((row * inputColumnCount) + column) * matrixPlaneCount + m
```

The loader creates one destination matrix per plane with
`rowStride = alignUp(outputRowCount, 8)`. Destination values are stored
column-major at `column * rowStride + row`. The bias is decoded by the
same native helper into a one-column matrix with the same eight-row
alignment. This intermediate VTMG matrix representation is distinct from
the 96-row-block `S5ApiBlockMatrix32` storage used by other S5API kernels.

The production named-layer preparation path already uses
`S5MegpoidNamedLayerTensorIndex.packAllLayers()` and
`NativeS5TensorBridge.packMatrixBank()`. The C++ implementation
`vea_s5_pack_matrix_bank_f32` uses the same source index and destination
offset above, so this path is the actual owner of the persistent descriptor
storage. It is intentionally separate from `S5ApiBlockMatrix32`, which uses
96-row blocks.

The additional Kotlin `S5VtmgGraphTensorCatalog` and
`S5VtmgColumnMajorMatrix` provide an inspectable reference representation
of the nine-layer shapes and per-plane layout. Their regression tests check
the two-plane ordering, eight-row padding and one-column bias matrix; they do
not replace the production native parameter-set owner or execute inference.

This completes the named VTMG tensor shape and materialization boundary.
It does **not** by itself prove that these nine matrices are the frame-state
vtable operators used by the generic `FUN_180076080` graph, or map them
onto the AI Megpoid VTB2 Alternate sequence pipeline. Those graph/operator
bindings remain a separate requirement before this base graph can be used
as a synthesis runtime.


## Module-qualified F0 helper identity

The frame-indexed F0 source call chain above is an S5API.dll trace. Its `FUN_1800782e0` label must not be resolved by address alone: the separate VSM.dll image has an independent function at the same preferred virtual address, and the VSM async trace identifies that VSM.dll function as an MSVC task-state completion routine that updates completion state and signals a condition variable. These are different functions in different PE modules. All future references to these helpers must therefore include the module name as well as the Ghidra address.

A focused Ghidra export has been added for the S5API.dll frame-indexed pitch path. It decompiles the S5API targets at `0x1800782e0` and `0x180078590`, along with the phone/frame loop and its downstream frame helpers, and records direct caller instruction windows. The report is intended to resolve the input-array dimensions, sample/frame indexing, pitch-point source fields and interpolation operations before an Android F0-track builder is written.

Until that module-specific report establishes the F0 source contract, the Android implementation stops at preserving note-relative pitch points and their rounded absolute sample positions in `VsmScheduledNote`. It does not yet resample or interpolate those points into per-frame pitch cents/F0.


## AI Megpoid VTB2 frame-object binding and session assembly — 2026-12-10

The focused root-mode trace identifies the AI Megpoid V7 primary descriptor's
mode string as native mode 3. That selects VTB2 context
`6dbe9f75292d82b3cc6c57bd65089b20` and frame object
`c688ac0ef614fc2004874245946c9580`. Its nested configuration and nine stage
records now have matching Android parsers and fixtures.

The packed `*S32` stage delay vector is
`[1,2,4,8,1,2,4,8,1]`. The history layout follows the recovered
`FUN_18005cba0` capacity calculation: the initial input ring is 418-wide
with 424-float stride, and stage rings are 64-wide with 64-float stride and
capacities `[4,8,16,32,4,8,16,32,4]`.

The actual frame operator objects use hashed `weight` and `bias` keys.
The generic `FUN_18001e360` BlockMatrix factory consumes the weight key
`30c16498ff30815c43d58f610a91f938`; the separate bias key is retained by
the Android tensor index but is not added by this factory. The actual matrix
geometry matches the decoded element counts: initial 64x418, three 128x64
inner matrices per stage, and one 128x64 terminal matrix per stage. The
terminal objects have no bias member.

`S5VoicebankModelPackage.createNativeFrameModelSession()` now assembles the
native history layout, prepares the matrix banks, adapts their operators, and
creates the persistent frame session. The terminal dispatch mode remains an
explicit argument because it is not the same field as mode 3, which selects
the model context. A caller-supplied `FUN_180077520` projection stack is
still required for frame-batch output; without it the session can only expose
the generic 128-wide terminal feature vector. This is not a verified WAV
render.
