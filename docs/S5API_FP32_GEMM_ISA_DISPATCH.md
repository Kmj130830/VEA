# S5API FP32 GEMM backend contract and ISA dispatch

> Reconstructed from static Ghidra decompilation of the S5API Windows x64 DLL. The DLL was not executed. This documents the recovered function ABI/control flow, not runtime selection or numerical equivalence tests.

## Common worker ABI

The generic backend workers have the same 11-argument shape:

`worker(M, N, K, alpha, A, lda, B, ldb, beta, C, ldc)`

This mapping is supported by the worker bodies, not just their argument positions:

- `param_1` is M: the scalar worker advances output rows in blocks of 64 until `param_1` is consumed.
- `param_2` is N: the scalar worker advances output columns in blocks of 1024 until `param_2` is consumed.
- `param_3` is K: the scalar worker advances the reduction dimension in blocks of 256 until `param_3` is consumed.
- `param_4` is alpha: each accumulation multiplies an A value by alpha before multiplying by B.
- `param_5` / `param_6` are A and its row stride (`lda`).
- `param_7` / `param_8` are B and its row stride (`ldb`).
- `param_9` is beta: zero clears C, one leaves C unchanged, and another value scales C before accumulation.
- `param_10` / `param_11` are C and its row stride (`ldc`).

The scalar implementation therefore computes the standard row-major accumulation:

`C[i,j] = alpha * sum(k = 0..K-1, A[i,k] * B[k,j]) + beta * C[i,j]`

The loops are blocked by M=64, K=256, and N=1024. Within blocks it includes 8-wide and 4-wide unrolled sections plus scalar tails. The NEON-labelled worker has the same ABI and beta/alpha handling, but its decompiled body is a row-wise accumulation with four-element unrolling rather than the scalar worker's larger three-dimensional blocking.

## ISA selection and dispatch

`FUN_18013a600` selects the worker wrapper according to `RD_BLAS_AUTO_ISA`:

| Override | Worker wrapper | Worker body |
|---|---|---|
| `avx512` | `FUN_18013a2a0` | `FUN_180163a60` |
| `avx2` | `FUN_18013a3c0` | `FUN_180170d40` |
| `sse2` | `FUN_18013a420` | `FUN_180177690` |
| `neon` | `FUN_18013a5a0` | `FUN_1801832e0` |
| `scalar` | `FUN_180139b10` | `FUN_180143460` |

The AVX-512, AVX2, and SSE2 worker wrappers share the same matrix-shape dispatch pattern:

- `N == 1`: dedicated narrow-output kernel.
- `N == 2`: dedicated two-column kernel.
- `M < 5`: dedicated small-row-count kernel.
- Otherwise: an architecture-specific main path.

The AVX-512 wrapper adds two further shape splits after the small-M check:

- `K < 9`: short-reduction kernel.
- For the remaining shapes, `N < 0xc0` (192) selects the medium-width path; `N >= 192` selects the large-width path.

Recovered callees:

| ISA | N=1 | N=2 | M<5 | K<9 / main small-K | Main |
|---|---|---|---|---|---|
| AVX-512 | `FUN_18015a9e0` | `FUN_18015b560` | `FUN_180159b60` | `FUN_180161630` | `FUN_180162da0` for N<192; `FUN_180163390` for N>=192 |
| AVX2 | `FUN_180169bf0` | `FUN_18016a710` | `FUN_180170ab0` | `FUN_18016d010` contains a K<9 path | `FUN_18016d010` then `FUN_180169810` for the general case |
| SSE2 | `FUN_180174ac0` | `FUN_180175600` | `FUN_180172860` | `FUN_1801746d0` dispatches N-blocks/tails | `FUN_1801746d0` delegates to `FUN_1801734a0`, `FUN_180174280`, `FUN_180173c10`, and `FUN_180176e30` |

The AVX-512/AVX2/SSE2 wrapper bodies establish these branch conditions and callee addresses. The AVX2 general dispatcher contains its own short-K (<9) path before delegating the general case to `FUN_180169810`. The SSE2 general dispatcher breaks N into 12-column groups, then optional 8-column, 4-column, and scalar-tail handlers. The inner-kernel bodies are being inspected separately; do not infer their exact vector width, instruction mix, alignment requirements, or rounding behavior from wrapper names alone.

## Output-column blocking and tail handling

The general-width workers split N into architecture-specific column tiles:

- AVX-512 `FUN_180163390`: processes 12-column blocks through `FUN_180162920`, then 8-column blocks through `FUN_1801623d0`, then a narrow tail. For a tail narrower than five columns it reuses the N=1 kernel `FUN_18015a9e0`; wider tails are sent through the 8-column helper with a partial-width descriptor.
- AVX2 `FUN_180169810`: processes 24-column blocks through `FUN_180168dd0`, then a 16-column remainder through `FUN_1801689f0`, then an 8-column remainder through `FUN_180169220`, and finally a tail through `FUN_18016c500`.
- AVX2 short-K path `FUN_18016d010`: when `K < 9` and `beta == 0`, it uses `FUN_1801684d0` for 24-column chunks and a scalar loop for remaining columns. Other beta cases fall through to the general worker.
- SSE2 `FUN_1801746d0`: processes 12-column blocks through `FUN_1801734a0`, then an 8-column remainder through `FUN_180174280`, a 4-column remainder through `FUN_180173c10`, and the last 1–3 columns through `FUN_180176e30`.

These block widths are directly visible in pointer increments (`0x30`, `0x20`, `0x60`, `0x40`, `0x20`, `0x10` bytes) and loop divisors. They describe output-column blocking, not vector register width. Exact inner helper instruction mixes and alignment constraints remain separate questions.

## Nested tile helpers

The AVX-512 column helpers are themselves row-tiled. `FUN_180162920` advances the A and C row pointers by eight leading-dimension strides per iteration and calls `FUN_180161d30`; its remaining 1–7 rows are dispatched through size-specific helpers (`FUN_180161c60`, `FUN_180156840`, `FUN_180156c90`, `FUN_180156e90`, `FUN_180157100`, `FUN_180157400`, `FUN_180157790`) and paired store/update helpers. `FUN_1801623d0` has a similar 8-row iteration and a 1–7-row switch, using `FUN_180159730` or `FUN_180157ba0` depending on its mode flag.

The AVX2 24/16/8-column helpers and SSE2 12/8/4-column helpers also delegate to lower-level row kernels. Their concrete instruction bodies are being isolated separately; the wrapper structure alone is not enough to conclude exact vector lanes, FMA use, or alignment.

## Confirmed vector instruction evidence

The latest low-level Ghidra export confirms architecture-specific arithmetic in representative inner helpers:

- AVX-512 `FUN_180161d30` loads three 64-byte vectors per iteration and uses `VBROADCASTSS` plus repeated `VFMADD231PS` operations to accumulate. Its output-update branch uses `VFMADD213PS` to combine the scaled accumulation with existing output values; the alternate branch scales and stores with `VMULPS`. This is a 512-bit ZMM FMA kernel, not merely a ZMM load/store wrapper.
- AVX-512 helper `FUN_180161c60` uses two ZMM accumulators (`ZMM3`, `ZMM4`) with `VFMADD231PS`; its output path uses `VFMADD213PS` when preserving/updating existing C, or `VMULPS` when writing the scaled result without the previous C contribution.
- AVX2 inner helper `FUN_18016bf50` processes FP32 values in 256-bit YMM vectors (eight lanes). Its loop broadcasts scalar operands with `VBROADCASTSS` and updates multiple YMM accumulators with `VFMADD231PS`. The decompiler shows a four-row unrolled body; this is a true fused multiply-add reduction path.
- AVX2 tail/helper `FUN_18016c500` uses masked YMM reads/writes (`VMASKMOVPS`) for partial output lanes. When the output-update flag selects accumulation, it masked-loads existing C, performs `VFMADD231PS`, and masked-stores the result. In the alternate overwrite branch it uses `VMULPS` and masked stores without loading the previous C value. Thus this helper contains both fused and non-fused branches, depending on output-update mode.
- SSE2 helper `FUN_180176910` loads 128-bit XMM vectors (four FP32 lanes), broadcasts scalar values with `SHUFPS`, and performs separate `MULPS` followed by `ADDPS` into its accumulators. This helper's accumulation is not fused.

These instructions imply different rounding behavior is possible between ISA variants: AVX-512's fused multiply-add rounds the product-plus-sum as one operation, whereas the shown SSE2 helper rounds the multiply and add separately. This is static instruction-level evidence for these specific helper functions only; it is not a proof that every kernel in an ISA family has identical behavior, nor a measured numerical comparison.

## AVX2 instruction-level follow-up

The direct instruction window at `0x18016c0a0` belongs to `FUN_18016bf50` and shows:

- three 256-bit YMM data loads at `0x18016c0a0`, `0x18016c0a5`, and `0x18016c0ab`;
- a scalar broadcast at `0x18016c0b0`;
- three consecutive `VFMADD231PS` updates at `0x18016c0b7`, `0x18016c0bc`, and `0x18016c0c1`;
- further broadcast/FMA updates immediately following.

The AVX2 tail branch at `0x18016cf61` corresponds to `param_5 == 0` in `FUN_18016c500`: it masked-loads the prior C value using `VMASKMOVPS`, computes `alpha * partial_sum + C` with `VFMADD231PS`, and masked-stores the result. The alternate branch beginning at `0x18016cf49` corresponds to `param_5 != 0`: it computes `alpha * partial_sum` with `VMULPS` and masked-stores without reading prior C. The scalar remainder in the same function uses the same distinction (`sum + C` versus overwrite), so the flag contract is consistent across vector and scalar tail code.

