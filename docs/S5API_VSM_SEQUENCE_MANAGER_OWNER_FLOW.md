# VSM SequenceManager owner-pointer flow

Date: 2026-12-05

## Question

Does the concrete VSM SequenceManager instance that owns the resolved
S5API function table pass its own pointer, or a pointer derived from its
embedded S5API table, into a call to slot 6
(`Func_5fd62874`) or slot 10 (`Func_417eec3e`)?

The scan starts from the 54 recovered entries in the SequenceManager
vtable at `0x18035b358`, with Windows x64 `RCX` initialized to the
SequenceManager `this` pointer. It also seeds the known table loader
`FUN_18003b380`.

## Result

The Ghidra run resolved all 54 vtable entries and followed owner-derived
arguments through direct calls:

| Measure | Result |
|---|---:|
| SequenceManager vtable entries enumerated | 54 / 54 |
| Owner-carrying function states | 102 |
| Distinct functions reached | 88 |
| Direct-call owner argument edges | 64 |
| Positively owner-derived slot 6 / slot 10 calls | 0 |

The traversal follows simple `LEA`, `MOV`, `ADD`, and `SUB`
register provenance inside a function. It propagates known owner-derived
values in the Windows x64 integer argument registers `RCX`, `RDX`,
`R8`, and `R9` across direct calls. It clears volatile register state
after calls.

**No direct slot-6 or slot-10 call was recovered in this bounded
owner-provenance slice.** This is stronger than matching a numeric offset
in an arbitrary function, but it is not proof that no indirect call exists
elsewhere.

## Important owner-derived helper edge

The destructor entry `FUN_180039d90` receives the SequenceManager
`this` pointer and calls:

```c
FUN_18009ad70(param_1 + 0x2a);
```

Because `param_1` is a pointer to 64-bit elements, `+0x2a` is
`+0x150` bytes. This confirms that the pointer at the embedded
`+0x150` subobject is also passed to an internal helper during
SequenceManager teardown.

That call alone is **not** a render-time S5API call. The helper's own
memory accesses must be interpreted relative to its argument, and the
call occurs in the SequenceManager destructor. The S5API export table
resolver independently receives `owner + 0x150` in
`FUN_18003b380` to initialize the embedded table. Do not conflate a
teardown helper call with a call through one of the export pointers.

## Confirmed table owner

The factory/loader path remains:

```text
FUN_180031800
  -> allocate 0x590-byte SequenceManager object
  -> FUN_180039a80 (construct object and vtable)
  -> store object in manager's per-sequence collection

SequenceManager vtable slot 24 (+0xC0)
  -> FUN_18003b380
       -> RSI = SequenceManager this
       -> LEA RCX, [RSI + 0x150]
       -> LEA RDX, [RSI + 0x238]
       -> FUN_180086750 (resolve 28 S5API exports)
```

The resolver places the module handle at owner `+0x238` and the
28-entry function table starting at owner `+0x158`. Slot 6 is owner
`+0x180`; slot 10 is owner `+0x1A0`.

## Coverage limits

The current owner-flow scanner does not yet follow:

- stack spills and reloads;
- indirect helper-call targets;
- arbitrary pointer arithmetic and indexed addressing;
- pointers loaded from object fields and then passed through multiple
  object layers;
- asynchronous callbacks or work items whose ownership is carried by
  heap objects rather than direct function arguments.

A zero candidate count therefore means only that the scanner did not
find a direct, register-proven owner-derived slot-6/slot-10 call in the
covered call graph. It does not justify merging the
`Func_5fd62874` descriptor context with the independent
`Func_417eec3e` event-builder context.

## Subsequent indirect render-provider path: slot 24

The zero result above applies only to direct, register-proven calls to
slots 6 and 10 within the bounded SequenceManager vtable walk. It does not
cover a heap-captured provider pointer passed through the region-render
worker and lambda closure. That separate path is now traced in
`docs/VSM_REGION_PROVIDER_HANDOFF.md` and
`docs/VSM_REGION_LAMBDA_CAPTURE_LAYOUT.md`.

The confirmed flow is:

```text
FUN_180081310 worker
  -> FUN_180082380 region coordinator
  -> FUN_180082B80 builds S5RendererParams
       params[0] = R12 + 0x150
  -> FUN_18009E3C0 parent renderer
       -> captures the provider pointer in renderAsyncRegion closure +0x78
  -> FUN_18009FEF0 callback
       -> provider[+0xB0] creates the opaque block handle
       -> provider[+0xC0] queries the output extent
       -> provider[+0xC8] processes a frame-state record
       -> provider[+0xB8] releases the handle
```

The embedded table owner and offsets resolve as follows:

- `R12` is obtained from the worker-owner pointer chain in
  `FUN_180082B80`; it is distinct from the separately retained
  MIDI-part/context argument `R14`.
- The first qword of `S5RendererParams` is `R12 + 0x150`. The
  SequenceManager constructor/loader path stores the module handle at
  owner `+0x150` and the resolved S5API pointers starting at owner
  `+0x158`.
- Therefore provider-relative `+0xB0`, `+0xB8`, `+0xC0`,
  and `+0xC8` map to SequenceManager-relative `+0x200`,
  `+0x208`, `+0x210`, and `+0x218`, respectively.
- Those entries are `Func_6b47c126` (block creation),
  `Func_0425ac3f` (release), `Func_a5e8ddbb` (extent query),
  and `Func_92864e29` (per-frame block processing).

This is positive owner-to-provider provenance through copied heap records
and a callback capture, not a direct SequenceManager argument-register call.
It explains why the earlier direct-call scanner returned zero for slots 6
and 10 without invalidating this independently recovered slot-24 region
render route. It does **not** establish that the separate
`Func_5fd62874` / `Func_417eec3e` descriptor and event-preparation
paths share the same object or are called by this region worker.

The block processor receives an opaque handle, a frame-state record, and
two contiguous 256-float output planes. VSM combines the planes into one
32 kHz float stream and converts/resamples it to 44.1 kHz mono PCM16.
The existing Android frame/model stages reproduce selected internal
operations, but the actual VSM record construction, handle lifecycle,
callback invocation and output stream are not connected to
`SynthesisEngine.render()`.

## Android porting consequence

Keep `S5ApiPhoneDescriptorWriterSource` as a standalone value snapshot
for the descriptor writer path. Do not use it as the live context for
`Func_417eec3e`, and do not serialize a private VSM/S5API pointer-bearing
record from the editor's note model.

VEA now has an evidence-backed `S5MegpoidFrameStatePitchSnapshot` for the
region callback's frame-state float at `+0x08`. It preserves every byte supplied to the snapshot, exposes only the confirmed pitch-cents scalar, and
converts it with the selected Megpoid `pitch_range` bounds. The remaining
frame-state fields stay opaque; this snapshot is not yet connected to the
native block-handle lifecycle or the full render loop.

