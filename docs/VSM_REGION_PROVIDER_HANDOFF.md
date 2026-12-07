# VSM region-render provider handoff

Date: 2026-12-07

## Result

The provider object used by `S5Renderer::renderAsyncRegion` is passed
through a copied parameter record. The first qword of that record points to
the render-context subobject at `renderContext + 0x150`. This establishes
the provider's provenance within the VSM render context. It does not, by
itself, prove that the object is an exported S5API owner or that its native
implementation can be called from Android.

## Construction and copy provenance

At `FUN_180082B80` entry:

- `RDI` receives the caller's second argument, the output base.
- `R14` receives the caller's fourth argument, the retained render context.
- `RSI` receives the caller's third argument, the request descriptor.

The helper constructs a source record beginning at helper stack
`[RBP + 0x2A0]`. The following fields are written before the copy:

| Record offset | Source expression | Evidence-level description |
|---:|---|---|
| `+0x00` | `R14 + 0x150` | Provider object pointer from the retained render context |
| `+0x08` | `R14 + 0x288` | Companion context/parameter object pointer |
| `+0x10` | `*R13 + 0x30` | Pointer derived from the worker owner |
| `+0x18` | `RSI + 0x20` | Pointer into the request descriptor |
| `+0x20` | `R14` | Retained render-context pointer |
| `+0x28` | `RSI + 0x08` | Another pointer into the request descriptor |

The helper then calls `FUN_180083DB0` with destination
`outputBase + 0x110` and source `[RBP + 0x2A0]`. At the worker callsite,
the output base is `[worker RBP + 0x1C0]`; therefore the copied parameter
record begins at `[worker RBP + 0x2D0]`, which is the address passed as
`local_358` to the region coordinator. This is the beginning of the
record, not the vector member inside it.

`FUN_180083DB0` copies the first six pointer-sized fields and the following
scalars into that destination. It also deep-copies the vector-like member
at record offset `+0xB0` using `FUN_180076330`. That member is independent
of the first qword and does not replace the provider pointer.

## Coordinator-to-renderer argument mapping

The worker calls `FUN_180082380` with:

- RCX: worker owner
- RDX: region/context descriptor
- R8: region tick/range record
- R9: address of the copied parameter record at `worker RBP + 0x2D0`
- stack argument 5: the retained render context

`FUN_180082380` saves R9 as its fourth argument. At its call to
`FUN_18009E3C0`, it forwards that fourth argument as the renderer's fifth
argument at `[rsp + 0x20]`, and forwards its original stack argument as the
renderer's sixth argument. Thus the renderer's `param_5` is the copied
parameter record beginning at `local_358`.

At renderer entry:

- `param_5[0]` becomes `local_210`, the provider object pointer.
- `param_5[1]` becomes `local_2A0`, the companion object pointer.
- The renderer checks the provider's first vtable pointer and checks a
  member at `local_2A0 + 0x18` before continuing.

This resolves the apparent offset collision: the vector is at record
`+0xB0`; the provider pointer is record `+0x00`.

## Provider function-table operations

The renderer uses the provider's function table at these byte offsets:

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

## Integration implications

The stable, portable boundary to reproduce in VEA is the *contract*, not
the native object layout or its vtable:

1. Resolve the active voice/runtime and its render-context state.
2. Prepare the per-region parameters and provider-side frame data.
3. Create/initialize a render-block context.
4. Request bounded blocks of float samples.
5. Convert/resample and write to the VEA output stream.
6. Release the block context on success, cancellation, and error paths.

The native provider table is part of the Windows VSM implementation. Do not
cast the render-context pointer to an Android JNI/native function table, and
do not claim Megpoid synthesis is complete from this static trace alone.

## Remaining unknowns

- The concrete C++ class and lifecycle contract of the object at
  `renderContext + 0x150`.
- Whether this object ultimately delegates to the active Megpoid
  VTB2/VTMG/S5API forward graph or to another VSM rendering service.
- The semantic names, units, and complete ownership rules for the
  companion object at `renderContext + 0x288`.
- The exact mapping from the block callback's 256-float output to all
  voice-model tensors and frame-state inputs.

Static disassembly and decompilation only; no Windows renderer was executed
and no sample audio was generated during this analysis.
