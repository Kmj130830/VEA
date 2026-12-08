# VSM region-render provider handoff

Date: 2026-12-08

## Result

The provider object used by `S5Renderer::renderAsyncRegion` is passed
through a copied parameter record. The first qword of that record points to the subobject at `R12 + 0x150`,
where `R12` is obtained from a pointer chain rooted at the worker owner.
The fourth helper argument (`R14`) is a separate retained MIDI-part/context
object. The two must not be conflated merely because another constructor
path also initializes a `+0x150` subobject. This provenance does not, by
itself, prove that the provider is an exported S5API owner or that its native
implementation can be called from Android.

## Construction and copy provenance

At `FUN_180082B80` entry:

- `RDI` receives the caller's second argument, the output-base address.
- `R14` receives the caller's fourth argument, a separately retained
  MIDI-part/context object.
- `RSI` receives the caller's third argument, the worker request descriptor.
- `R13` retains the caller's first argument, the worker owner.
- `R12` is resolved from the worker-owner object chain by three pointer
  dereferences followed by a `+0x30` field access. It is not `R14`.

The helper obtains a renderer-side object through virtual slot `+0xA0`
on `R12`, then constructs a source record beginning at helper stack
`[RBP + 0x2A0]`.

The helper constructs a source record beginning at helper stack
`[RBP + 0x2A0]`. The following fields are written before the copy:

| Record offset | Source expression | Evidence-level description |
|---:|---|---|
| `+0x00` | `R12 + 0x150` | Provider/context subobject consumed by `S5Renderer::renderAsyncRegion` |
| `+0x08` | `R12 + 0x288` | Companion context/parameter subobject |
| `+0x10` | `*R13 + 0x30` | Pointer derived from the worker owner |
| `+0x18` | `RSI + 0x20` | Pointer into the request descriptor |
| `+0x20` | `R14` | Separately retained MIDI-part/context pointer |
| `+0x28` | `RSI + 0x08` | Another pointer into the request descriptor |

The helper then calls `FUN_180083DB0` with destination
`outputBase + 0x110` and source `[RBP + 0x2A0]`. At the worker callsite,
the output base is `[worker RBP + 0x1C0]`; therefore the copied
`S5RendererParams` record begins at `[worker RBP + 0x2D0]`.

`FUN_180083DB0` copies the first six pointer-sized fields and the following
scalars into that destination. It also deep-copies the vector-like member
at record offset `+0xB0` using `FUN_180076330`. That member is independent
of the first qword and does not replace the provider pointer.

## Coordinator-to-renderer argument mapping

The worker callsite at `0x180081865` sets:

- RCX: worker owner
- RDX: address `worker RBP + 0x98`, the region-call descriptor
- R8: address `worker RBP + 0x3E8`, the associated tick/range values
- R9: address `worker RBP + 0x2D0`, the copied `S5RendererParams` record
- stack argument 5: address `worker RBP + 0x1C0`, the enclosing
  `S5RendererContext` record

The second region call at `0x180081DC1` uses the same final two arguments
(`R9 = RBP + 0x2D0`, stack argument 5 = `RBP + 0x1C0`) with a separately
populated region descriptor and tick/range record.

At coordinator callsite `0x180082A3E..0x180082A5F`, `FUN_180082380`
forwards its fourth argument (`S5RendererParams`) as renderer argument 5
at `[rsp + 0x20]`, and its fifth argument (`S5RendererContext`) as renderer
argument 6 at `[rsp + 0x28]`. Therefore renderer `param_5` is the copied
parameter record at worker `RBP + 0x2D0`, and `param_6` is the enclosing
context record at worker `RBP + 0x1C0`.

At renderer entry:

- `param_5[0]` becomes `local_210`, the provider/context pointer from
  `R12 + 0x150`.
- `param_5[1]` becomes `local_2A0`, the companion object pointer from
  `R12 + 0x288`.
- The renderer checks the provider pointer's first qword and checks a
  member at `local_2A0 + 0x18` before continuing.

This resolves the argument/offset collision: the vector is at
`S5RendererParams + 0xB0`; the provider pointer is at
`S5RendererParams + 0x00`; and the enclosing `S5RendererContext`
is the separate sixth renderer argument.

## Embedded S5API export table used as the render provider

The renderer calls direct function-pointer members on the provider/context object at these byte offsets (not C++ vtable slots):