Next work is to map the other fields written by
`FUN_18009FEF0` into the 0x28-byte frame-state record, then establish how
those frame-local values relate to the existing phone-feature, F0/gate,
and model input matrices. Keep that work separate from the
`VIS_VSM_WIVSMMidiPart_renderPartiallyAsync` callback path until a shared
request/context identity is proven.

## Region callback frame-state writer map

The focused trace in `region/VSM_REGION_FRAME_STATE.md` confirms the
following writes performed by `FUN_18009FEF0` through the frame-state
pointer captured in the region callback. These are producer-side facts;
they do not by themselves reveal the application-level names of the
underlying lanes.

| Record offset | Writer behavior | Current interpretation |
|---|---|---|
| `+0x08` | Reads a float sample, adds a captured pitch offset, handles NaN, and bounds the result to the recovered cents interval before storing float32. | Pitch cents; this is the only field currently mapped into the Android pitch converter. |
| `+0x0C` | Reads the callback's `param_1[0x0B]` float lane and saturates it to `[-1.0, 1.0]`. | Confirmed normalized float lane; semantic source name is unresolved. |
| `+0x18` | Writes a 32-bit zero for every processed frame. | Constant zero in this callback path; do not infer a flag name. |
| `+0x1C` | Copies one 32-bit element from the callback's `param_1[0x0C]` lane. | Preserve as an opaque 32-bit word until its source and consumer semantics are recovered. |
| `+0x20` | In mode `3`, reads the float lane at context-relative `+0xA8` and applies asymmetric normalization (positive divisor `1.5079365`, negative divisor `1.484375`), saturated to `[-1.0, 1.0]`; otherwise writes `0.0`. | Mode-dependent normalized float; semantic name remains unknown. |
| `+0x24` | In mode `3`, copies a 32-bit element from context-relative `+0xD8`; otherwise writes zero. | Mode-dependent opaque 32-bit word. |

The callback's record pointer is `param_1[6]`; `+0x24` is the
highest confirmed write in this trace, so the observed prefix extends
through byte `+0x27`. The source capture for `+0x0C` is the closure's
`param_1[0x0B]` lane, and the `+0x1C` source is closure lane
`param_1[0x0C]`. For the mode-dependent writes, the source context is
closure capture `param_1[0x0D]`.

Android now exposes the `+0x0C` value as `clampedLaneValue`, without
claiming it is pan, gain, expression, or another named control. The
snapshot validates its observed finite range and still preserves the
complete raw record. The `+0x18`, `+0x1C`, `+0x20`, and `+0x24`
fields remain untyped in Android until consumer-side dataflow establishes
their meanings. This keeps the newly recovered layout information useful
without importing speculative parameter labels into the synthesis model.

## S5API consumer-side frame-state reads

The focused S5API export trace decompiled `Func_92864e29` at
`0x1800925F0` (exact exported symbol name, PE image base
`0x180000000`). Its second argument is the frame-state pointer. This
consumer-side trace narrows several fields beyond the VSM writer-only map:

| Record offset | Consumer evidence | Safe interpretation |
|---|---|---|
| `+0x08` | Read as float cents, converted to Hz, then clamped against the active render-root pitch bounds. | Pitch cents (confirmed). |
| `+0x0C` | Its 32-bit word is copied into the render-root frame cache at `+0x15730`; the consumer-side semantic operation is not resolved by this trace. | Float lane, source clamped by VSM to `[-1,1]`; higher-level name unresolved. |
| `+0x18` | In the mode-2 side-input branch it is used as `weight * incoming + (1-weight) * previous`. | Side-input blend weight. The region callback writes `0.0` for every frame. |
| `+0x1C` | Bit-copied into the render-root frame history and later read as a float. A non-near-zero value selects a nonlinear sample-remapping branch. | Float control lane used by a stateful remapping path; exact domain meaning/units unresolved. |
| `+0x20` | Read as float and retained in a per-frame scalar history buffer. | Mode-3 normalized lane in `[-1,1]`; exact semantic name unresolved. |
| `+0x24` | Read as float and used in interpolation expressions with coefficient `value + 1.0`. | Interpolation offset; no producer-side clamp was recovered. |

The consumer's interpolation operation is directly visible in
`Func_92864e29`: it calculates
`(left - right) * (offset + 1.0) + right` for vector elements.
This describes the arithmetic only; it does not establish a UI parameter
name or a universal range for `+0x24`.

The `+0x1C` evidence is similarly limited: the value is stored in a
per-frame ring and the nonzero branch runs a nonlinear remapping over the
current sample window. It is not yet safe to call it vibrato, phase, timing,
or expression. Android therefore exposes this as `opaqueFloatLane1C`.
The `+0x20` lane is exposed with the source-observed finite/range check,
while `+0x24` is kept raw because the producer does not show a clamp.

Android snapshot accessors now cover `+0x08`, `+0x0C`, `+0x18`,
`+0x1C`, `+0x20`, and `+0x24`. The class still copies and returns the
whole record unchanged and is not a native render context or handle.

### Source arrays in S5RendererContext

The parent `FUN_18009E3C0` is the recovered
`S5Renderer::renderAsyncRegion(..., S5RendererContext const&)`
implementation. Its sixth argument is retained as `local_310`. Before
constructing the callback closure, it captures:

- closure slot `+0x60` (callback `param_1[0x0B]`) as
  `local_310 + 0x60`;
- closure slot `+0x68` (callback `param_1[0x0C]`) as
  `local_310 + 0x90`;
- closure slot `+0x70` (callback `param_1[0x0D]`) as the
  `local_310` context base.

The callback uses the same frame index `uVar16` for each selected
pointer-range pair. The end pointer is checked before the indexed element
is read. The corrected absolute offsets are:

| Frame-state destination | S5RendererContext source range | Producer behavior |
|---|---|---|
| `+0x0C` | `+0x60` begin / `+0x68` end | Reads float32, applies the callback's comparison-order clamp to `[-1,1]), and stores float32. |
| `+0x1C` | `+0x90` begin / `+0x98` end | Copies the selected 32-bit word unchanged. The S5API consumer later interprets it as float. |
| `+0x20` | `+0xA8` begin / `+0xB0` end | Mode 3 only: reads float32, applies asymmetric normalization (divisors `1.5079365` and `1.484375`), and clamps to `[-1,1]); other modes write zero. |
| `+0x24` | `+0xD8` begin / `+0xE0` end | Mode 3 only: copies the selected 32-bit word unchanged; other modes write zero. The S5API consumer interprets it as float32. |

This replaces the earlier, incorrect context-base values `+0x138` and
`+0x168`. Those were produced by adding the `+0x90` capture base twice.
The callback's `param_1[0x0D]` is already the context base, so its member
offsets `+0xA8` and `+0xD8` are used directly.

The source container typedefs and user-facing control names are not
recovered. The dataflow does establish the element treatment: context
`+0x60` and `+0xA8` are read as float32 values; context `+0x90`
and `+0xD8` are copied as raw 32-bit words and later consumed as floats.

### Pitch source for frame-state +0x08

The parent calls
`FUN_18009CD20(local_240, local_310, local_298, &local_188)`
to prepare the per-frame float vector captured as closure slot `+0x50).
The corresponding end pointer is retained in the same pointer-range pair.
The parent also captures `&local_304) at closure slot `+0x58), where
the scalar is computed as:

