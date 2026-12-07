# VSM region-render worker and S5Renderer handoff

Date: 2026-12-07

## Scope and boundary

This note describes a second VSM render path found by following the
`S5Renderer::renderAsyncRegion` lambda. It is a region-render worker chain
and must remain separate from the earlier `VIS_VSM_WIVSMMidiPart_renderPartiallyAsync`
task/callback path through `FUN_180074A30`. Both operate on VSM render
contexts, but no direct identity proof currently merges their callback
objects or request argument layouts.

Static analysis evidence is from the supplied VSM.dll PE/disassembly. No
Windows renderer was executed and no Megpoid sample audio was rendered.

## Worker entry: `FUN_180081310`

The worker takes one outer owner/request pointer in RCX and stores it in
RDI. The entry sequence:

1. Reads the object's first pointer and calls `FUN_180074D20`, passing an
   output address at worker-local `[rbp + 0x100]`. The result is a
   request/region descriptor consumed by the rest of this worker. Its full
   semantic fields are still being mapped.
2. Tests the validity byte at worker-local `[rbp + 0x1A8]`. The invalid
   path exits through the common cleanup/return block.
3. Obtains the source/parent object through the outer object's nested
   pointer at `outer + 0x20), then calls `FUN_1801294D0` with an output
   shared-pointer pair at worker-local `[rbp + 0x1B0]`.
4. Loads the returned render-context object pointer from that pair and sets
   render-context flag `+0x618` to 1.
5. Prepares region bounds and per-request state, then calls
   `FUN_180082380` twice with separately prepared local range structures.
   The first call is at VSM address `0x180081865`; the second is at
   `0x180081DC1`. Both calls receive the same outer worker owner and the
   same retained render-context object, while their local range/capture
   descriptors differ.
6. After each call, the worker checks the returned status and the output
   descriptor/vector state. It updates region/range progress and callback
   state through helper functions including `FUN_180083660`,
   `FUN_18005E9C0), `FUN_1800765A0), `FUN_180076F00) and
   `FUN_180077440). The precise semantic names of those bookkeeping fields
   are not assigned here.

The two `FUN_180082380` calls therefore represent separate region/range
passes under the same render-context ownership. The disassembly proves the
call count and separate local argument records; the reason for that split
(e.g. a particular musical boundary type) remains unassigned.

## Descriptor and progress handoff helpers

The worker's initial call to `FUN_180074D20` writes a descriptor at
worker-local `[rbp + 0x100]`. Immediately after the call, the caller tests
the byte at `[rbp + 0x1A8]`, which is descriptor-relative `+0xA8).
A zero byte takes the early exit; a nonzero byte allows render-context
construction and region work to continue. This is the validity gate visible
at the caller. Other members of this descriptor are not yet assigned
semantic names.

After each `FUN_180082380` region call, the worker passes the selected
region/range state through `FUN_180083660`. Its second argument is an
output record pointer. At function exit, `FUN_180083660` writes:

| Output offset | Stored value | Current description |
|---:|---|---|
| Output offset | Stored value | Meaning established by the producer |
|---:|---|---|
| `+0x00` | 32-bit signed value (`iVar9`) | Tick coordinate converted from the current stream position at `lVar5 + 0x68` |
| `+0x04` | 32-bit value (`iVar10`) | Second tick-domain boundary; converted from `lVar5 + 0x70` when a usable region range is supplied, otherwise copied from descriptor field `+0x9C` |
| `+0x08` | byte 0 or 1 | Result-validity flag; set to 1 only after the range/stream preparation path succeeds |

The function returns the same output-record pointer. The worker copies
these three fields into its own stack locals and uses them to update
subsequent region bounds and progress state.

The tick interpretation is supported by the helper body, not merely by
the call-site names. `FUN_180083660` feeds normalized stream positions
into `FUN_18005EBC0`. That helper walks the tempo-map entries and
accumulates elapsed time using the expression
`(tempo / 100) * (elapsed_seconds / 60) * 480`, with rounding at the
segment boundaries. The `480` factor establishes a 480-PPQ musical tick
coordinate. Thus these two fields are not audio sample counts or wall-clock
timestamps. The exact semantic distinction between the first coordinate
and the fallback/second boundary is still not fully assigned.

## Region coordinator: `FUN_180082380`

At entry, `FUN_180082380` saves its second argument as a pointer to a
region-context descriptor. The first qword of that descriptor is the
render-context object. Its following qwords point to the worker's range,
temporary descriptor and output/capture records. The coordinator uses
those pointers through the current call and does not materialize them as a
single packed record.

The coordinator resolves an active voice/runtime object through an indirect
vtable call at `+0xA0). A null result returns status 9. It then queries
voice/category/runtime properties through vtable offsets `+0x48` and
`+0x28`, and resolves a second model/property object through vtable offset
`+0x80`. Missing objects return distinct status values.

It prepares region/model descriptors with `FUN_180087140` and, if the
first descriptor is absent, uses `FUN_180086C60` to produce a fallback
descriptor before merging and cleaning temporary state. Cache lookup,
reference counting and mode-dependent preparation use `FUN_1800889C0`
and multiple render-context-owned collections. The same render-context
object is also used to select state around root-relative `+0x150) and
`+0x248) subobjects.

The successful region-processing branch calls the parent renderer
`FUN_18009E3C0` at VSM address `0x180082A5F`. The first argument is a
subobject pointer derived from render-context root `+0x150). The remaining
arguments are pointers to the current region/capture records and their
associated range/output state. Their native register/stack placements
are visible in the callsite; semantic field names beyond those established
by the producer code remain intentionally opaque.

The coordinator's status values are consumed by `FUN_180081310`; the
parent renderer's output buffer is therefore part of the region worker's
synchronous result/continuation path.

## Parent renderer and output

`FUN_18009E3C0` constructs the `S5Renderer::renderAsyncRegion`
lambda_3 object (vftable `0x18035F6C0`) and a mono sample stream
configured for 32,000 Hz input and 44,100 Hz output. Its callback body is
`FUN_18009FEF0`, reached through invoke thunk `FUN_1800A3550`.

The callback processes frame groups of 160 samples at 32 kHz. It reads
captured render-state arrays/parameters, computes the requested frame
sample base from the frame index and region offset, and fills the stream's
float output buffer. The parent stream reader requests up to 2,048 float
samples at a time through `FUN_180005590), converts each float to signed
16-bit using scale 32768 and saturation to `[-32768, 32767]), and stores
the resulting samples in the caller-provided destination.

Thus the region worker path has a recovered output boundary of 44.1 kHz
mono PCM16. It is a separate path from the `renderGuideSound` lambda_2
and separate again from the exported partial-render `std::function`
callback discussed in `docs/VSM_PARTIAL_RENDER_ASYNC_TRACE.md`.

## What is not yet proven

- The precise semantics of the request descriptor returned by
  `FUN_180074D20` and all frame/range fields assembled by
  `FUN_180081310`, beyond the tick-domain progress values now mapped.
- The names and units of the arrays/parameters captured by the
  `renderAsyncRegion` lambda and consumed by `FUN_18009FEF0`.
- The exact connection between the voice/runtime objects resolved by
  `FUN_180082380` and the active Megpoid VTB2/VTMG/S5API model graph.
- Whether the output buffer is copied into VAE's guide-sound records,
  another audio owner or the host's final render buffer.
- Whether this worker chain and the other exported partial-render task share
  an upstream host request or are separate entry points.

Do not use the 44.1 kHz PCM16 output finding to claim that Android VEA has
completed Megpoid synthesis. The model input/source boundary still needs to
be connected and implemented portably.