| Byte offset | Renderer use observed in the decompilation |
|---:|---|
| `+0xA0` | Query/preparation call using the companion object's `+0x28` member and an in/out descriptor |
| `+0xA8` | Follow-up call using the same companion member and the descriptor/output storage |
| `+0xB0` | Creates a block/render handle and returns a value consumed by later setup |
| `+0xB8` | Cleanup/release operation for the block handle |
| `+0xC0` | Queries the number of output samples/positions for the created handle |
| `+0xC8` | Per-block callback invoked with the handle, frame-state record, and 256-float output area |

The `+0xC8` callback is captured by the `renderAsyncRegion` lambda and
feeds the 32 kHz float stream described in
`docs/VSM_REGION_LAMBDA_CAPTURE_LAYOUT.md`. The parent stream converts
that float data into 44.1 kHz mono PCM16.

## SequenceManager table initialization and export identity

The provider is now identified as the embedded S5API export table owned by
the per-sequence `SequenceManager`; it is not an independently allocated
callback object.

The static initialization chain is:

```text
FUN_180031800
  -> allocates a 0x590-byte SequenceManager
  -> FUN_180039A80 constructs it with SequenceManager::vftable
  -> per-sequence manager retains the object

SequenceManager vtable slot 24 (+0xC0)
  -> FUN_18003B380
       -> stores the loaded S5API.dll handle at SequenceManager +0x238
       -> calls FUN_180086750(SequenceManager +0x150,
                             SequenceManager +0x238)

FUN_180086750
  -> table[0] = HMODULE
  -> table[1..28] = GetProcAddress results
```

This matches the render handoff exactly: the worker path resolves the
SequenceManager owner as `R12`, and the source record's first qword is
`R12 + 0x150`. The first qword at that address is the module handle, not a
C++ vtable pointer. The renderer's direct calls therefore read the resolved
S5API export table.

The renderer-relative offsets map to these S5API exports (the resolver array
has the leading module-handle qword at index 0, so its array indices are one
greater than the API slot numbers):

| Provider byte offset | S5API export slot | Export | Recovered prototype |
|---:|---:|---|---|
| `+0xA0` | 19 | `Func_b2d96da8` | `int(int64, int64*)` |
| `+0xA8` | 20 | `Func_133d38ab` | `uint64(int64, int64*, int64*)` |
| `+0xB0` | 21 | `Func_6b47c126` | `int64(int64, void**, int64*)` |
| `+0xB8` | 22 | `Func_0425ac3f` | `void(void*)` |
| `+0xC0` | 23 | `Func_a5e8ddbb` | `int(int64)` |
| `+0xC8` | 24 | `Func_92864e29` | `uint64(int64, int64*, float*)` |

The prototypes are Ghidra-recovered and remain provisional where the full
argument ownership or semantic units have not yet been verified. The
`+0xC8` call is the S5API block processor `Func_92864e29`; it receives the
render handle/context, the frame-state record, and the float output area.

The earlier candidate `FUN_180122B40` is not needed to explain this table.
Its writes at `+0x158..+0x230` were relative to a different object in the
Note-construction path and are not the S5API table initialization.

This updates the earlier conclusion that the provider initializer was
unknown. The table owner and population routine are identified at the
class/layout level. Static analysis still does not prove the exact runtime
invocation timing for every render session.

Evidence cross-checks:
- `docs/S5API_VSM_SEQUENCE_MANAGER_OWNER_FLOW.md`: per-sequence owner
  factory and SequenceManager table-loader path.
- `docs/S5API_VSM_ABI_MAP.md`: export order, recovered RVAs, and
  provisional signatures.
- `FUN_18009E3C0` / `FUN_18009FEF0`: renderer-side direct-table reads at
  `+0xA0` through `+0xC8`.

## Render-handle lifecycle and callback data contract

The create/process calls now resolve to concrete S5API exports:

| Provider field | S5API export | Role in the region path |
|---:|---|---|
| `+0xB0` | `Func_6b47c126` | Creates and returns the opaque render-block handle |
| `+0xB8` | `Func_0425ac3f` | Releases the handle |
| `+0xC0` | `Func_a5e8ddbb` | Queries the handle's output/sample extent |
| `+0xC8` | `Func_92864e29` | Processes one frame-state record into the output planes |

The VSM parent stores the qword returned by `+0xB0` in the captured handle
pair. The lambda capture at closure `+0x80` points to that pair, and
`FUN_18009FEF0` reads its second qword and passes it as argument 1 to the
direct `+0xC8` call. This connects the create result to the process call;
it is not merely an offset/name match.