Consequently, the earlier shorthand “AVX2 FMA still pending” is superseded: FMA is confirmed in the main AVX2 row helper and in the accumulation branch of its partial-width helper. This does not imply every AVX2 microkernel uses FMA.

## AVX2 24-column worker flag propagation

`FUN_180168dd0` is the AVX2 24-column helper. It iterates the row dimension in groups of four and calls `FUN_18016bf50` with the same output-update byte (`FUN_180168dd0` argument `param_4` becomes `FUN_18016bf50` argument `param_9`). The child worker's store branch is:

- `param_9 == 0`: scale each accumulated result by its alpha argument and add the existing C value;
- `param_9 != 0`: scale the accumulated result and overwrite C.

This matches the `param_5` contract recovered independently in `FUN_18016c500`. The AVX2 24-column path therefore propagates one consistent add-versus-overwrite flag through its 4-row microkernel calls.

## Origin of the AVX2 output-update flag

The flag is prepared by the AVX2 general dispatcher `FUN_180169810`; it is not a direct copy of the floating-point GEMM beta argument.

The decompiled function shows this sequence:

1. If `beta == 0`, it sets two internal booleans that mark the first reduction slice for overwrite.
2. If `beta != 0` and `beta != 1`, it scales the existing output C buffer by beta before entering the reduction-slice loop.
3. For each reduction slice, it sets the helper flag to nonzero only when both conditions hold: beta was zero and the slice offset is zero.
4. It passes that byte to `FUN_180168dd0` as `param_4`. The helper forwards it unchanged to each four-row `FUN_18016bf50` call.

The resulting behavior is the standard GEMM beta contract expressed through a per-slice store mode:

| beta | Initial C handling | First reduction slice | Later reduction slices |
|---|---|---|---|
| `0` | No prior-C scaling | Overwrite C | Accumulate into C |
| `1` | Leave C unchanged | Accumulate into C | Accumulate into C |
| Other | Scale C by beta once | Accumulate into C | Accumulate into C |

This resolves the earlier register-level uncertainty. The `TEST R8B` / `TEST R12D` sequence at `0x18016997e–0x180169986` tests the dispatcher’s local “beta-is-zero” state and the current reduction-slice offset, respectively; it does not test the original third function argument or compare beta directly at the callsite. A nonzero output flag means overwrite in the child helper, while zero means add to the current C value.

The reduction-slice interpretation is supported by the dispatcher advancing the A pointer by one FP32 element per slice offset and the B pointer by its row stride (`param_8`) per offset. Its direct caller, `FUN_18016d010`, calls it at `0x18016d314` and places `0x100` in the twelfth stack argument (`[RSP+0x58])); this is the slice increment passed as `param_12`, so this call path processes K in 256-element chunks. This aligns with the independent 256-element K blocking recovered in the scalar worker, though it does not establish that every AVX2 callsite uses the same chunk size. This is static decompiler and instruction evidence; it is not a live DLL execution.

## AVX2 16-column helper flag propagation

`FUN_1801689f0` is the 16-column remainder helper selected after the 24-column blocks. Its recovered prototype identifies argument 4 as a byte-sized output-update flag. For each four-row group it calls `FUN_18016bae0` and passes `param_4` unchanged as the child helper's corresponding flag argument.

The remaining-row path makes the store semantics explicit across all 16 output columns:

- `param_4 == 0`: multiply the accumulated result by `param_3` and add the existing C values;
- `param_4 != 0`: multiply the accumulated result by `param_3` and overwrite C without reading the previous values.

The dispatcher callsite at `0x180169ab6` prepares the fourth argument from the same local byte (`BPL`) used for the 24-column call at `0x180169a25`. Thus the 24-column and 16-column AVX2 routes share the same beta/K-slice store-mode decision. The four-row inner function `FUN_18016bae0` is the next lower-level target for confirming its arithmetic instructions; this result establishes flag propagation and output semantics, not its exact SIMD instruction mix.

## AVX2 8-column remainder kernel

`FUN_180169220` is selected for an 8-column remainder after the 24-column and 16-column blocks. Its recovered prototype exposes `param_4` as the byte-sized output-update flag, received in `R9B` and saved at function entry.

The complete 342-instruction body confirms:

- Main path: four YMM accumulators (`YMM2`–`YMM5`), each holding eight FP32 output lanes for one row, so the main tile covers four rows by eight columns.
- Reduction: scalar A values are broadcast with `VBROADCASTSS`, B vectors are loaded with `VMOVUPS`, and all four accumulators are updated with repeated `VFMADD231PS`.
- Row remainder path: a single YMM accumulator is used for each remaining row and also updated with `VFMADD231PS`.
- Overwrite mode (`param_4 != 0), branch at `0x1801695a5`): `VMULPS` scales the accumulator and `VMOVUPS` stores it without reading old C.
- Accumulate mode (`param_4 == 0), branch at `0x1801695d3`): `VFMADD213PS` combines the scaled accumulator with the existing C vector, followed by `VMOVUPS`.

Both the 24-column and 16-column callers prepare this helper's fourth argument from the same dispatcher-local byte (`BPL`); the 8-column call at `0x180169b1e` uses `MOVZX R9D, BPL` immediately before setup. The repeated callsite is visible in the AVX2 worker reached from `FUN_18016d010` as well. Thus the 8-column remainder uses the same beta/K-slice overwrite-versus-accumulate mode as the wider AVX2 tiles.

## SSE2 8-column remainder helper

`FUN_180174280` is the 8-column SSE2 remainder helper. The full 259-instruction body shows two 128-bit XMM accumulators (`XMM2` and `XMM3`) per active row, covering eight FP32 output columns.

- The reduction loop loads 128-bit vectors with `MOVUPS`, broadcasts scalar A values with `SHUFPS`, and performs separate `MULPS` then `ADDPS` operations into the two accumulators.
- The remaining-K scalar iteration still multiplies each 4-lane B vector with `MULPS` and adds it with `ADDPS`.
- No FMA instruction appears in the complete function body.
- Output flag at `[RSP+0x108]`: nonzero selects overwrite (`MULPS` + `MOVUPS`, no previous-C load); zero loads existing C and performs separate `MULPS` + `ADDPS`.

The helper therefore shares the SSE2 12-column path's separate multiply/add arithmetic and the same per-tile overwrite/accumulate flag contract. It confirms that the 8-column SSE2 remainder does not use FMA.

## SSE2 4-column remainder helper

`FUN_180173c10` is the 4-column SSE2 remainder helper. Its complete 412-instruction body shows:

- Main path: four rows are accumulated together in `XMM2`–`XMM5`; each XMM register holds the four FP32 values for one output row.
- Reduction: B is loaded with `MOVUPS`; scalar A values are broadcast using `SHUFPS`; the accumulation uses separate `MULPS` then `ADDPS`.
- Remaining-row path: a single XMM accumulator (`XMM3`) is used with the same separate multiply/add sequence.
- No FMA instruction appears in the complete body.
- Output flag at `[RSP+0xe8]`: nonzero selects overwrite (`MULPS` + `MOVUPS`, without loading old C); zero loads old C and applies separate `MULPS` + `ADDPS`.

This confirms the 4-column SSE2 remainder follows the same arithmetic and store-mode convention as the previously inspected 12- and 8-column SSE2 helpers. All three inspected SSE2 width handlers use non-fused multiply/add operations.

## SSE2 12-column main helper

`FUN_1801734a0` is the 12-column SSE2 helper. The complete 1,892-byte function body was exported and inspected.

- Main path: four output rows are processed together. Each row's 12 FP32 columns are held in three 128-bit XMM accumulators (four lanes each).
- Reduction: three XMM vectors are loaded for the 12 B values; each A scalar is broadcast with `SHUFPS`. The products are accumulated with separate `MULPS` and `ADDPS` instructions. No FMA instruction appears in the function body.
- Remaining rows: the tail path uses three XMM accumulators and the same separate `MULPS` + `ADDPS` sequence.
- Output flag: `param_4 == 0` loads existing C, scales the partial result, then adds it using separate multiply and add instructions; `param_4 != 0` scales the result and stores it without reading previous C.

This extends the previously confirmed SSE2 behavior in `FUN_180176910`: these inspected SSE2 helpers use separate multiply/add operations, unlike the FMA-based AVX2/AVX-512 helpers examined so far. This is limited to the named functions; it does not yet prove every SSE2 kernel has the same instruction mix.

## SSE2 8-column remainder helper

`FUN_180174280` is the 8-column remainder helper selected by the SSE2 dispatcher after its 12-column blocks. Its complete 259-instruction body confirms:

- Four-row main path: two 128-bit XMM accumulators (`XMM2`, `XMM3`) each hold four FP32 lanes, covering eight output columns per row group.
- Reduction: B vectors are loaded with `MOVUPS`; A scalars are broadcast with `SHUFPS`; accumulation uses separate `MULPS` and `ADDPS` instructions.
- Remaining rows use the same two-XMM approach with separate multiply and add.
- Output mode is read from the saved byte flag at `[RSP+0x108]): nonzero scales and stores the partial result without loading old C; zero loads old C, performs separate multiply and add, then stores.

This confirms the SSE2 8-column route matches the add-versus-overwrite contract seen in its 12-column parent helper. No FMA instruction appears in this function body.