```text
local_304 = logf(*(float *)(local_2f8 + 0x28) / 440.0f) * 1200.0f / 0.6931472f
```

For each frame, the callback reads
`perFramePitchContribution[frameIndex] + local_304). If the result is
NaN it writes `-6900) cents; otherwise it clamps to `[-6900, 6200])
cents before storing float32 at record `+0x08). Positive infinity
therefore clamps to `+6200), and negative infinity clamps to `-6900).

This separates the per-frame contribution vector (prepared by
`FUN_18009CD20)) from the parent-computed pitch offset. It does not
rename the underlying property or assert that the per-frame vector is
generated by G2P; its construction inputs remain a distinct investigation.

### Native float-vector cubic resampling

The helper `FUN_18007B170` is a generic float-vector resampler used
inside `FUN_18009CD20`. Its recovered behavior is:

- Input frame count is `(end - begin) / 4`.
- Output count is `llroundf(inputCount / step)`.
- Output source position is `outputIndex * step`.
- Output positions whose floored source index is zero, and the final
  three-source-frame boundary region, are copied directly (with the
  final index clamped to the last input sample).
- Interior positions use cubic Hermite interpolation. The two endpoint
  tangents are centered differences:
  `m0 = (right - previous) / 2`,
  `m1 = (next - left) / 2`.
- The exact bit pattern for `-FLT_MAX` is a missing-frame sentinel.
  Two missing neighbors yield a missing output; a single missing endpoint
  is handled using the native half-frame threshold (`fraction <= 0.5`
  on the left, `fraction > 0.5` on the right). Missing outer tangent
  samples are replaced by the adjacent endpoint value.

Observed calls in `FUN_18009CD20` include step bit patterns
`0x3F949B93` (approximately `1.16099775`) for two parallel working
vectors and `0x3F5C8000` (`0.861328125`) for a later vector. Those
constants are recorded as callsite facts; their higher-level clock or
parameter meaning is not yet named.

VEA now has `S5MegpoidCubicFrameResampler`, a portable Kotlin
implementation of the recovered generic operation, with tests for
float32 cubic interpolation, direct-copy boundaries, output-count
rounding, and the `-FLT_MAX` missing-frame cases. It is a standalone
primitive at this stage; it has **not** been wired into the Megpoid model
pipeline or claimed to reproduce the complete region pitch vector.

Evidence: `FUN_18007B170` and its callsites in the
[VSM region pitch trace #49113793071](https://github.com/Kmj130830/VEA/actions/runs/49113793071).
Static decompilation only; no vendor code was executed.

Keep this vector separate from the existing Kotlin
`S5ApiFramePitchTrackBuilder` output. That builder follows the
`FUN_1800782E0` piecewise-constant phone-event F0 path and feeds the
Gaussian pitch-distribution/gate inputs used by the model-frame stages.
The region vector recovered here is an additive A4-relative cents
contribution used by `S5Renderer::renderAsyncRegion` before conversion
to frame F0. Similar pitch-related names do not make the arrays
interchangeable; do not merge their frame counts or values without a
proven shared request/context identity.

### Per-frame descriptor versus the sampled float output

The producer's intermediate 0x50-byte object is **not** the frame-major
float vector consumed by the callback:

1. `FUN_1800999F0` constructs a local 0x50-byte frame descriptor and
   calls `FUN_180099870` to populate its fields from the selected section,
   frame index, source arrays, and event metadata.
2. `FUN_18000E080` allocates an owned 0x50-byte copy and calls
   `FUN_1800125B0`. The copy routine duplicates the fixed-width fields
   and independently allocates/copies the two string members at descriptor
   offsets `+0x40` and `+0x48`; those are not retained as borrowed
   pointers.
3. The wrapper passes that temporary descriptor through
   `FUN_18000DFE0` with a one-item request, then frees the temporary
   descriptor and both copied strings after the call returns.
4. The parent renderer's output object, `local_240`, is a separate
   float-vector value. The region lambda captures its begin/end range in
   closure slots `+0x50/+0x58`. In callback
   `FUN_18009FEF0` (parameter `param_1[9]`), the code bounds-checks the
   current frame index and reads
   `*(float *)(begin + frameIndex * 4)`. That float is then added to the
   parent-computed A4-relative pitch offset and clamped before being
   written to region state `+0x08`.

The parent callsite shows that the pitch-float vector and the
ScoreElement collector are separate output paths:

- `FUN_18009E3C0` passes `local_240` directly as the first argument to
  `FUN_18009CD20`. That is the same `local_240` vector captured by the
  region lambda and sampled by `FUN_18009FEF0` as float32-per-frame.
- Separately, the parent invokes `FUN_1800999F0` with a sink object
  obtained from its own render-state context. That function creates
  0x50-byte descriptors and submits them through `FUN_18000E080` to the
  ScoreElement collector described below.

Therefore the available callsite evidence does not show the ScoreElement
collection being converted into the callback's float vector. The current
recovered boundary is that `FUN_18009CD20` produces the float-vector
argument directly, while `FUN_1800999F0` builds a parallel descriptor /
ScoreElement collection. Their higher-level relationship may be part of
the broader renderer state, but no direct descriptor-to-float conversion
edge has been proven.

The collector internals now have a structural layout:

- `FUN_18000DFE0` forwards a one-item request to the collector.
- `FUN_18000EB20` appends one 16-byte group record. Its first qword is
  the number of 0x50-byte frame descriptors in that group; its second
  qword points to the owned descriptor array.
- `FUN_18000EF80` copies a group by allocating
  `count * 0x50` bytes and deep-copying each descriptor with
  `FUN_1800125B0`. `FUN_18000F050` relocates group records during
  sequence growth, and `FUN_18000F200` destroys the nested descriptor
  arrays before resetting the group sequence.
- `FUN_18000E370` finalizes a non-empty group sequence as a
  reference-counted `Yamaha::VOCALOID::VSM::ScoreElement`.
  `FUN_1800129C0` sums the group counts, allocates one flat
  `totalCount * 0x50` descriptor array, and deep-copies each group's
  descriptors into that array. The shared object is then inserted into
  the owning collection and the temporary group arrays are released.

So the collector's 16-byte sequence element is a **group header**
`(count, descriptor-array pointer)`, not a pitch scalar. The
`ScoreElement` owns a flattened collection of the 0x50-byte descriptors.
The descriptors, group headers, `ScoreElement`, and callback's final
float32-per-frame vector are distinct boundaries.

The focused consumer trace ties `ScoreElement` to the retained
rendering-score list:
- `FUN_180014E30` aggregates incoming shared `ScoreElement` entries
  into a new flattened element and is called directly by
  `VIS_VSM_WIVSMMidiPart_retainedRenderingScoreListHandle`.
- `FUN_180014940` selects a requested descriptor range from an existing
  element list, deep-copies the selected 0x50-byte descriptors, and
  constructs a new value through `FUN_180012AE0`.
- `FUN_180012DA0` is called by `VIS_VSM_ScoreFile_load`; it parses
  score-file records with `FUN_180013D20`, flattens them through
  `FUN_1800129C0`, then stores the resulting shared `ScoreElement`
  in the retained list.

The score-file path independently confirms this role:
- `FUN_18000E7F0` writes each 0x50-byte descriptor in each retained
  `ScoreElement` to a VSM score file through `FUN_180013590`.
  The writer initializes a header with format value 3, sample rate
  `0xAC44` (44,100 Hz), and frame/block value `0x100`.
- `VIS_VSM_ScoreFile_load` calls `FUN_180012DA0`, which opens a score
  file, parses the header through `FUN_1800139D0`, reads descriptor
  groups through `FUN_180013D20`, and constructs a flattened
  `ScoreElement` via `FUN_1800129C0`.

These call paths establish `ScoreElement` as a score-list data object
supporting aggregation and range selection. They do not show it being
converted into the region callback's pitch vector. The parent separately
passes `local_240` to `FUN_18009CD20` as the vector later sampled by
`FUN_18009FEF0`. Do not invent semantic names for the descriptor's
string or flag fields.

Evidence: focused Ghidra report from
[VSM ScoreElement collector trace #49114186203](https://github.com/Kmj130830/VEA/actions/runs/49114186203),
including the direct callers of `FUN_180014E30` and
`FUN_180012DA0). Static analysis only; no vendor code was executed.