At `Func_92864e29` entry:

- `param_1` is the opaque render-block handle returned by
  `Func_6b47c126`.
- `param_2` is the current frame-state record. The body reads values through
  offsets up to `+0x24`.
- `param_3` is the base of the output area. The S5API body accesses the
  second plane at `param_3 + 0x100`, so the output layout is two contiguous
  256-element float32 planes.
- The body reads the per-handle subcontext at `param_1 + 0x10), including
  its field at `+0x58), and updates handle-owned state.

The handle also links the callback into the initialized Megpoid render root.
The callsite in `Func_92864e29` passes
`*(*(param_1 + 0x10) + 0x20E8)` to `FUN_180126C20`, together with the
handle-owned session object at `param_1 + 0x1A128` and workspace at
`param_1 + 0x1A130`. The existing render-root trace follows the forward
path from `FUN_180126C20` through `FUN_1800AEC40` to
`FUN_1800C7AD0`. This is the first direct bridge from the VSM callback
handle to the model-backed render-root path.

VSM's `FUN_18009FEF0` allocates the two planes as adjacent stack arrays:
`local_8e8[256]` followed by `afStack_4e8[256]`. After the S5API call it
does not expose them as separate audio channels. Instead, it interpolates
two gain values and writes their weighted sum into the single staging stream:

```text
stream[i] = gainA[i] * afStack_4e8[i]
          + gainB[i] * local_8e8[i]
```

The callback then transfers staged samples into the queue consumed by the
32 kHz float producer and the 44.1 kHz mono PCM16 output path. The exact
semantic names of the two S5API planes remain unknown; they must not be
called left/right channels.

This corrects the earlier description of the provider call as a vtable
dispatch and the output as one 256-float buffer. The call is a direct S5API
function-table dispatch, and its output area is 512 floats arranged as two
256-float planes.

## Integration implications

The stable, portable boundary to reproduce in VEA is the *contract*, not
the native object layout or its vtable:

1. Resolve the active voice/runtime and its render-context state.
2. Prepare the per-region parameters and provider-side frame data.
3. Create/initialize a render-block context.
4. Request bounded blocks of float samples.
5. Convert/resample and write to the VEA output stream.
6. Release the block context on success, cancellation, and error paths.

The provider is the embedded S5API export table owned by the
per-sequence `SequenceManager`, populated by `FUN_18003B380` through
`FUN_180086750` as described above. The earlier `FUN_180122B40` candidate
belongs to a separate Note-construction object and is not part of this
provider initialization path. Do not cast the Windows table or its function
pointers into an Android JNI/native function table, and do not claim Megpoid
synthesis is complete from this static trace alone.

## Remaining unknowns

- The exact runtime timing and failure/reload behavior of the
  SequenceManager S5API table for each render session.
- The complete runtime path from the S5API block processor into the
  active Megpoid VTB2/VTMG model execution graph.
- The semantic names, units, and complete ownership rules for the
  companion object at `R12 + 0x288`.
- The exact mapping from the block callback's 256-float output to all
  voice-model tensors and frame-state inputs.

Static disassembly and decompilation only; no Windows renderer was executed
and no sample audio was generated during this analysis.

## Frame-state pitch to excitation F0 handoff — 2026-12-08

The pitch supplied to the excitation generator is derived by
`Func_92864e29` before it calls the S5API frame wrapper.

In the normal, non-batched frame-state path, the renderer reads the float at
`param_2 + 0x08` into its working pitch-cents value (`local_36fc)).
In the batched/queued path it selects the corresponding cached record from
the renderer's `+0x15728) ring, using the same pitch field. The working
value is converted to Hz as:

```text
f0Hz = 440 * 2^(pitchCents / 1200)
```

If the converted value is below 40 Hz, it is passed through without the
clamp. Otherwise it is clamped using the original S5API render-state root
bounds at `+0x17c` (lower) and `+0x180` (upper). The callback reaches
that root through the returned handle's `+0x10` pointer. These are not
VTB2 `param[4]` excitation phase-scale values. When the optional
`pitch_range` model property is absent, `FUN_1800697F0` initializes
the bounds to 150 Hz and 880 Hz; explicit custom bounds remain supported.