## AVX2 16-column four-row inner helper

`FUN_18016bae0` is the four-row inner helper called by the AVX2 16-column path `FUN_1801689f0`. Its recovered prototype places the output-update byte in `param_9`; the caller copies its own `param_4` into that argument unchanged.

The decompiled body maintains eight 32-byte accumulators, representing two 8-FP32 vectors for each of four rows. It processes the main row body in groups of four and handles fewer than four remaining rows through a separate tail path. Each row accumulates 16 output columns.

The complete raw instruction listing confirms the arithmetic directly:

- `0x18016bc00` / `0x18016bc06`: load two 256-bit YMM vectors containing 16 FP32 output values.
- `0x18016bc0c`: broadcast one scalar input with `VBROADCASTSS`.
- `0x18016bc13` through `0x18016bc51`: update the eight YMM accumulators with repeated `VFMADD231PS` operations.
- The same broadcast-plus-FMA pattern repeats across the four input rows and the reduction loop. The fewer-than-four-row remainder path at `0x18016bda1` also uses YMM FMA instructions, rather than switching to scalar arithmetic.

Its final output branch is explicit:

- `param_9 != 0`, branch beginning at `0x18016be42`: `VMULPS` scales each accumulator and `VMOVUPS` writes it to C without loading the previous C values.
- `param_9 == 0`, branch beginning at `0x18016beac`: `VFMADD213PS` combines the scaled accumulator with each existing C vector, then `VMOVUPS` stores the result.

This independently confirms that the 16-column helper obeys the same add-versus-overwrite contract as the 24-column worker and partial-width helper. The 16-column inner kernel is therefore confirmed as an AVX2 256-bit YMM FMA kernel in both its four-row main path and its remaining-row path. The output update itself uses FMA when adding existing C; the overwrite path uses a separate vector multiply followed by a store.

## Output-update flag in the AVX2 partial-width helper

The recovered C prototype for `FUN_18016c500` exposes `param_5` as a byte-sized flag. Its scalar result store is explicit:

- `param_5 == 0`: write `alpha * partial_sum + C_old`;
- `param_5 != 0`: write `alpha * partial_sum` without reading `C_old`.

The YMM tail assembly at `0x18016cf49` / `0x18016cf61` implements the same two modes with `VMULPS` for overwrite and `VMASKMOVPS` + `VFMADD231PS` for accumulation. This mapping is direct from the same function's C decompilation and disassembly; it is not inferred from the generic GEMM beta parameter naming.

## Relationship to conditional-projection FP16 path

The conditional-projection Q FP16 branch uses a separate routine, `FUN_180131220`, over a padded FP16 matrix and an FP32 vector, yielding one FP32 output per matrix row. The disabled-FP16 branch routes into the generic FP32 backend, whose worker ABI is full GEMM.

Thus, the generic branch is not simply an FP32 version of the same single-vector call. It is exposed through a more general matrix operation interface. The callsite adapters determine the actual M/N/K and leading dimensions; those arguments must be compared before claiming the two branches are mathematically equivalent for a particular shape.

## Verification boundary

- Static worker ABI and tiling/branch structure: recovered by Ghidra decompilation.
- Representative AVX-512 ZMM/FMA and SSE2 XMM multiply-add instruction sequences: confirmed in the named helpers above.
- AVX2 256-bit YMM FMA accumulation and masked partial-width FMA/overwrite branches: confirmed in the named helpers above.
- Full alignment requirements and every AVX2 helper's instruction mix: pending.
- Numerical equivalence between FP16 projection and generic FP32 GEMM: not established.
- Actual CPU path selected by a live S5API process: not observed.


## SSE2 1–3-column narrow-tail helper

`FUN_180176e30` is the narrow-tail helper reached after the SSE2 12-, 8-, and 4-column blocks. Its complete raw instruction body (2,131 bytes) confirms:

- The helper first packs/transposes the narrow B-side data into a stack buffer with a four-element padded K stride. The padding is zero-filled.
- The main output-row path processes four rows together, maintaining four XMM accumulators (`XMM2`, `XMM3`, `XMM7`, `XMM8`); each accumulator represents four FP32 reduction lanes for one output row.
- The K loop advances by four: `MOVUPS` loads, `MULPS`, then `ADDPS`. The four lanes are horizontally reduced using `SHUFPS`, `ADDPS`, `MOVHLPS`, and `ADDSS`.
- K remainder elements use scalar `MULSS` + `ADDSS`; remaining output rows also use scalar accumulation.
- No FMA instruction appears in this function body.
- Output flag `param_5`: zero adds the scaled partial sum to existing C; nonzero overwrites C without reading its old value.

This completes the inspected SSE2 column-tail family: 12 columns (`FUN_1801734a0`), 8 (`FUN_180174280`), 4 (`FUN_180173c10`), and 1–3 (`FUN_180176e30`). All four inspected helpers use separate multiply/add arithmetic rather than FMA. This conclusion applies to these named functions, not automatically to every function in the DLL.


## AVX-512 8-row inner helper: FUN_180159730

The complete 221-instruction body of `FUN_180159730` confirms this is an arithmetic kernel, not merely a row-block dispatcher. It is reached from the AVX-512 8-row path in `FUN_1801623d0`.

- The kernel maintains eight output-row accumulators, each represented by one ZMM register for the first 16 FP32 columns. When the active width exceeds 16, it maintains a second ZMM accumulator for columns 16–31. The register pairs are `ZMM28/ZMM21`, `ZMM29/ZMM5`, `ZMM22/ZMM16`, `ZMM23/ZMM17`, `ZMM24/ZMM18`, `ZMM25/ZMM19`, `ZMM26/ZMM20`, and `ZMM27/ZMM4`.
- Each ZMM register carries 16 FP32 lanes. The width masks are formed from the active width and applied with `KMOVW` plus masked `VMOVUPS`; the second vector is used only when the width is greater than 16.
- The reduction loop broadcasts each scalar row input with `VBROADCASTSS` and updates the row accumulators using `VFMADD231PS`. Both first- and second-vector accumulators use the same FMA pattern.
- Final output uses the saved byte flag: nonzero scales each accumulator with `VMULPS` and masked-stores it without reading old C; zero masked-loads old C and uses `VFMADD231PS` to accumulate the scaled result.
- The function ends with `VZEROUPPER`.

This establishes a 512-bit ZMM/FMA implementation for the 8-row inner tile, with masked support for partial column widths and a second 16-lane vector when the width exceeds 16. This is instruction-level static evidence; the DLL has not been executed to observe runtime dispatch.


## AVX-512 fixed 32-column helper: FUN_180157ba0

The complete 220-instruction body confirms a second 8-row AVX-512 arithmetic helper with a fixed two-vector output layout:

- It initializes 16 ZMM accumulators: two 512-bit vectors for each of eight output rows. Each vector contains 16 FP32 lanes, so the pair covers 32 columns per row.
- The reduction loop loads two 64-byte input vectors from the left-hand matrix for each K position, broadcasts one scalar from each of the eight output rows, and updates the corresponding accumulator pair with `VFMADD231PS`.
- The function does not form K1/K masks or branch on a partial column width. Both 16-lane vectors are loaded and stored unmasked; this is consistent with a full 32-column tile. The caller's selection/padding contract must be established before treating this as safe for arbitrary N.
- A nonzero saved mode byte selects overwrite: each accumulator is multiplied by the broadcast scale using `VMULPS` and stored. Zero selects accumulation: old C is loaded and combined with the scaled accumulator using `VFMADD213PS`.
- The function ends with `VZEROUPPER`.

Compared with `FUN_180159730`, this helper keeps all 16 accumulators in ZMM registers rather than spilling accumulator state to a large stack frame. Its observed body is a fixed-width 8-row × 32-column kernel. The exact caller-side dispatch condition remains to be traced; do not infer that condition from the helper body alone.


### Caller-side selection for FUN_180157ba0

The raw body of `FUN_1801623d0` resolves the direct call condition:

