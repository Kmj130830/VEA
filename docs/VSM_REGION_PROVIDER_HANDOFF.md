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

## Integration implications

The stable, portable boundary to reproduce in VEA is the *contract*, not
the native object layout or its vtable:

1. Resolve the active voice/runtime and its render-context state.
2. Prepare the per-region parameters and provider-side frame data.
3. Create/initialize a render-block context.
4. Request bounded blocks of float samples.
5. Convert/resample and write to the VEA output stream.
6. Release the block context on success, cancellation, and error paths.

The provider callback members are part of the Windows VSM implementation.
The exact owner/type that constructs and populates the object at `R12 + 0x150`
remains unresolved. A separate `FUN_180122B40` constructor call is visible
for a `+0x150` subobject of a `FUN_1801294D0`-allocated 0xD90-byte object,
but no pointer-identity proof ties that instance to the provider supplied
from `R12 + 0x150`. Do not use that constructor as evidence that the actual
provider callbacks are initialized or populated. Do not cast this context
pointer to an Android JNI/native function table, and do not claim Megpoid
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