### Event pitch-index basis inside the per-frame contribution builder

Within `FUN_18009CD20`, the per-event loop walks 0x98-byte records.
For each event record it reads the 32-bit value at event offset `+0x48`
and passes it as the third argument to `FUN_1801454A0`. That helper
derives the scalar:

```text
baseCents = (eventPitchIndex - 0x45) * 100
```

The constant `0x45` is decimal 69, the MIDI key number for A4. This
establishes an A4-relative semitone-to-cent conversion at this stage.
It does not establish the UI label or the complete meaning of the event
field, and it does not mean that the final per-frame vector is simply this
constant value: `FUN_1801454A0` also processes time/range and auxiliary
parameter inputs before the producer constructs its final frame vector.

The final region callback consumes the resulting per-frame float as an
additive pitch-cent contribution, adds the parent-computed
`1200 * log2(f / 440)` offset, and clamps the sum to the native interval
`[-6900, 6200]` cents before passing it to S5API. Treat the event
pitch-index conversion and that final per-frame contribution as separate
stages.

Evidence:
- Event loop and call into `FUN_1801454A0`: focused report from
  [VSM region pitch trace #49112332228](https://github.com/Kmj130830/VEA/actions/runs/49112332228).
- `(param_3 - 0x45) * 100.0` in the `FUN_1801454A0` decompilation in
  that report.
- Parent/callback cents addition and clamp: `VSM_REGION_FRAME_STATE.md`
  from [VSM frame callback trace #49105677620](https://github.com/Kmj130830/VEA/actions/runs/49105677620).

### Event outputs to the returned pitch-contribution vector

The parent callsite and the `FUN_18009CD20` body now establish
the producer-to-consumer chain for the callback's pitch contribution:

1. `FUN_18009E3C0` passes its local three-pointer float-vector
   header (`local_240`) as the first argument to
   `FUN_18009CD20`. The parent later captures that vector's
   begin/end range for the region callback.
2. `FUN_18009CD20` iterates the 0x98-byte event records. For each
   selected event, it calls `FUN_1801454A0` with the event's
   `+0x48` 32-bit pitch index and the event's range/parameter
   metadata. That helper returns a sequence of three-float values.
3. The caller copies the three returned components into separate
   frame-indexed working arrays. The second component (source record
   offset `+0x04` in each 12-byte triple) is accumulated into the
   working vector at local structure offset `+0x178`. The other
   two components go to separate vectors at `+0x1F0` and
   `+0xC0`; their application-level meanings remain unassigned.
4. After event processing, `FUN_18009CD20` calls
   `FUN_18007B170` on the `+0x178` working vector with
   step `0x3F5C8000` (`0.861328125`). It then resizes the
   result to the target frame count and moves its vector header into the
   caller's `local_240` output argument.
5. In the parent callback, the selected float at that returned vector's
   frame index is added to the parent-computed
   `1200 * log2(f / 440)` cents offset, then clamped to
   `[-6900, 6200]` cents before it is written to S5API frame-state
   `+0x08`.

This is the recovered pitch path boundary: event pitch index and
per-event metadata -> three-float event transform -> second-component
working lane -> cubic frame resampling -> returned per-frame
pitch-cent contribution -> parent A4-relative cents offset and clamp.
It does not yet give semantic names to the other two event-result lanes,
or fully reconstruct every interpolation/parameter input of
`FUN_1801454A0`.

Evidence:
- `FUN_18009CD20` event loop, `FUN_1801454A0` call,
  three destination vectors, and output-vector move:
  [VSM pitch trace #49114771860](https://github.com/Kmj130830/VEA/actions/runs/49114771860).
- Parent use of the returned vector and cents addition:
  `FUN_18009E3C0` decompilation in the same report.
- `FUN_18007B170` cubic resampling implementation and calls:
  [VSM pitch trace #49114771860](https://github.com/Kmj130830/VEA/actions/runs/49114771860).

### Three float lanes returned by FUN_1801454A0

The helper report separates the 12-byte result records into three float32
lanes. Their storage behavior is recoverable without assigning UI names:

| Result lane | Initial value | Further operation in the normal branch | FUN_18009CD20 destination |
|---|---|---|---|
| +0x00 | The per-frame value in the helper's working curve (local_258). | No later per-frame write was found in this helper after initialization. | Working vector +0x1F0. |
| +0x04 | The same local_258 value. | For frames whose separate override input equals -FLT_MAX, an additional section-shaped term is accumulated. | Working vector +0x178; this is the lane later resampled into the returned region pitch-cent vector. |
| +0x08 | Copies the separate per-frame input at param_9[frame] unchanged. | Used as the sentinel/override discriminator; the helper preserves it in the output record. | Working vector +0xC0. |

Before the three-lane output is assembled, a non-sentinel
param_9[frame] value replaces the working curve value with
param_9[frame] + (eventPitchIndex - 0x45) * 100. For a
-FLT_MAX input frame, the working curve value remains in place
and the normal branch may add a separate periodic term to lane +0x04:

```text
middleLane += (sin(2π * phase / period) + interpolatedSectionValue)
              * descriptorAmplitude * edgeEnvelope
```

The sine phase, interpolation and envelope are built from Section
metadata, the descriptor's float at +0x08, event/frame indices,
and the two edge controls passed through param_8. The actual code
also applies a squared edge envelope and an optional fade factor.
The descriptor amplitude and hashed/context inputs remain unnamed.
The normal-branch term is only added for the -FLT_MAX override case;
non-sentinel frames instead take the explicit param_9 + baseCents path.

There is a separate fast path when the byte at param_7[0] is
nonzero: the helper sends the initialized three-lane sequence directly
to FUN_180149330 and returns before the later segment/envelope
processing.

### Source of the event-specific frame override input

The expanded caller body and the memory read of `DAT_180351FC8` resolve
the local float vector passed as argument 9 to `FUN_1801454A0`:

- The vector is allocated for the event's frame count by
  `FUN_1800221F0`, then initialized by `FUN_180069C30` using
  `DAT_180351FC8`.
- `DAT_180351FC8` is exactly `0xFF7FFFFF` (little-endian bytes
  `FF FF 7F FF`), which reinterprets as IEEE-754 `-FLT_MAX`.
  Therefore every unassigned frame begins as the native missing/override
  sentinel, not zero.
- The event record's `+0x80/+0x88` pair supplies the begin/end range
  of 16-byte descriptor entries.
- Each entry has this recovered layout:

| Descriptor offset | Storage | Observed use |
|---|---|---|
| `+0x00` | signed 64-bit integer | Frame index used as the interval boundary. |
| `+0x08` | 32-bit word | Copied unchanged into the float vector; later interpreted as float32. |
| `+0x0C` | 32-bit word | Not read by the visible expansion loop; remains opaque. |

For every adjacent pair, the current entry's value word fills the
half-open frame interval from its signed 64-bit frame index up to, but
excluding, the next entry's frame index, after adding the event's
computed signed frame offset. A translated negative frame index writes
slot zero. If an intermediate interval reaches a positive index outside
the allocated vector, the native code exits the descriptor-fill loop.
After all intervals complete, the final descriptor writes one terminal
point at its own translated frame index (it does not fill the remaining
tail). A terminal point beyond the vector is skipped.

The resulting float vector is passed as argument 9. In
`FUN_1801454A0`, its `-FLT_MAX` value selects the descriptor-based
periodic accumulation branch; non-sentinel values instead replace the
working curve value with the explicit override plus the A4-relative
event pitch-index offset.

VEA now has `S5MegpoidEventFrameOverrideTrackBuilder`, which preserves
the descriptor's raw value word and opaque final word, initializes the
vector to the proven `-FLT_MAX` bit pattern, expands adjacent half-open
intervals, handles negative translated frame positions, and preserves
the final point-write behavior. The Android boundary accepts a copied
little-endian byte range and decodes exactly 0x10 bytes per descriptor;
it does not retain or dereference the native begin/end pointers.

The event loop also computes the descriptor frame-base offset from the
64-bit event fields as `event[+0x08] - event[+0x18]`, then adds that
offset to each descriptor frame index. The portable
`buildFromEventRecordFields` entry point now performs this subtraction
with checked signed-64-bit arithmetic before decoding and expanding the
copied descriptor bytes. The meaning of the source field at `+0x08`
remains unnamed; only its arithmetic role at this call site is recorded.
This is still an input utility and is not yet wired into the complete
event pitch triple builder.

The callsite also passes separate inputs: argument 3 is the event's
32-bit field at `+0x48`, argument 4 points to event record `+0x38),
argument 6 is the float at the render context `+0xC8), argument 7
points to context `+0xDC), and argument 8 points to event record
`+0x50). Argument 5 is a signed 64-bit frame-boundary/index value in
this helper, not a pointer: the decompiled loop compares it with the
source frame-vector extent, uses it as the initial frame cursor, and
derives a half-span from the remaining vector length. Its caller-side
producer and unit conversion still need a wider instruction window.
Keep these independent rather than collapsing them into the frame-value
vector.

Evidence: `FUN_18009CD20` allocations and descriptor expansion, plus
the actual fill-value memory bytes and direct data references, in
[VSM event pitch triple trace #49118612711](https://github.com/Kmj130830/VEA/actions/runs/49118612711).
Static Ghidra analysis only; no vendor code was executed.

### Remaining input fields used by FUN_1801454A0

The callsite resolves further input provenance without requiring semantic
parameter names:

- Argument 6 is the float at the caller's context subrecord `+0xC8`.
  In the normal path it multiplies the descriptor's float field at
  descriptor `+0x08` before that amplitude is used by the periodic term.
- Argument 7 points to the byte/word subrecord at context `+0xDC`.
  The byte at `+0xDC` selects the early/alternate path; the 32-bit value
  at `+0xE0` selects a branch within that path. When the byte is zero,
  the regular descriptor/envelope processing path is used. The byte and
  word are left unnamed.
- Argument 8 points to the current 0x98-byte event record at `+0x50`.
  The helper reads these float offsets from that base:
  - `+0x00` (event record `+0x50`): transformed as
    `(value - 0.5) * 200` and combined with the event pitch-index base.
  - `+0x10` (event record `+0x60`): used as a scalar in the working
    curve and boundary calculations.
  - `+0x14` and `+0x18` (event record `+0x64/+0x68`): used in
    integer frame-boundary and step calculations.
  - `+0x28/+0x2C` (event record `+0x78/+0x7C`): used separately
    for the two edge-envelope sides through `2*value - 1`.
- Argument 9 is the local per-frame override vector described in the
  previous section.

The edge factor is squared after adding one, scaled by the event's
integer field at `+0x14`, and further multiplied by an optional squared
fade term. The phase term itself is `sin(2π * phaseIndex / period)`.
These operations establish the numerical roles of the referenced fields,
but not their editor-facing labels or intended units.

### Section sample interpolation inputs

The added instruction windows in
[VSM region pitch contribution trace #49316720732](https://github.com/Kmj130830/VEA/actions/runs/49316720732)
resolve the call at `0x180146c6d` without relying on Ghidra's pseudo-argument
rendering:

- The current 0x28-byte Section descriptor row contains a raw byte at
  `+0x00), a signed integer at `+0x04`, a float at `+0x08`, and an
  owned float-vector member beginning at `+0x10). The vector is copied
  into the local Section sample buffer with `FUN_18006A050`.
- The integer at descriptor `+0x04` is the multiplier named
  `sectionPositionScale` in Android. It is not renamed to sample count:
  the native expression uses it as a scalar multiplier for normalized
  frame position.
- The float at descriptor `+0x08` is multiplied by argument 6
  (render-context `+0xC8`) before the descriptor is consumed. The
  resulting value is retained as the effective descriptor amplitude.
- The local frame index is reset when the active Section descriptor
  changes. The loop uses its adjusted segment-frame count as the divisor.
  The sample coordinate is evaluated in float32 order as
  `(frameIndexWithinSegment / segmentFrameCount) * sectionPositionScale`.
- Native `CVTTSS2SI` truncates that coordinate toward zero to obtain
  the sample index. The residual coordinate is then passed as the
  interpolation fraction.

At the call instruction, the machine-code loads are unambiguous:

| Register | Value |
|---|---|
| XMM0 | `sectionSamples[index]` |
| XMM1 | `sectionSamples[index + 1]` |
| XMM2 | `sectionPosition - float(index)` |

This confirms the argument order for
`S5MegpoidScalarSectionInterpolator.interpolate(start, end, fraction)`.
Android now represents one owned descriptor as
`S5MegpoidSectionSampleDescriptorSnapshot`; it copies the sample array,
preserves the descriptor's raw flag byte and effective-amplitude bits,
and computes this interpolation step with the same float32 operation
order. It deliberately does not yet combine the value with the sine
phase, edge/fade envelope, or final pitch triple.

Static Windows x64 disassembly only; no vendor code was executed.

### Per-frame Section contribution arithmetic

The same per-frame loop then combines the interpolated sample with the
periodic and envelope terms:

- The sine period is the same adjusted segment-frame count stored in the
  helper's double field before the frame loop. The phase expression is
  `float((double(frameIndexWithinSegment) * 2π) / segmentFrameCount)`,
  passed to `sinf`.
- The raw edge coordinate is selected from one of two segment halves.
  Before the midpoint it uses event-row float `+0x78); at/after the
  midpoint it uses event-row float `+0x7C). Each control is transformed
  by `2*value - 1`, then multiplied by the corresponding normalized
  distance to the midpoint.
- The edge envelope is `(rawEdgeCoordinate + 1)^2 * eventScale / 64`,
  where `eventScale` is the signed 32-bit value dereferenced from
  argument 4.
- When the tail-fade branch is active, the edge envelope is further
  multiplied by `fadeAccumulator^2`. The accumulator is decremented
  after applying the multiplier.
- The final additive term is
  `(sinePhase + interpolatedSection) * effectiveAmplitude * edgeEnvelope`.
  It is added only when the event override frame equals exact `-FLT_MAX`.

VEA now has `S5MegpoidSectionContributionMath` for this arithmetic. It
requires the already selected raw edge coordinate and optional fade
accumulator as explicit inputs; it does not yet infer segment boundaries
or activate the fade branch. This keeps the native arithmetic separate
from the still-being-traced caller-side boundary scheduler.


### Event-boundary helpers used by the triple builder

- FUN_1801451B0 prepares an input vector for boundary processing when
  param_4[2] is nonzero. For fewer than five values it fills the output
  with the whole-vector arithmetic mean. For five or more it produces
  a centered five-sample moving average: the first three and final two
  frames use clipped windows, while interior frames use a rolling sum.
  The recovered Android utility is S5MegpoidCenteredMeanFilter.
- FUN_180146FE0 examines an inclusive indexed range with span 9..144.
  It builds a sine reference sin(2π*i/span), then computes
  sum(abs(source))/sum(abs(sine)). Ratios outside [6,600] reject the
  segment. For ratios in range, interior sine samples are replaced by
  source/ratio - sine residuals; an outlier is counted unless
  abs(residual) < 1.0. The native flag is accepted when the outlier
  count is no more than half the span. NaN follows the false
  less-than branch and therefore counts as an outlier. This is evidence
  of a sine-shape classifier, not sufficient evidence to label the
  input as vibrato or another named parameter.
- FUN_180099010 interpolates scalar endpoints through distinct
  IEEE-754 paths. When all three inputs are finite and both endpoints have
  the same strict sign, it uses fmaf(fraction, end-start, start) and
  applies the native direction-sensitive one-sided bound. Opposite-sign
  or zero endpoints use the direct linear expression
  (1-fraction)*start + end*fraction. With non-NaN endpoints but a
  non-finite fraction, negative fractions return start-end, fractions
  greater than one return end-start, infinite fractions return
  (end-start)*fraction, and NaN follows the doubled-fraction fallback.
  If either endpoint is NaN, the fallback is (start+end)+fraction.
  The portable Android helper is S5MegpoidScalarSectionInterpolator.
  The confirmed caller mapping is documented in
  "Section sample interpolation inputs" below.
- FUN_180149330 allocates a destination float vector and memcpy-copies
  the source range. It does not calculate or rename the three lanes.

Evidence: decompilations and the expanded FUN_18009CD20 call window in
[VSM event pitch triple helper trace #49116370102](https://github.com/Kmj130830/VEA/actions/runs/49116370102).
The Windows x64 callsite also shows five stack arguments at caller
RSP+0x20 through RSP+0x40; preserve those separate input
channels when extending the Kotlin port.

### Upstream context-population chain

The worker-side setup helper `FUN_180082B80` creates a prepared local
render-context source by calling `FUN_18009AE70`. In that helper,
`FUN_180083F60(param_1 + 2, &local_3c8)` copies the prepared source
structure into a temporary context object. The worker then conditionally
calls `FUN_180083F60(param_2, local_ae0)` to copy the completed
context-value structure into the outer `S5RendererContext` buffer.

The decompilation of `FUN_180083F60` shows:
- a separately constructed Section vector at structure offset `+0x30`;
- member-copy calls through `FUN_18006A050` at offsets
  `+0x48`, `+0x60`, `+0x78`, `+0x90`, `+0xA8`,
  `+0xC0`, `+0xD8), and `+0xF0`.

The helper `FUN_18006A050` resolves the copy contract for these members.
It zero-initializes the destination's three pointer fields, reads the
source begin/end pointers, allocates a destination buffer for the source
byte count, copies those bytes with `memcpy), and advances the destination
end pointer. Its overflow check divides the byte count by four; the callback
also uses a four-byte stride. The four region source members are therefore
owned four-byte-element arrays in the copied context structure, not borrowed
pointers.

The local-context builder `FUN_18009AE70` associates them with distinct
property IDs before the context clone:

| S5RendererContext member | Property ID | Local builder call |
|---|---:|---|
| `+0x60` | `0x10` | `FUN_18009A100` |
| `+0xA8` | `0x11` | `FUN_180085440` |
| `+0x90` | `0x12` | `FUN_180085680` |
| `+0xD8` | `0x13` | `FUN_180085B60` |

The order is intentionally not sorted by structure offset: property ID
`0x11` fills context `+0xA8), while ID `0x12` fills `+0x90).
These are selector IDs and helper routes only; underlying property
labels and higher-level meanings remain unresolved.

`FUN_180083DB0` separately copies the nested `S5RendererParams`
subrecord at outer-context offset `+0x110); it is not the producer of
the four source arrays above.

Producer evidence:
- `FUN_180083F60`, `FUN_18006A050), and the four property helper
  decompilations in the focused
  [VSM region context producer run #49110791782](https://github.com/Kmj130830/VEA/actions/runs/49110791782).
- Frame callback element reads in
  [VSM owner-slot trace run #49105677620](https://github.com/Kmj130830/VEA/actions/runs/49105677620).

The existing `S5ApiFrameParameterHistory` /
`S5ApiFrameHistoryInterpolator` path remains separate. Those helpers
implement the `FUN_180076080` parameter-history convention
(`param_8` / `param_9`); they are not the
`S5RendererContext` arrays feeding region-record offsets
`+0x0C`, `+0x1C`, `+0x20`, and `+0x24).

### Android frame-record builder

`S5MegpoidRegionFrameContextArrays.snapshot()` copies five input vectors
into independent Kotlin-owned arrays: the per-frame pitch contribution
plus the four `S5RendererContext` lanes. Their lengths are retained
independently because the native callback validates each vector's end
pointer separately; the mode-3-only `+0xA8` and `+0xD8` lanes may be
empty in other render modes. This mirrors the native
`FUN_18006A050` allocate-and-`memcpy` value-copy contract, while
deliberately discarding native vector headers and pointers.

`S5MegpoidRegionFrameStateBuilder` assembles an owned 0x28-byte value
record from a caller-supplied base record and that snapshot. It uses one
frame index for the `FUN_18009CD20` pitch contribution, the four context
arrays, and the mode selector:

- `+0x08`: adds the per-frame contribution and parent pitch offset;
  maps NaN to `-6900) cents, then clamps to `[-6900, 6200]);
- `+0x0C`: clamps context `+0x60) float to `[-1,1]);
- `+0x18`: writes zero;
- `+0x1C`: copies context `+0x90) as an unchanged 32-bit word;
- `+0x20`: mode 3 only, normalizes context `+0xA8) using the
  recovered asymmetric divisors; other modes write zero;
- `+0x24`: mode 3 only, copies context `+0xD8) as an unchanged
  32-bit word; other modes write zero.