- At entry, the dispatcher tests `R9B` at `0x18016242c`. A zero value jumps over the `FUN_180157ba0` call loop to the alternate path.
- For nonzero `R9B`, it computes a loop count from the value originally loaded from `[RSP+0xd8]` (the saved incoming `EDX)): `(8*EDX - 1) >> 3 + 1`, equivalent to EDX for positive EDX.
- Each loop iteration calls `FUN_180157ba0` at `0x1801624a4`, advancing the left and right matrix pointers by the per-iteration strides saved at `[RSP+0x60]` and `[RSP+0x58]`.
- The zero-`R9B` path instead reaches the `FUN_180159730` call loop at `0x1801626d9`.

Thus, the fixed 32-column helper is selected by the dispatcher's nonzero `R9B` mode branch, while the masked variable-width helper is selected by the zero-`R9B` branch. The exact semantic meaning of this mode byte is not established by these instructions alone.

## AVX-512 alternate 8-row helper: FUN_180157ba0

The complete 220-instruction body confirms another ZMM/FMA arithmetic helper associated with the AVX-512 8-column dispatch family.

- It loads two adjacent 64-byte vectors from the row-side input when the active width is greater than 16; for widths up to 16, the second vector is zeroed.
- The first vector is loaded with a width-derived K1 mask. The optional second vector uses a separate mask derived from width - 16.
- The reduction loop broadcasts scalar values from the other input and updates 16 ZMM accumulators with VFMADD231PS. These form eight paired output accumulators: one 16-lane vector for columns 0–15 and, when needed, a second for columns 16–31.
- The output flag selects overwrite versus accumulation. Overwrite scales the accumulators with VMULPS and stores them; accumulation loads old C and uses VFMADD213PS.
- This is instruction-level evidence for a distinct AVX-512 arithmetic implementation with eight paired output vectors. Its exact relationship to FUN_180159730 should be described through the caller's branch conditions, not assumed from the shared vector width alone.
### Caller branch relation for the two AVX-512 8-row helpers

The raw dispatcher body of FUN_1801623d0 resolves their immediate selection: it tests R9B at 0x18016242c. A zero value branches to the FUN_180159730 path (0x18016264f); a nonzero value enters the loop that calls FUN_180157ba0 at 0x1801624a4. The nonzero path iterates the helper over its computed block count, advancing the two input pointers by their respective strides. Therefore the two helpers are alternate layouts/modes selected by this flag, not simply consecutive width tiles. The semantic meaning of R9B is not established by this dispatcher alone.
### Parent worker propagation: FUN_180163a60 -> FUN_180163390 -> FUN_1801623d0

The AVX-512 worker body adds the surrounding dispatch condition. FUN_180163a60 compares the N argument in EDX with 0xC0 (192) after handling N=1, N=2, M<=4, and K<=8 special cases. For N >= 192 it calls FUN_180163390; for N < 192 it calls FUN_180162da0.

In FUN_180163390, the 8-column/remainder dispatcher calls FUN_1801623d0 at 0x180163754. Immediately before the call it executes MOV R9B, 0x1. Since R9B is the fourth integer argument register under the Windows x64 ABI, this call unambiguously supplies a nonzero fourth-argument flag. FUN_1801623d0 tests that flag and takes its nonzero branch, which invokes FUN_180157ba0 for the main row blocks. Thus the normal N >= 192 AVX-512 worker route shown here selects FUN_180157ba0, not FUN_180159730.

The zero-flag route to FUN_180159730 remains a valid branch inside FUN_1801623d0, but this particular call site does not exercise it. The flag's higher-level semantic name (for example, transpose/layout mode) is not proven by the instructions examined so far.

### Direct-call inventory for FUN_1801623d0 (Ghidra caller-reference pass)

The caller-reference pass seeded with FUN_1801623d0 recovered two in-image code callers and four direct call sites. It also reports one DATA reference at 0x180a5e62c with no decoded instruction window; that data reference is not evidence of another executed call.

| Caller | Call site | R9B immediately before call | Selected dispatcher branch |
|---|---:|---|---|
| FUN_180162da0 | 0x18016309f | 1 (MOV R9B, 1 at 0x18016306e) | FUN_180157ba0 |
| FUN_180162da0 | 0x18016337b | 0 (XOR R9D, R9D at 0x18016335d) | FUN_180159730 |
| FUN_180163390 | 0x180163754 | 1 (MOV R9B, 1 at 0x180163749) | FUN_180157ba0 |
| FUN_180163390 | 0x1801639b9 | 0 (XOR R9D, R9D at 0x180163960 on this path) | FUN_180159730 |

The zero-mode call in FUN_180163390 is reached from the residual-row handling block: after the main 8-row loop, the code tests the remaining row count and enters the 0x180163958 block when it is greater than four. That block explicitly clears R9D before calling FUN_1801623d0. The zero-mode call in FUN_180162da0 is likewise an explicit clear at 0x18016335d, not an inference from a missing register write.

This corrects the earlier narrow conclusion that the observed FUN_180163390 route always uses the nonzero mode: its main-loop call at 0x180163754 uses mode 1, but its separate residual-row call at 0x1801639b9 uses mode 0. Both dispatcher branches are therefore exercised by direct code call sites in the analyzed image. The meaning of the mode byte remains unresolved; the established fact is only its control of the FUN_180157ba0 versus FUN_180159730 helper selection.

Evidence boundary: this inventory covers Ghidra's recovered direct code references plus the reported data reference. It does not prove that no additional indirect/function-pointer route exists elsewhere in the DLL. All conclusions remain static; no live DLL execution has been performed.


### Resolving DATA reference 0x180a5e62c: PE runtime-function metadata, not an indirect-call table

The expanded Ghidra dump identifies the object at 0x180a5e62c as `_IMAGE_RUNTIME_FUNCTION_ENTRY`. Its first 12 bytes decode as three little-endian 32-bit RVAs:

- `BeginAddress = 0x1623d0`
- `EndAddress = 0x16291c`
- `UnwindInfoAddress = 0x1be0b0`

The begin RVA maps exactly to the image address 0x1801623d0, the AVX-512 dispatcher being investigated. This is the Windows x64 PE exception/unwind metadata record describing that function's code range and unwind information. Ghidra reports no direct data references to this record's starting address. Consequently, the previously noted DATA reference at 0x180a5e62c is not evidence of a function-pointer slot or an additional indirect caller; it is runtime-function metadata associated with FUN_1801623d0.

This closes the specific 0x180a5e62c lead. It does not establish that no other indirect call sites exist elsewhere in the DLL; the four recovered direct call sites remain the confirmed caller inventory. Static analysis only; no vendor DLL execution.


The 0x180a5e62c inspection was generated by Ghidra workflow run 48283799866 (successful; artifact `VEA-S5API-model-object-tree`, SHA-256 `ad8fa26053d6783649f4db36e1d310f2f5d5a945c9891e519d7a1d13962ed865`). The raw 64-byte window and Ghidra's `_IMAGE_RUNTIME_FUNCTION_ENTRY` classification are retained in that artifact for reproducibility.


### Exact zero-mode condition in FUN_180163390

The complete raw instruction body narrows the zero-mode call at 0x1801639b9 to the residual-row path. After the main 8-row block loop, the function tests the remaining row count in R14D at 0x18016377c. A non-positive remainder exits; a positive remainder is compared with four at 0x180163788. Values greater than four branch to 0x180163958, where R9D is explicitly cleared at 0x180163960 and FUN_1801623d0 is called at 0x1801639b9. Remainders of one through four take the separate narrow-row handling path beginning at 0x180163792 instead.

Correction: R14D is derived from the original EDX argument, which is N in the GEMM worker ABI, so this is a residual-column-width test, not a residual-row-count test. Before the branch, the dispatcher removes its repeated 48-column blocks and rounds the remaining width down by 32; R14D then holds the remaining tail width (0–31). Consequently, the zero-R9B call at 0x1801639b9 is used when the remaining tail width is 5–31. Widths 1–4 take the separate narrow-column path beginning at 0x180163792; a zero remainder exits. The nonzero-mode call at 0x180163754 handles the repeated 32-column section. This interpretation follows the GEMM ABI and the arithmetic on EDX/R14D; it is not a row-count condition.


### FUN_180162da0 caller comparison: full 32-column blocks versus tail

The two direct calls from FUN_180162da0 show the same broad mode split, but with a different loop layout from FUN_180163390:

- At 0x180162f9f–0x180162fb6, the caller derives a 32-column-aligned width in EDX and stores the remainder in R14D (`R14D = original width - aligned width`).
- For the aligned portion, it computes the number of 32-column iterations as `((EDX - 1) >> 5) + 1` at 0x180163049–0x180163052. Each iteration explicitly sets `R9B=1` at 0x18016306e and calls FUN_1801623d0 at 0x18016309f.
- After those iterations, the tail path at 0x18016332e advances the relevant pointers by the aligned width, passes the residual width from R14D as a stack argument, explicitly clears R9D at 0x18016335d, and calls FUN_1801623d0 at 0x18016337b.

Thus FUN_180162da0 uses mode 1 for each full 32-column block and mode 0 for the final sub-32-column tail. This confirms that the R9B mode is selected by the caller's tile/tail decomposition in this path; it does not establish a universal semantic label for the flag across all callers. The instruction ranges above are static Ghidra disassembly evidence; the DLL has not been executed.


### AVX-512 helper memory-width comparison: FUN_180157ba0 versus FUN_180159730

The complete raw instruction bodies distinguish the two helpers selected by the R9B mode in FUN_1801623d0:

- **FUN_180157ba0 (R9B nonzero branch):** it loads two consecutive 64-byte ZMM vectors from the input row at offsets 0 and 0x40 (0x180157c92 and 0x180157c99). Its output paths likewise write both full ZMM vectors for each output row. There are no opmask (K) predicates on these loads or stores. The helper therefore operates on a complete 32-FP32-column tile (16 lanes per ZMM), with no partial-width masking in this function.
- **FUN_180159730 (R9B zero branch):** it derives a low-lane mask in EBX from the requested width (R10D) and, only when the width exceeds 16, a second mask in R11D (0x1801597a5–0x1801597d8). Input loads use KMOVW and zero-masked VMOVUPS (0x1801598d3–0x1801598ed); output stores use the same masks (0x180159aa8–0x180159ac9 and 0x180159ae0–0x180159b15). The second ZMM half is skipped when the width is 16 or less. This is the variable-width tail implementation for widths below 32.

Both helpers use ZMM arithmetic and VFMADD231PS in their reduction loops. Their output update modes are also structurally parallel: one path multiplies the accumulated result by the scalar and overwrites C (VMULPS + store); the other loads existing C and applies FMA before storing (VFMADD213PS in FUN_180157ba0; masked load/FMA/store in FUN_180159730). This distinction is separate from the R9B dispatch mode: R9B selects full-tile versus tail helper, while the helper's own saved byte controls overwrite versus accumulate behavior.

This instruction-level comparison supports the caller observations above: mode 1 is used for full 32-column tiles, and mode 0 for the final sub-32-column tail. Evidence is the Ghidra raw instruction export from successful workflow run 48283799866, artifact VEA-S5API-model-object-tree; static analysis only, no DLL execution.


### Exact lane-mask construction in FUN_180159730

The raw instructions at 0x1801597a5–0x1801597d8 construct two independent 16-bit lane masks from the helper's width argument R10D:

- For `R10D < 16`: `EBX = (1u << R10D) - 1`; `R11D = 0`.
- For `R10D == 16`: `EBX = 0xffff`; `R11D = 0`.
- For `R10D > 16`: `EBX = 0xffff`; `R11D = (1u << (R10D - 16)) - 1`.

The first mask gates columns 0–15. If the width is greater than 16, the second mask gates columns 16 onward. The same masks are used for input-vector loads and output C loads/stores, so inactive lanes are zeroed on masked loads and are not written on masked stores. This establishes the helper's lane-level behavior for widths up to 32; the dispatcher/caller decides which widths reach this helper versus the separate narrow-width helper family.

Correction/qualification: the earlier summary described FUN_180159730 as the variable-width tail helper for widths below 32. That remains true for its use in the dispatcher, but its own mask-generation code supports any positive width through 32, including 1–4; those narrow widths are ordinarily routed around it by the enclosing dispatcher. Do not infer the caller's width threshold solely from the helper's mask capability.



### Dispatcher structure correction: do not equate R9B mode with column full-tile versus tail

A closer read of the complete FUN_1801623d0 body shows that the earlier interpretation of R9B as a full-32-column versus sub-32-column selector was too strong and is withdrawn. The dispatcher has a separate decomposition controlled by its stack arguments:

- `param_6` is multiplied by eight, and the resulting positive count is processed in an 8-unit loop. Each iteration calls one of the 8-row helper functions and advances the A/C pointers by `8 * lda * sizeof(float)` and `8 * ldc * sizeof(float)` respectively.
- `param_7` is independently tested for positivity and dispatched through a seven-way switch (values 1–7) to the corresponding residual helper. In the nonzero-R9B branch the residual family is `FUN_180161c60`, `FUN_180156840`, `FUN_180156c90`, `FUN_180156e90`, `FUN_180157100`, `FUN_180157400`, `FUN_180157790`; in the zero-R9B branch it is `FUN_180158030`, `FUN_180158170`, `FUN_1801586f0`, `FUN_180158990`, `FUN_180158c70`, `FUN_180158fb0`, `FUN_180159340`.
- Therefore, the 1–7 switch is an explicit residual dimension handled by dedicated helpers, while the 8-unit loop handles full groups. The raw body alone does not establish that this is a column-width decomposition; pointer increments are consistent with advancing rows by eight using the supplied leading dimensions.

The earlier statement that R9B universally means “full 32-column block” (1) versus “final sub-32-column tail” (0) is not established by this dispatcher and should not be used as a semantic label. The confirmed fact remains: R9B selects between two distinct 8-unit and residual helper families. The separate mask logic inside FUN_180159730 describes that helper's own vector-lane behavior, not by itself the meaning of R9B. Caller-side argument mapping is required before assigning a higher-level semantic name to the mode.

This correction supersedes the prior prose that described the R9B mode as the full-column/tail selector. Static Ghidra evidence only; no live DLL execution.


### Caller argument mapping confirms FUN_1801623d0 decomposes M rows, not N columns

The stack-argument setup at the FUN_180163390 call site resolves the two trailing dispatcher parameters. Under the Windows x64 ABI, arguments five onward are passed at caller `[RSP+0x20]`, `[RSP+0x28]`, `[RSP+0x30]`, etc. At the call to FUN_1801623d0 at 0x180163754:

- `[RSP+0x28]` is populated from R9D, which was loaded from the caller's saved `[RSP+0x7c]` value. That value was computed at 0x18016356e–0x18016357a as `(M + 7) >> 3`, i.e. the number of 8-row groups.
- `[RSP+0x30]` is populated from R8D, which was computed at 0x18016358a–0x180163595 as `M - 8 * ((M + 7) >> 3)`, i.e. the signed residual needed to complete the 8-row grouping (0 when M is divisible by 8; otherwise a negative value under this particular round-up representation). The dispatcher tests this parameter for positivity, so confirm signedness and the caller's surrounding normalization before interpreting negative values as a residual count.

More directly, the dispatcher itself multiplies its sixth parameter by eight and iterates that many times, while its seventh parameter is tested and used to select one of seven residual helper cases. The first four register arguments include the GEMM dimensions/addresses; the stack parameters therefore describe the row partition supplied by this caller. This rules out treating these two parameters as N/column-width values.

Important nuance: the arithmetic in FUN_180163390 uses a rounded-up group count and a complementary value; the precise meaning of the seventh argument's signed value should be verified against the dispatcher prologue/call ABI and the residual helper switch before assigning it a simple `M % 8` label. The established structural fact is that the dispatcher partitions the row dimension into 8-row groups plus a 1–7-row residual path, not column tiles.

This supersedes any earlier interpretation of `param_6` / `param_7` as column counts. R9B remains an independent mode selecting one of two row-helper families; its semantic purpose is still not established. Static disassembly only.


### Further caller check: FUN_180163390 does not prove a positive 1–7 row remainder

A stricter ABI/data-flow check adds an important qualification to the previous row-partition description. At the FUN_180163390 call site 0x180163754, the dispatcher stack arguments are set as follows (Windows x64 caller stack slots, relative to RSP immediately before CALL):

- `[RSP+0x28]` (dispatcher argument 6) receives `R9D`, computed from `M` as `(M + (M & 7)) >> 3` in the preceding sequence. For positive M this is the rounded-up count of 8-unit groups.
- `[RSP+0x30]` (dispatcher argument 7) receives `R8D`, computed as `M - 8 * argument6`. This is zero when M is divisible by eight and otherwise non-positive, not a positive 1–7 remainder.
- In FUN_1801623d0, argument 6 is multiplied by eight and drives the repeated 8-unit path. Argument 7 is tested with `JLE` before the residual switch; therefore this particular caller's non-positive value skips that switch.

Consequently, the earlier wording that the FUN_180163390 caller supplies a conventional positive `M % 8` residual was incorrect. The dispatcher has a positive-only residual switch, but this caller passes a signed complement/padding value that does not enter it for ordinary positive M. The exact reason for this encoding, and whether another caller supplies a positive residual, must be determined from the separate FUN_180162da0 call path and the callee/helper argument contracts. Do not normalize this argument to `M % 8` without that evidence.

The safe conclusion at this point is limited: argument 6 controls the repeated 8-unit path; argument 7 controls an optional positive residual path. The first inspected caller (`FUN_180163390`) uses a rounded-up group count and a non-positive complement. Static instruction evidence only.


### FUN_180162da0 caller: exact dispatcher argument setup, semantics still unresolved

The second direct caller family was checked at both call sites in FUN_180162da0:

- At `0x18016309f`, `R9B=1`; stack arguments are `[RSP+0x20]=0`, `[RSP+0x28]=R11D`, `[RSP+0x30]=R10D`.
- At `0x18016337b`, `R9D=0`; stack arguments are `[RSP+0x20]=R14D`, `[RSP+0x28]=R11D`, `[RSP+0x30]=R10D`.

Thus both calls pass the same sixth/seventh stack values (`R11D`, `R10D`); the fifth stack value differs, and the `R9B` mode differs. This is useful separation: the 1–7 residual switch input is not being changed between these two calls. The snippets establish the call-site register/stack state, but do not yet establish what `R11D` and `R10D` mean in terms of M/N/K. Their definitions must be traced backward through the full FUN_180162da0 body before assigning row/column semantics. Do not infer that they are a conventional remainder pair from the call sites alone.

Together with the earlier FUN_180163390 call-site analysis, this means the two callers use different argument-generation schemes: FUN_180163390 computes its own rounded group/complement values, while FUN_180162da0 forwards pre-existing R11D/R10D values across both mode calls. The next required evidence is the complete FUN_180162da0 instruction body and the origin of those two registers.


### FUN_180162da0 fully resolves the R11D/R10D row-group encoding

The newly exported complete raw body of `FUN_180162da0` resolves the two registers passed as dispatcher arguments 6 and 7. At `0x180162f77–0x180162fa9`:

- `R15D` was copied from incoming `ECX` at `0x180162e3b`; in this worker's GEMM ABI this is M (row count).
- `EDX` is formed as `M & 7` (`CDQ` followed by `AND EDX,7`).
- `R11D = (M + (M & 7)) >> 3` using arithmetic shift (`SAR 3`).
- `R10D = M - 8 * R11D`.
- The values are saved at `[RSP+0x84]` and `[RSP+0x80]`, then forwarded at the AVX-512 dispatcher calls as `[RSP+0x28]=R11D` (argument 6) and `[RSP+0x30]=R10D` (argument 7).

This is not ordinary ceil-division plus a nonnegative modulo. Let `r=M mod 8` for positive M. The group count rounds to the nearest 8-row group boundary: `q=floor(M/8)`, then it adds one group only when `r>=4`. The signed correction is therefore `r` for `r=0..3`, and `r-8` for `r=4..7`; its range is -4..+3. The dispatcher's `JLE` before the residual switch means only corrections +1..+3 take the positive residual path. Corrections 0 and -4..-1 skip that switch, with the rounded group count already adjusted upward when the remainder is 4..7.

This explains the apparently unusual positive-only residual branch: it is paired with nearest-8 grouping, not conventional `M % 8` tail handling. It also corrects the prior description that called the group count rounded-up ceil(M/8): it is nearest-integer grouping with a signed correction. `FUN_180163390` has a separate call-site formula and should be evaluated independently rather than assumed to share this encoding.

The separate `R9B` flag still selects between two helper families, but this derivation does not identify its semantic purpose. Static instruction evidence only; no DLL execution.


### FUN_180162da0 derives the FUN_1801623d0 R9B mode flag locally

The complete instruction body shows the producer of the `R9B` value passed at callsite `0x18016309f`. This flag is not a direct copy of an ISA tier or a fixed caller option:

- At `0x180162e36`, `VUCOMISS XMM2,XMM8` compares the scalar previously broadcast from `[RSP+0x5b0]` against zero.
- If that scalar is zero and `R8D <= R9D` (`0x180162e67–0x180162e6a`), `BL` is set to 1; otherwise `BL=0`.
- Later, at `0x180162fee–0x180162ffc`, `BPL` is set to 1 only when `BL!=0` and the current row-block offset `R8D==0`.
- `MOVZX R8D,BPL` at `0x18016307d` then supplies the fifth register argument to `FUN_1801623d0`, whose `TEST R9B,R9B` chooses between its two helper families.

Therefore, at this callsite the mode flag is true only for the first row-block iteration and only when the compared scalar is zero and the initial row-block offset does not exceed the bound in `R9D`. It is false for later row-block iterations. The code also has a separate path that calls `FUN_1801623d0` at `0x18016337b` with `R9D=0`.

The scalar at `[RSP+0x5b0]` and bound in `[RSP+0x5c8]` have not yet been mapped confidently to named GEMM ABI parameters. Consequently, do not yet label this as beta-zero, alpha-zero, overwrite, or accumulation mode. The derivation above is an instruction-level fact; its higher-level numerical meaning remains open.


### FUN_180162da0 identifies the compared scalar as the C scaling factor (beta)

The stack layout at the function entry resolves the scalar/pointer trio used before GEMM dispatch. After the prologue's 8 pushes and `SUB RSP,0x528`, the original incoming stack arguments are shifted by `0x568`:

- `[RSP+0x5b0]` is incoming argument 9, a scalar float loaded into `XMM2` at `0x180162de5`.
- `[RSP+0x5b8]` is incoming argument 10, the pointer copied to `RSI` at `0x180162def`.
- `[RSP+0x5c0]` is incoming argument 11, the row stride copied to `R13D` at `0x180162df7`.

The function applies the scalar to the matrix addressed by argument 10, for `M` rows (`R15D` from `ECX`) and `N` elements per row (`R14D` from `EDX`), advancing rows by argument 11. If the scalar is zero, it clears the output rows with `FUN_180185196` (memset-like call). If the scalar equals the constant loaded from `0x18019d728`, it skips scaling; otherwise it multiplies each output element by the scalar (`VMULPS` / `VMULSS`) before the GEMM kernels run. This is the characteristic `beta * C` preconditioning step in `C = alpha*A*B + beta*C`, so incoming argument 9 is beta and argument 10 is C.

This resolves the earlier uncertainty about `XMM2`: the zero comparison at `0x180162e36` is a beta-zero test, and the comparison at `0x180162edc` is against the multiplicative identity (1.0f). Accordingly, the local mode predicate includes `beta == 0`, and the true mode sent to `FUN_1801623d0` selects the overwrite-style helper family for the first row block when the additional `K <= [entry+0x60]` condition also holds. The extra incoming argument at `[entry+0x60]` is not yet semantically named; do not remove that condition from the description.

The arithmetic role of beta is now established from direct output-matrix scaling/clearing, not inferred solely from a register name. Static analysis only; no live DLL execution.



### ABI ordinal correction: separate tile-family selector from beta/K-slice update flag

A re-check of the actual call setup at FUN_180162da0 callsite 0x18016309f corrects the register interpretation in the preceding subsection. Under the Windows x64 positional ABI, the call prepares:

- RCX = row-block width/count argument (EDI)
- RDX = the pointer argument
- R8D = BPL, the beta/K-slice update boolean
- R9B = 1, the dispatcher helper-family selector
- XMM1 = alpha
- stack arguments at +0x20/+0x28/+0x30 = additional dimensions/strides

Therefore BPL is **not** the R9B mode. R9B is explicitly set to 1 for this call; the beta-derived BPL flag is passed in R8D. At the second callsite 0x18016337b, R9D is cleared for the alternate helper-family path, while the beta/update flag is prepared separately.

The callee FUN_1801623d0 tests R9B to select between two distinct helper families. Its child helpers preserve the R8B update flag: nonzero means overwrite the output tile; zero means accumulate into existing C. The earlier wording that attributed the beta-derived predicate to R9B is withdrawn.

The additional bound loaded from [entry RSP+0x60] is the twelfth worker argument. FUN_180163a60 sets this argument to 0x100 immediately before calling FUN_180162da0/FUN_180163390 (0x180163b6a–0x180163bb9). Thus the predicate R8D <= R9D in FUN_180162da0 is K <= 256 for this AVX-512 worker entry. Combined with beta==0 and the first row-block offset, it determines whether the first reduction slice can overwrite C; it is independent of the R9B helper-family selector.

Cross-branch comparison: `analysis/model-object-tree` and `analysis/rnn-callsite-contract` retain the same baseline `v0_naive` row-major SGEMM contract and the same `vea_s5_gemm_row_major_f32` implementation; neither contains the later AVX-512 dispatch clarification. The newer `analysis/f16-cpuid-helper-step1` branch contains the ISA-dispatch investigation and is the branch updated here. No changes were made to `main` or `work/megpoid-runtime-integration`.

Static Ghidra evidence only; no live DLL execution.


### FUN_1801623d0 proves independent propagation of the output-update byte

The full raw instruction body and decompilation of FUN_1801623d0 establish the two control inputs independently:

- At entry, MOVZX EBX,R8B (0x1801623f6) saves the incoming R8B byte as the output-update flag.
- TEST R9B,R9B (0x18016242c) independently selects the helper family.
- In the R9B-nonzero branch, each full 8-unit iteration calls FUN_180157ba0; the caller restores the saved update byte into R8D at 0x18016248c. The residual switch similarly restores it into R8D before calls to FUN_180161c60 / FUN_180156840 / FUN_180156c90 / FUN_180156e90 / FUN_180157100 / FUN_180157400 / FUN_180157790.
- In the R9B-zero branch, each full 8-unit iteration calls FUN_180159730; the saved update byte is passed in R9D at 0x1801626b4. The residual switch likewise passes it in R9D to FUN_180158030 / FUN_180158170 / FUN_1801586f0 / FUN_180158990 / FUN_180158c70 / FUN_180158fb0 / FUN_180159340.

The child-call register differs because the two helper families have different argument layouts. Do not infer that the update flag changes meaning when it moves from R8D to R9D: it is the same saved BL value in both branches. This is direct instruction-level confirmation that R9B is the helper-family selector, while incoming R8B is the independent output-update flag.

Cross-branch review was also repeated against analysis/model-object-tree, analysis/rnn-callsite-contract, and analysis/megpoid-vsm-input-contract-step6. Their recent commit histories show ongoing model-object, RNN-callsite, and VSM event-boundary investigations, but none supersedes this newer AVX-512 dispatcher evidence. The row-major SGEMM contract remains consistent with the current branch. No files on those branches were modified.

Evidence source: successful Ghidra export artifact VEA-S5API-model-object-tree, raw FUN_1801623d0 body around 0x1801623f6–0x18016278a and decompilation at the function entry. Static analysis only; no live DLL execution.


### Residual one-row helper comparison: FUN_180161c60 vs FUN_180158030

A new Ghidra export includes the complete raw instruction body and decompilation of FUN_180158030. This permits a direct comparison with FUN_180161c60:

- FUN_180161c60 has no explicit logical-width argument. Its loop accumulates two ZMM vectors from two consecutive 64-byte input vectors, advances the input pointer by the supplied row stride, and writes two complete 64-byte output vectors. The update flag is saved from R8B; nonzero uses VMULPS plus full stores (overwrite), while zero uses VFMADD213PS with the old C vectors (accumulate).
- FUN_180158030 has an explicit width argument (param_2) and constructs two 16-lane masks. The first mask covers up to 16 FP32 elements; a second mask is formed only when width exceeds 16. Its K loop uses masked ZMM loads for the input vectors, broadcasts one scalar per K step, and accumulates with VFMADD231PS. Output stores are masked, so inactive lanes are not overwritten. The second output vector is touched only for width > 16.
- Its update flag is param_4: nonzero takes the VMULPS overwrite path; zero takes the old-C/FMA accumulation path. This matches the overwrite-versus-accumulate meaning already established for FUN_180161c60, despite the different positional register/argument layout.

The concrete difference established here is width handling: FUN_180161c60 is a fixed two-vector (32-FP32) path, whereas FUN_180158030 handles a variable width up to 32 with lane masks and preserves inactive output elements. Both are one-row residual helpers and both use AVX-512 FP32 FMA. This distinction is stronger and safer than assigning an unproven semantic name to the R9B helper-family selector. The new artifact's raw bodies are at FUN_180161c60 instructions near 0x180161c60 and FUN_180158030 instructions near 0x180158030; the latter decompilation also shows the two width masks and lane-preserving output updates.

Static Ghidra analysis only; no live DLL execution. The comparison documents these two 1-row residual helpers only and does not yet establish the full semantic reason for the two helper families.


### Residual two-row helper comparison: FUN_180156840 vs FUN_180158170

The completed Ghidra export confirms the same fixed-width versus variable-width split for the two-row residual pair:

- FUN_180156840 maintains four ZMM accumulators: two 512-bit vectors for each of two output rows. It iterates over K, broadcasts the corresponding scalar values, and uses VFMADD231PS. At the end it applies the broadcast scale and either accumulates into the existing four C vectors (param_3 == 0, VFMADD213PS) or overwrites them (param_3 != 0, VMULPS plus stores). No logical-width mask is constructed; the helper writes the full 32-FP32 width across both rows.
- FUN_180158170 explicitly accepts a logical width (`param_2`), builds one 16-lane bit mask and a second mask only for widths > 16, and maintains four ZMM accumulators for two rows by up to two 16-lane segments. Inactive input lanes are zeroed while vectors are assembled from scalar lane reads; the decompilation does not show AVX-512 masked-load instructions. Output updates are lane-selective: active lanes receive the new result, while inactive lanes retain their old C values. Width <= 16 skips the second vector for each row. It also uses VFMADD231PS for accumulation and VMULPS for overwrite.

Thus, the 2-row pair mirrors the 1-row pair at the algorithmic level: fixed 32-wide full-vector processing versus width-aware processing with explicit lane masking/preservation. Both are AVX-512 FP32 FMA paths and share the same overwrite-versus-accumulate contract.

Correction to the earlier one-row comparison wording: FUN_180158030 should not be described as using hardware masked ZMM loads. Its decompilation constructs lane-masked vectors by multiplying each scalar lane by a 0/1 mask, then preserves inactive output lanes with per-lane selection. The width-aware behavior is confirmed, but the mechanism is scalar lane assembly/selection rather than masked-load instructions.

Static Ghidra analysis only; no live DLL execution. The full two-row helper bodies were exported in workflow artifact 16275997833 from run 48290795569.


### Residual three-row helper comparison: FUN_180156c90 vs FUN_1801586f0

The Ghidra export for the three-row residual pair confirms the fixed-width / variable-width split continues:

- FUN_180156c90 is the primary-family fixed-width helper. It maintains six 512-bit accumulators (two vectors for each of three output rows). Each K iteration loads two 64-byte vectors from the corresponding B/output-width operand and broadcasts three scalar A values, updating the six accumulators with VFMADD231PS. At completion, it scales and writes all six vectors. `param_3 == 0` uses VFMADD213PS against existing C (accumulate); nonzero uses VMULPS and overwrites. It does not accept an explicit logical column-width parameter and processes the full 32-FP32 width.
- FUN_1801586f0 is the alternate-family width-aware helper. `param_2` defines a width from 1 to 32; it builds a low-16-bit mask and, only when width > 16, a second mask for the upper segment. It keeps six ZMM accumulators: three rows × one or two 16-lane segments. During K accumulation it assembles masked vectors lane-by-lane by multiplying each input lane by its 0/1 mask, then applies VFMADD231PS. It does not use AVX-512 masked-load instructions in the decompilation. On output, active lanes are updated and inactive lanes retain their previous C values. For widths <= 16 the upper segment is skipped. `param_4 == 0` accumulates using FMA with existing C; nonzero multiplies and overwrites active lanes.

This establishes the three-row pattern: the fixed helper is six full ZMM accumulators and full-width stores; the alternate helper is six ZMM accumulators with explicit width masks and inactive-lane preservation. Both use AVX-512 FP32 FMA, while the width-aware helper's masking is scalar lane assembly/selection rather than hardware masked loads.

Static Ghidra analysis only; the DLL was not executed. Source export: workflow run 48291382479, artifact 16279810197.


### Residual four-row helper comparison: FUN_180156e90 vs FUN_180158990

The completed Ghidra export confirms the same family split for four output rows:

- FUN_180156e90 maintains eight ZMM accumulators: two 512-bit vectors for each of four rows. In the K loop it reads two 64-byte input vectors and broadcasts four row scalars, applying VFMADD231PS to the eight accumulators. It has no explicit logical-width parameter and writes all 32 FP32 lanes for each row. At the output stage, `param_3 == 0` uses VFMADD213PS with the existing C vectors (accumulate); nonzero uses VMULPS and overwrites.
- FUN_180158990 also maintains eight ZMM accumulators, but accepts logical width `param_2`. It builds a low 16-lane mask and a second mask only for widths > 16. The K loop forms active vectors lane-by-lane using 0/1 mask multiplication and uses VFMADD231PS. It does not use AVX-512 masked-load instructions in the decompilation. Its output loop handles four rows, updates active lanes, and retains previous C values in inactive lanes. For widths <= 16 it skips the upper 16-lane segment. `param_4 == 0` accumulates with existing C using FMA; nonzero multiplies and overwrites active lanes.

The four-row pair therefore follows the established pattern: eight ZMM accumulators in both families, but full-width fixed processing in FUN_180156e90 versus explicit width handling and inactive-lane preservation in FUN_180158990. Both are AVX-512 FP32 FMA helpers.

Static Ghidra analysis only; no DLL runtime execution. Source export: workflow run 48291816287, artifact 16279800914.


### Residual five-row helper comparison: FUN_180157100 vs FUN_180158c70

The exported decompilation confirms the same pattern for five output rows:

- FUN_180157100 is fixed-width and uses ten ZMM accumulators (two vectors for each of five rows). Its K loop reads two 64-byte vectors and broadcasts five row scalars, applying VFMADD231PS to all ten accumulators. It has no logical-width argument; the final stage scales and writes all 32 FP32 lanes for each row. `param_3 == 0` uses VFMADD213PS with the existing C vectors (accumulate); nonzero uses VMULPS and overwrites.
- FUN_180158c70 is width-aware. It constructs a first 16-lane mask from `param_2` and a second mask only when `param_2 > 16`. It maintains ten ZMM accumulators (five rows × one or two 16-lane segments). During K accumulation, each input vector is assembled lane-by-lane by multiplying source lanes by mask bits, then accumulated with VFMADD231PS. No AVX-512 masked-load operation appears in the decompilation. The output stage iterates over exactly five rows; active lanes receive updated values and inactive lanes retain their old C values. When width <= 16 the upper segment is skipped. `param_4 == 0` performs FMA accumulation into C; nonzero performs overwrite on active lanes.

The five-row pair therefore extends the established pattern to ten ZMM accumulators: full 32-wide output in FUN_180157100 versus explicit width masks and inactive-lane preservation in FUN_180158c70. Both are AVX-512 FP32 FMA helpers.

Static Ghidra analysis only; no live DLL execution. Source export: workflow run 48292116487, artifact 16278851518.


### Residual six-row helper comparison: FUN_180157400 vs FUN_180158fb0

The six-row export confirms the fixed-width / width-aware split, but also exposes an implementation difference from the earlier variable-width helpers:

- FUN_180157400 maintains twelve ZMM accumulators (two 512-bit vectors for each of six output rows). Its K loop reads two full 64-byte input vectors, broadcasts six row scalars, and updates the twelve accumulators with VFMADD231PS. It has no logical-width parameter and writes all 32 FP32 lanes per row. The output stage uses VFMADD213PS with existing C when the saved update flag is zero; a nonzero flag takes VMULPS plus full stores (overwrite).
- FUN_180158fb0 also maintains twelve ZMM accumulators (six rows × one or two 16-lane segments) and accepts logical width in param_2. It builds a low-16-bit mask and a second mask only when width > 16. Unlike the earlier 1–5-row width-aware helpers, its K loop uses actual AVX-512 masked zeroing loads: KMOVW loads the masks into K1, followed by VMOVUPS ZMM1,{K1}{z} and, for widths > 16, VMOVUPS ZMM2,{K1}{z}. It then applies VFMADD231PS to the active segments. The output stage updates active lanes and retains the old C values for inactive lanes through per-lane selection; it skips the upper segment when width <= 16. The saved update flag selects accumulation versus overwrite, with the zero case using FMA against C and the nonzero case using multiplication before lane-selective stores.

The six-row pair therefore preserves the broad pattern (twelve ZMM accumulators; fixed full-width versus explicit width handling), but the width-aware input mechanism is not identical across row counts: FUN_180158fb0 uses hardware masked loads, whereas the previously examined 1–5-row alternate helpers assembled masked input vectors lane-by-lane. Do not generalize the earlier scalar lane-assembly mechanism to all residual widths.

Static Ghidra analysis only; no live DLL execution. Source export: workflow run 48292675791, artifact 16278981526.



### Residual seven-row helper comparison: FUN_180157790 vs FUN_180159340

The completed Ghidra export confirms the same fixed-width / width-aware split for seven output rows, completing the 1–7-row residual-helper matrix:

- FUN_180157790 maintains fourteen ZMM accumulators (two 512-bit vectors for each of seven output rows). Its K loop reads two full 64-byte input vectors, broadcasts seven row scalars, and updates all fourteen accumulators with VFMADD231PS. It has no logical-width argument and writes the full 32 FP32 lanes for each row. The output flag is param_3: zero uses VFMADD213PS with existing C (accumulate); nonzero uses VMULPS and full-width stores (overwrite).
- FUN_180159340 also maintains fourteen ZMM accumulators (seven rows × one or two 16-lane segments) and accepts logical width in param_2. It constructs a low-16-bit mask and a second mask only when width > 16. During K accumulation it assembles the active input lanes lane-by-lane using 0/1 mask multiplication, then applies VFMADD231PS. No AVX-512 masked-load instruction appears in its decompilation. At output, active lanes are updated and inactive lanes retain their prior C values; the upper segment is skipped for widths <= 16. Its output flag is param_4: zero accumulates with FMA against C; nonzero multiplies and overwrites active lanes.
- The seven-row width-aware helper therefore follows the 1–5-row masking implementation, not the six-row helper's hardware masked-zeroing loads. The distinction is per helper body; do not generalize one width-aware load strategy across all row counts.

Across the complete residual family, the fixed-width helpers use 2, 4, 6, 8, 10, 12, and 14 ZMM accumulators for 1–7 rows respectively. Their paired width-aware helpers preserve the same accumulator counts while restricting active columns to a maximum of 32 FP32 lanes. The width-aware input mechanism is scalar lane assembly/selection for rows 1–5 and 7, and AVX-512 masked zeroing loads for row 6. All fourteen helpers use AVX-512 FP32 FMA in their reduction loops; output-update mode selects accumulation versus overwrite.

Static Ghidra analysis only; no live DLL execution. Source export: workflow run 48293178364, artifact 16279792819.


### FUN_1801623d0 residual case-7 argument mapping

The complete decompilation of FUN_1801623d0 confirms how the seven-row pair is reached and how its output-update flag is preserved:

- The dispatcher first handles full 8-row groups. For a positive residual row count (param_7), it advances the A and C pointers past those full groups, then switches on the residual count 1–7.
- When the family selector (param_4, corresponding to the dispatcher's R9B input) is zero, case 7 calls FUN_180159340. The call argument order places the dispatcher's output-update byte (param_3, corresponding to R8B) in the child's param_4 position.
- When the family selector is nonzero, case 7 calls FUN_180157790. Its call argument order places the same output-update byte in the child's param_3 position.
- The same argument-position shift is used for the other residual widths in the two helper families. It reflects their different function signatures, not a change in flag meaning.

Thus the seven-row helper comparison is connected to the actual dispatcher switch: residual row count selects the helper size, the independent family selector chooses fixed-width versus width-aware implementation, and the output-update byte is forwarded independently to either child. Static Ghidra decompilation only; no live DLL execution.


### AVX-512 full eight-row kernel comparison: FUN_180157ba0 vs FUN_180159730

The complete raw instruction bodies from Ghidra establish the full eight-row pair:

- FUN_180157ba0 is the fixed-width kernel. It maintains sixteen ZMM accumulators (eight rows × two 16-lane vectors). Each K iteration loads two full 512-bit input vectors, broadcasts one scalar per output row, and applies sixteen VFMADD231PS operations. It has no logical-width argument; the two vector segments cover all 32 FP32 columns. Its output flag is saved from R8B. A zero flag takes the VFMADD213PS path against existing C; a nonzero flag takes VMULPS followed by full-width stores.
- FUN_180159730 is the width-aware kernel. It also maintains sixteen ZMM accumulators, but stages them in aligned stack storage. Its width comes from EDX/R10D. It builds a first 16-lane mask (all lanes when width >= 16, otherwise (1 << width) - 1) and, only when width > 16, a second mask for width - 16. Each K iteration uses KMOVW plus VMOVUPS {K1}{z} to load the active part of the first input vector; it loads the second vector with a second mask only when width > 16, otherwise the second vector is zero. Eight row broadcasts feed the first-segment accumulators, and feed the second-segment accumulators only when width > 16.
- FUN_180159730 uses the low mask and optional high mask on output stores as well. With a nonzero update flag (R9B), it scales each accumulator by alpha and uses masked stores, preserving inactive C lanes. With a zero update flag, it masked-zero-loads the active C lanes, performs VFMADD231PS with the corresponding accumulator and alpha, then masked-stores the active lanes. The upper segment is skipped when width <= 16. This is lane-preserving accumulation/overwrite without reading or writing inactive output lanes.
- The width-aware function's stack staging and repeated accumulator spill/reload traffic are visible in the raw body; this is a material implementation difference from FUN_180157ba0's register-resident accumulator path. Do not infer a performance conclusion without benchmarking.

The dispatcher FUN_1801623d0 invokes FUN_180157ba0 for the nonzero R9B family and FUN_180159730 for the zero R9B family in the full eight-row loop. The same R8B output-update flag is forwarded to both. The pair is therefore the full-eight-row counterpart to the fixed-width and width-aware 1–7-row residual families. Static Ghidra analysis only; no live DLL execution. Source: workflow run 48293178364, artifact 16279792819.


### Full eight-row dispatcher argument mapping

FUN_1801623d0's decompilation provides the exact full-row call mapping:

- `param_4 == 0` selects the width-aware family and calls FUN_180159730 with `(param_1, param_5, param_2, param_3, ...)`. Thus the child's second argument (EDX) receives `param_5` as logical column width, and its fourth argument (R9B) receives the dispatcher's `param_3` output-update flag.
- `param_4 != 0` selects the fixed-width family and calls FUN_180157ba0 with `(param_1, param_2, param_3, ...)`. Here the same output-update flag arrives in the child's third argument (R8B); there is no logical-width argument.
- In both branches the destination and source row-block pointers advance by `stride * 8 * sizeof(float)` per full row block. The dispatcher handles residual rows separately through the 1–7 switch.

This confirms that the family selector and output-update flag are independent, and that the width argument exists only on the width-aware full kernel's call signature. Static decompilation only.


### FUN_180163390 row-block partition and dispatcher call contract

The raw x64 body of FUN_180163390 confirms the M-dimension grouping arithmetic and the arguments supplied to FUN_1801623d0:

- `R13D` is copied from the function's incoming `ECX` at `0x18016342a`; the row grouping calculation starts from that value at `0x180163568`.
- The sequence `MOV EAX,R13D; MOV R8D,R13D; CDQ; AND EDX,7; ADD EAX,EDX; SAR EAX,3` computes `G = (M + (M & 7)) >> 3` for the nonnegative M values handled by this path. The following `LEA ECX,[RAX*8]; SUB R8D,ECX` computes `R = M - 8*G`.
- Therefore G is not simply `ceil(M/8)`. R is a signed correction in the range -4 through +3. The dispatcher call paths pass G and R as its `param_6` and `param_7`; FUN_1801623d0's residual switch only runs when `param_7 > 0`, so zero and negative correction values do not invoke a 1–7-row tail helper.
- At callsite `0x180163754`, the worker sets `R9B=1` and passes `param_5=0`, then passes the computed G and R in stack argument slots 6 and 7. This selects the fixed-width helper family.
- At callsite `0x1801639b9`, the worker sets `R9=0` and passes the computed width value in `param_5`, with the same G/R pair in argument slots 6 and 7. This selects the width-aware family. The dispatcher forwards the same independently prepared output-update byte through `param_3` in both paths.

The evidence above establishes the row-group and family-selection contract. It does not by itself establish the semantic unit or user-facing origin of every other worker dimension/stride argument; those require tracing the upstream caller's argument preparation. Static disassembly only; no live DLL execution. Source: workflow run 48293178364, artifact 16279792819.


### AVX-512 worker shape gate: FUN_180163a60

The new Ghidra export includes the AVX-512 function-pointer wrapper and worker. FUN_18013a2a0 expands the incoming six-part wrapper call into the worker's eleven arguments. The first three 32-bit words in the descriptor become worker arguments 1–3, and the remaining pointer/scalar values are forwarded in their observed positions:

- Worker arg1 (`param_1`, RCX) is the M dimension: FUN_180163390 receives the same value in ECX and uses it as the output-row count for its row-block calculation.
- Worker arg2 (`param_2`, RDX) is the N dimension: FUN_180163390 receives it in EDX and uses it to derive its column/tile partition. The worker has special branches for N=1 and N=2.
- Worker arg3 (`param_3`, R8D) is the K dimension: it is retained in R10D and gates the small-K path at K<9.

The worker's branch order is explicit:

1. N=1 -> FUN_18015a9e0; N=2 -> FUN_18015b560.
2. Otherwise M<5 -> FUN_180159b60.
3. Otherwise K<9 -> FUN_180161630.
4. Otherwise N<192 -> FUN_180162da0, with the final worker argument set to 0x100.
5. Otherwise N>=192 -> FUN_180163390, also with the final worker argument set to 0x100.

This is the large-shape gate leading to the row-block dispatcher analyzed above. It distinguishes the worker's M/N/K dispatch thresholds from the later GEMM tile sizes. In FUN_180163390 the incoming arg9 is the beta scalar, arg10 is the C/output pointer, arg11 is its row stride, and arg12 is the 0x100 K threshold used when preparing the output-update condition. The raw body also confirms beta=0 clears C, beta=1 leaves C unscaled, and other beta values scale C before the tile calls. Exact meanings of the remaining pointer and leading-dimension arguments are intentionally left unmapped here until their upstream construction is traced.

Source: Ghidra export from workflow run 48296798232, artifact 16279329956 (SHA-256 sha256:7b9cb3632e08e2d36745fa0404093347bdfb24def8510ae9bd4f0843e49749b3). Static analysis only; no live DLL execution.