The final F0 is placed in `XMM3) at the callsite
`0x18009572F) and passed as argument 4 to `FUN_180126C20). That wrapper
dereferences its argument-4 float and forwards it through
`FUN_1800AEC40` to `FUN_1800C7AD0`. The latter preserves the value in
`XMM2` and passes it through `FUN_18012B150` to the third float argument
of `FUN_18012AD70`, where it controls the periodic excitation component.

The Android session now exposes
`processNativeProviderFrameFromPitchCents(pitchCents, minimumFrequencyHz,
maximumFrequencyHz)`. It applies the same A4 reference, cents conversion,
40 Hz bypass and explicit clamp bounds, then runs the native excitation
frame with the recovered defaults (noise gain 0.01 and harmonic gain 0.1).
It returns both outputs in one result:
`providerExcitationSamples` (the exact sample hop corresponding to
companion `+0xB8)) and `interleavedSpectrum` (the matching one-sided
complex FFT frame). Lower-level `processNativeFrameFromPitchCents` remains
available when only the spectrum is needed.

The bounds are stored in the original S5API render-state root, not in
an unrelated VSM context. `FUN_180012B40` stores its third argument at
handle `+0x10`; the `Func_6b47c126` constructor call supplies the
root there, and `Func_92864e29` follows that pointer before reading
root `+0x17c` and `+0x180`.

`FUN_1800697F0` uses the same 150..880 Hz values only as constructor
fallbacks. The supplied AI Megpoid V7 VTB2 actually has a top-level
`pitch_range` object, so its active values differ from those fallbacks.

The archive inspection decoded `megpoidV7.zip!/AI_Megpoid.vtb2` and found:

- `pitch_range` key `6b78ce9af1743762545fa180158733ea`;
- reader-version child `151173e29449dcc9406d5b1a36650050` = `1`;
- nested range object key `1982036396871edbf206dbde09710e55`;
- minimum-pitch child `c141aee69982d610c6c43015916db111` = `-1049` cents;
- optional maximum-pitch and allowed-range children are absent.

`FUN_1800697F0` therefore keeps its default upper pitch of `+1200` cents
and converts the active pair to approximately **240.0503 Hz minimum and
880 Hz maximum**. Its separate allowed interval remains `-3600..+1200`
cents. The additional `df5abecc6dfa319734eeaf3302b43ae5` member is present
in the model object but is not read by this function.

Kotlin now parses this exact hashed schema in
`S5MegpoidFramePitchBounds.fromModelTree()`. `S5VoicebankModelPackage`
exposes the result and `PreparedMegpoidRuntime` injects it into the native
excitation session. The one-argument pitch-cents methods consequently use
the loaded voicebank's actual limits; the explicit-bound overload remains
available for independently supplied ranges. Missing `pitch_range` still
uses the 150..880 Hz native fallback, and reader versions above 1 are
rejected as the native code does.

Tests cover the actual `-1049`-cent Megpoid setting, its resulting Hz
bounds, fallback behavior, unsupported versions, invalid-range fallback,
and end-to-end use by the excitation session.

### Evidence chain

```text
VSM frame-state param_2 + 0x08 (pitch cents)
  -> Func_92864e29: 440 * 2^(cents / 1200)
  -> conditional clamp using renderer context +0x17c/+0x180
  -> XMM3 at 0x18009572F
  -> FUN_180126C20 argument 4
  -> FUN_1800AEC40
  -> FUN_1800C7AD0: XMM2
  -> FUN_18012B150
  -> FUN_18012AD70 targetF0
```

Static disassembly only; this mapping does not claim parity against a live
vendor render.
### Native model-mode gate for pitch_range — 2026-12-08

`Func_47a12a73` initializes render-root `+0x20` to mode 0, then reads
the root selector property key
`0f457de4deea73b586c1096a67f5043d` and compares its string value against
three native identifiers:

| Selector value | Render-root mode |
|---|---:|
| `33b7e0362ddc29ee3680fb4ec0cd444e` | 1 |
| `54b41d56a2014ccfcc0c39ad7c738d62` | 2 |
| `2f9585e327df5df9eaffdbabc4b52d8b` | 3 |

`FUN_1800697F0` reads the `pitch_range` subtree only when render-root
`+0x20 == 3`; modes 0, 1 and 2 retain the constructor defaults. The
Android parser now mirrors that gate before reading the `pitch_range`
object. An archive-level diagnostic prints the selector value and inferred
mode for the actual AI Megpoid VTB2 so the active branch can be checked
against the model rather than inferred from the presence of the property.

Static evidence: the selector lookup and mode assignments are in
`Func_47a12a73` at `0x1800873a0`; the conditional pitch-range lookup is
at the entry of `FUN_1800697F0` (`0x1800697f0`).