The `+0x90) and `+0xD8) inputs are `IntArray) word snapshots so the
copy is bit-preserving even for NaN payloads. The float-read inputs remain
`FloatArray). The builder starts from `baseRecord.copyOf()), preserving
all unclassified bytes. It does not retain native pointers, create a S5API
block handle, or connect to `SynthesisEngine.render()); this is the
portable frame-value assembly stage only.

### Separation from the existing Kotlin model-frame session

The current `S5ApiFrameModelFrameSession` exposes the
`FUN_18003e920`-style projected phone-frame route and the generic
`FUN_180076080` / `FUN_180077520` model-frame stages. Its
`parameterHistoryParam8` and `parameterHistoryParam9` inputs select or
blend rows in the model-owned auxiliary parameter-history matrix.

That pair is not the same control as the region record's `+0x24):
`FUN_180076080` treats a negative `param8` as direct row selection and
otherwise uses `param9` as a weight clamped to `[0,1]`. The region
consumer instead evaluates the two sample vectors with
`(left - right) * (record[+0x24] + 1.0) + right`. Their names and
arithmetic are different, so the region offset must not be wired to
`parameterHistoryParam8` or `parameterHistoryParam9`.

Likewise, the region builder's three source arrays are currently explicit
inputs; their population from VSM note/phone schedules or from the current
Kotlin frame session has not been proven. Keep this value-builder boundary
separate until the `S5RendererContext` field producers are traced.

