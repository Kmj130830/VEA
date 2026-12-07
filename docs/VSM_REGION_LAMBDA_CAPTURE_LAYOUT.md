# VSM renderAsyncRegion lambda capture layout

Date: 2026-12-08

## Scope and evidence boundary

This note maps the closure created by `FUN_18009E3C0` and consumed by
`FUN_18009FEF0` in the supplied x64 VSM module. It is a static
disassembly/decompilation trace; no vendor renderer was executed.

The parent allocates a `0xE0`-byte lambda object, writes its vftable at
offset `+0x00`, and stores 27 capture slots at offsets `+0x08` through
`+0xD8`. The invoke thunk `FUN_1800A3550` performs
`FUN_18009FEF0(param_1 + 8, *param_2, *param_3)`. Therefore callback
parameter `param_1[0]` corresponds to closure offset `+0x08`, not
the vftable at `+0x00`.

## Closure capture map

The source column records the exact expression stored by the parent method.
The callback-use column reports only operations visible in the decompiled
consumer; it does not assign vendor class or parameter names.

| Closure offset | Callback index | Stored parent expression | Use visible in `FUN_18009FEF0` |
|---:|---:|---|---|
| `+0x08` | 0 | `&local_2f0` | Dereferenced as a queue/ring-state object; passed to `FUN_1800058A0`, then used for wrapped block copies |
| `+0x10` | 1 | `&local_280` | Current frame counter; incremented once after frame production |
| `+0x18` | 2 | `&local_27c` | Upper frame bound; when current frame reaches it, the remaining requested output is zero-filled |
| `+0x20` | 3 | `local_218` | Control/state object; byte at `+0x10` is checked for values 1 and 2 before frame work |
| `+0x28` | 4 | `&local_308` | Frame-index clamp uses the referenced integer minus one |
| `+0x30` | 5 | `&local_1c8` | Base index added to the clamped frame index when indexing per-frame arrays |
| `+0x38` | 6 | `&local_1f8` | Receives the pointer to the current frame's state record |
| `+0x40` | 7 | `&local_360` | Base allocation for frame-state records; indexed using the descriptor stride |
| `+0x48` | 8 | `lVar7` (currently `local_2a0`) | Descriptor fields `+0xD4` and `+0xD8` supply a record stride and a mode selector |
| `+0x50` | 9 | `local_240` | Pointer-range pair used to read a per-frame float sequence |
| `+0x58` | 10 | `&local_304` | Scalar added to the per-frame float sequence; parent computes it as `1200 * log2(f / 440)` |
| `+0x60` | 11 | `local_1c0` (`local_310 + 0x60`) | Pointer-range pair for another per-frame float sequence |
| `+0x68` | 12 | `local_208` (`local_310 + 0x90`) | Mode-dependent arrays are read at offsets `+0xA8/+0xB0`, `+0xD8/+0xE0`, and, in another mode, `+0xF0/+0xF8` |
| `+0x70` | 13 | `local_310` (the parent argument `param_6`) | Supplies the descriptor/parameter fields and is also retained as part of the callback context |
| `+0x78` | 14 | `plVar25` (the parent local copied from `local_210`) | Pointer to the embedded S5API export table; callback directly loads the function pointer at provider-relative byte offset `+0xC8` |
| `+0x80` | 15 | `&local_358` | Address of the handle pair; callback reads the qword at `+0x08` (`local_350`), the opaque render-block handle returned by provider field `+0xB0` |
| `+0x88` | 16 | `local_220` | Frame offset used to align the second per-frame lookup with the output block count |
| `+0x90` | 17 | `local_1b8` (`local_310 + 0x78`) | Pointer-range pair for another per-frame float sequence |
| `+0x98` | 18 | `local_1a8` (`local_310 + 0xC0`) | Pointer-range pair for another per-frame float sequence |
| `+0xA0` | 19 | `local_278` | Returned length/count is used as the frame's sample-domain base |
| `+0xA8` | 20 | `&local_2d0` | Target output sample length used to bound generated samples |
| `+0xB0` | 21 | `&local_2b0` | Previous/interpolated scalar state; initialized to `1.0f` |
| `+0xB8` | 22 | `&local_2ac` | Previous/interpolated scalar state; initialized to `1.0f` |
| `+0xC0` | 23 | `&local_368` | Pointer to the float output staging buffer used by the callback |
| `+0xC8` | 24 | `&local_2a8` | Previous/interpolated scalar state; initialized to `1.0f` |
| `+0xD0` | 25 | `&local_2a4` | Previous/interpolated scalar state; initialized from the first value referenced by the parent |
| `+0xD8` | 26 | `local_200` | Byte-sized control value; when it equals `-1`, generated samples are multiplied by zero |

## Per-block callback sequence

1. The callback asks `FUN_1800058A0` how much output space is available in
   the captured queue object. If the requested frame range is already past
   the upper frame bound, it zero-fills the remaining caller buffer.
2. It clamps the current frame index to the captured frame range, derives
   the per-frame state-record address from the captured base allocation and
   the descriptor stride at `+0xD4`, then reads the selected float arrays.
3. It fills a state record at offsets `+0x08`, `+0x0C`, `+0x18`,
   `+0x1C`, `+0x20` and `+0x24`. Some values depend on the mode selector
   at descriptor `+0xD8`; the callback does not use the same arrays in all
   modes.
4. It directly calls the function pointer at provider field `+0xC8`, passing
   the handle stored at `local_358 + 0x08`, the current state-record
   pointer, and the base address of two adjacent 256-float stack arrays:
   `local_8e8[256]` and `afStack_4e8[256]`. The S5API implementation
   addresses the second plane at `param_3 + 0x100`, so the complete output
   area is 512 float32 values (0x800 bytes), not a single 256-float plane.
5. It processes a frame group of `0xA0` (160) positions. The source code
   reads additional per-frame arrays and applies interpolation via
   `FUN_180099010`, then mixes the two returned planes into one stream using
   `fVar23 * afStack_4e8[i] + fVar22 * local_8e8[i]`. Additional gain
   factors and the silence control are applied before writing samples to
   the captured staging buffer. The two planes are therefore not evidence
   of left/right stereo output.
6. The staging data is copied into the captured queue/ring structure,
   including a wrapped-copy path. The current frame counter is then
   incremented and the callback continues until the requested output block
   has been filled.

The parent constructs the sample stream with `FUN_1800050E0(..., 32000,
0xAC44)`. It requests up to `0x800` (2,048) float values per read from
`FUN_180005590`, then scales and saturates those values into signed PCM16.
The output path is therefore a 32 kHz float producer feeding a 44.1 kHz
mono PCM16 destination.

## What this establishes—and what it does not

Established by the parent/callback dataflow:

- The closure has a fully recoverable 27-slot capture layout.
- The callback uses indexed per-frame arrays and a mode-dependent descriptor.
- The provider is the embedded S5API export table; field `+0xC8` maps to
  `Func_92864e29` and supplies two adjacent 256-float planes.
- The callback accumulates/generated samples into a queue which feeds the
  32 kHz-to-44.1 kHz stream.

Still unresolved:

- The concrete C++ type and semantic names of most captured arrays and
  scalar states.
- The semantic names and full tensor meaning of every field in the
  per-frame state record and the two output planes.
- The exact meaning/units of the captured mode-dependent arrays.

This note is a static integration map, not evidence that Android VEA can
already render Megpoid audio.