Evidence:
- VSM writer report: `VSM_REGION_FRAME_STATE.md` in workflow
  [#49105677620](https://github.com/Kmj130830/VEA/actions/runs/49105677620).
- S5API consumer report: `S5API_FRAME_STATE_CONSUMER.md` in workflow
  [#49106791027](https://github.com/Kmj130830/VEA/actions/runs/49106791027).
- Android build of the consumer-trace workflow commit:
  [#49106791045](https://github.com/Kmj130830/VEA/actions/runs/49106791045).
- Static decompilation only; no vendor S5API/VSM code was executed.

## Evidence

- Ghidra artifact: `VEA-VSM-S5API-owner-slots`
- Workflow run: [#9](https://github.com/Kmj130830/VEA/actions/runs/47498364394)
- Artifact SHA-256: `fc1cd1983361a886b94163a5dbeaf1c4724c26e6c083c7620c498ee865671adb`
- Branch: `work/megpoid-runtime-integration`
- Static decompilation only; no VSM or S5API native code was executed.

## Android event pitch triple packing boundary

The focused static trace of `FUN_1801454A0` resolves the final frame-major
output record to three float32 lanes (12 bytes per frame). The helper's
packing loop writes the same adjusted scalar to offsets `+0x00` and
`+0x04`, then copies the per-frame event-override value to `+0x08`.
The override lane is not discarded after it has been used to alter the
adjusted scalar: its original value, including the exact `-FLT_MAX`
missing-value sentinel, remains in the third output lane.

At the call site inside `FUN_18009CD20`, the previously expanded scratch
vector at caller stack `+0xD8` is passed as the ninth argument
(`param_9`) to `FUN_1801454A0`. The Kotlin
`S5MegpoidEventFrameOverrideDescriptorSnapshot` owns the copied descriptor
bytes, and `S5MegpoidEventFrameOverrideTrackBuilder` expands those bytes
with the event frame bias. The new
`S5MegpoidEventPitchTripleFrameTrackBuilder` uses that expanded vector as
lane 2 and accepts the already adjusted primary scalar vector as its
separate input.

This is deliberately only the final packing boundary. The scalar/section
preparation that produces the adjusted primary lane remains a separate
stage; the Kotlin packer does not pretend to implement the complete
`FUN_1801454A0` algorithm. Lane labels remain ordinal because the trace
does not establish user-facing parameter names. This triple is also not
the independent `S5ApiFramePitchInputs` F0/gate/Gaussian matrix.

Evidence: `VEA-VSM-event-pitch-triple`, workflow run
[49116370102](https://github.com/Kmj130830/VEA/actions/runs/49116370102).
Static decompilation only; no vendor VSM code was executed.

### Corrected Android final-lane selection

A closer read of the full `FUN_1801454A0` decompilation shows that the
three slots are not always identical in their first two positions. The
final per-frame operation is:

- If `param_9[frame]` is not exactly `-FLT_MAX`, both lane 0 and lane 1
  are replaced by `param_9[frame] + (param_3 - 0x45) * 100`.
- If `param_9[frame]` is `-FLT_MAX`, lane 0 keeps the working curve value;
  lane 1 receives the separate Section-derived additive term. The third
  lane always preserves the original `param_9[frame]` value.
- The Section-derived additive term is formed upstream from the sine,
  scalar interpolation, descriptor amplitude, and edge/fade envelope.
  VEA's final packer accepts that computed value as an input; it does not
  approximate the Section algorithm.

The Android `S5MegpoidEventPitchTripleFrameTrackBuilder` now reproduces
this final sentinel/non-sentinel selection. Its three inputs are the
pre-override working curve, the already computed middle-lane Section
contribution, and the expanded descriptor override vector, plus raw
native argument 3. This fixes the earlier incomplete packer that copied
the same value into lanes 0 and 1 unconditionally. The independent
`S5ApiFramePitchInputs` F0/gate/Gaussian phone-event matrix remains a
separate path.

### Section edge-coordinate half-segment transform

The `FUN_1801454A0` per-frame loop selects one of two edge controls around
the half-segment boundary. With the frame index expressed relative to the
selected segment start and the native half-segment divisor supplied by the
upstream boundary scheduler, the raw coordinate is:

- At or before the midpoint:
  `(2 * firstHalfControl - 1) * (1 - frameIndex / halfSegmentFrameCount)`
- After the midpoint:
  `(2 * secondHalfControl - 1) * ((frameIndex - halfSegmentFrameCount) / halfSegmentFrameCount)`

The split is strict: a frame exactly at the midpoint stays in the first
branch and yields zero. The native instructions use float32 additions,
subtractions, divisions, and multiplication in that order. The Android
`S5MegpoidSectionEdgeCoordinateBuilder` ports only this arithmetic.
It deliberately accepts the already selected half-segment divisor and
does not derive that divisor or section start from event scheduling.

Evidence: `FUN_1801454A0`, decompilation around `0x180146c9a` through
`0x180146d0d`, and the corresponding instruction window in
`VEA-VSM-region-pitch-contribution`, workflow
[#49318628293](https://github.com/Kmj130830/VEA/actions/runs/49318628293).
Static Windows AMD64 disassembly only; no vendor code was executed.

### Final-tail Section fade accumulator

In `FUN_1801454A0`, the per-frame Section loop initializes the fade state
to `1.0f` and its step to `0.0f`. When the selected Section is the final
one in the prepared boundary list, the step becomes
`1.0f / (pitchFrameCount - currentFrameIndex)`. On each remaining frame,
the native order is:

1. `fadeSquare = powf(fadeState, 2.0f)`;
2. `edgeEnvelope = fadeSquare * edgeEnvelope`;
3. `fadeState = fadeState - fadeStep`.

The fade is therefore a repeated float32 subtraction, not a closed-form
`1 - frameIndex / remainingFrames` expression. The first contribution
uses 1.0; the final contribution uses the last positive remainder before
the final subtraction. The branch is activated only after the last
prepared Section boundary has been selected. Android's
`S5MegpoidSectionFadeAccumulator` stores the state and applies the square
to the edge envelope before advancing it. It is a frame-loop primitive;
the caller-side condition that identifies the final descriptor remains
separate until its boundary-list identity is wired into the renderer.

Evidence: `FUN_1801454A0`, decompilation around `0x180146a33` through
`0x180146d72`, particularly the state initialization at `0x180146a79`,
the final-boundary step setup at `0x180146bc4`, and the frame update at
`0x180146d0d`–`0x180146d27` in Ghidra artifact
`VEA-VSM-region-pitch-contribution`, workflow
[#49318628293](https://github.com/Kmj130830/VEA/actions/runs/49318628293).

The state constructor also exposes `forFinalSection(pitchFrameCount, finalSectionStartFrame)`, which derives the native remaining span as `pitchFrameCount - finalSectionStartFrame`. It does not decide whether the boundary list is exhausted; that activation condition remains an explicit responsibility of the upstream scheduler.
Static Windows AMD64 disassembly only; no vendor code was executed.

### Native Section boundary reverse-and-pop consumption

The event helper calls `FUN_1802bdb20` at `0x180146a2e`. Its
implementation reverses the collected 32-bit boundary vector in place:
it has an AVX2 path, a 128-bit vector path, and a scalar 32-bit-element
remainder. This is a reverse operation, not a sort or deduplication step.

Immediately afterward, the helper reads `end[-1]` and decrements the
end pointer (`0x180146a33`–`0x180146a42`). At each later Section
transition it checks whether begin and end differ (`0x180146ae8`–
`0x180146aec`); only when an entry remains does it pop the next
32-bit value. Because the vector was reversed first, reverse-then-pop
consumes the original append order.

After the selected Section descriptor is refreshed, the helper compares
the same begin/end pointers again at `0x180146beb`–`0x180146bef`.
Equality is the final-Section condition. Only on that branch does it
compute the remaining pitch-frame count and set the fade step to
`1.0f / remainingFrames` (`0x180146bf1`–`0x180146c29`).

During each frame, the current fade accumulator is squared and multiplied
into the edge envelope (`powf` at `0x180146d22`, multiply at
`0x180146d2a`); the accumulator is then reduced by the fade step at
`0x180146d2e`. This confirms the order applied by
`S5MegpoidSectionFadeAccumulator`: square, multiply, then float32
subtraction.

Android represents the observable sequence in
`S5MegpoidSectionBoundaryCursor`: copy the original append order,
reverse the owned array once, and pop from its final element. It preserves
duplicates and does not map the integer values to Section descriptors.
A final selection can create the stateful fade at the frame where that
Section becomes active. This remains a value-level port; it does not
connect the native boundary producer to `SynthesisEngine.render()`.

Evidence: `FUN_1801454A0`, reads at `0x180146a33` and `0x180146bc4`,
followed by the `local_218 == piStack_210` comparison and fade-step setup in
`VEA-VSM-region-pitch-contribution`, workflow
[#49318628293](https://github.com/Kmj130830/VEA/actions/runs/49318628293).
Static Windows AMD64 decompilation only; no vendor code was executed.

## Scheduled DirectPitches to composed Note-frame pitch — 2026-12-19

`VsmComposedNotePitchFrameBuilder.buildForScheduledNote()` now provides
one entry point for the recovered Note-local pitch join:

1. Encode the scheduled note's note-relative pitch points into the native
   eight-byte DirectPitches rows (signed tick offset plus float32 cents).
2. Expand those points over a caller-selected absolute render-frame window
   using the VSM tempo map, 44.1 kHz sample rounding, 256-sample frame
   rounding, and the 0.5-second render lead-in.
3. Join the resulting DirectPitches values to the provider contribution using
   absolute frame indices.
4. Add the note's MIDI baseline `midiPitch * 100 - 6900` cents.
5. Preserve the native missing DirectPitches sentinel across all three
   composed output lanes.

The helper refuses sample rates other than the recovered 44.1 kHz DirectPitches
timebase. The provider lane keeps its own frame origin; it is not indexed by
the note-local frame-window offset.

A regression test uses a note beginning at tick 480 with DirectPitches
points at note ticks 0, 240 and 480. At 120 BPM, the 0.5-second render
lead-in maps those points to absolute frames 172, 215 and 258. The test
checks both note-local curve expansion and provider contribution at those
absolute frame indices.

This is a VSM Note-frame pitch composition boundary. It does not establish
that the resulting pitch-cents lanes are the four-part output modulation
`theta_ctr`, nor does it by itself create the 0x58 Gaussian pitch-event
centre-frequency records. Those remain distinct downstream inputs.
