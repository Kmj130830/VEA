# S5API SIMD tier and F16 conversion callback trace

> Evidence: Ghidra static analysis of the S5API Windows DLL. The DLL was not executed. This note records the recovered call/data flow and CPUID instruction operands; it is not a runtime compatibility test.

## Environment override

`FUN_1800262e0` reads `S5_SIMD_TIER` and returns:

| Value | Exact string | Meaning in the dispatch code |
|---:|---|---|
| 0 | unset or unrecognized | automatic preference |
| 1 | `avx2` | allow the AVX2 path |
| 2 | `sse2` | skip the AVX2 path |
| 3 | `naive` | force the naive path |

The string literals are null-terminated at `0x18019c178` (`avx2`) and `0x18019c180` (`sse2`). `FUN_18003cbe0` is the thread-safe cached initializer for this parser; its TLS access is an MSVC local-static initialization guard, not the CPU feature test.

## CPU feature gates in FUN_18004f2d0

The x64 instruction window confirms the CPUID result registers used by the dispatcher:

- CPUID leaf 1: `R15D = EDX`, `EBP = ECX`.
- CPUID leaf 7: `R14D = EBX`.

The AVX2 table is selected only when all conditions are true:

1. `S5_SIMD_TIER <= 1`.
2. CPUID leaf 7, `EBX[5]` is set (AVX2).
3. CPUID leaf 1, `ECX[12]` is set (FMA).
4. CPUID leaf 1, `ECX[29]` is set (F16C).

If that gate fails, the dispatcher selects the naive table when `S5_SIMD_TIER == 3` or CPUID leaf 1 `EDX[26]` is clear. Leaf 1 `EDX[26]` is the SSE2 feature bit. Otherwise it selects the SSE2-oriented table.

This means `avx2` is a preference/allowed tier, not an unconditional force: if the AVX2/FMA/F16C gate is unavailable, dispatch falls back to SSE2 when present, otherwise naive. The `sse2` value prevents entry into the AVX2 branch. `naive` forces the generic path. The unset and `avx2` cases both satisfy the dispatcher's `tier <= 1` test.

## F16 converter pointer and invocation

`FUN_180060270` calls `FUN_18004f2d0(param_1 + 0x46)`. Since the caller's `param_1` is an `int *`, this passes a dispatcher table located at object offset `+0x118`.

The dispatcher writes its converter to table slot `param_1[0x1e]` (slot offset `+0xf0`), producing object offset `+0x208`.

- AVX2/F16C table: slot `+0x1e` receives `FUN_1800a58b0`.
- SSE2 and naive tables: slot `+0x1e` receives `LAB_18003cb70`.

`FUN_1800656e0` handles the `*F16` typed marker. It Base64-decodes the payload, allocates the float output, then loops over each 16-bit element and invokes the function pointer at `model + 0x208` with that one `uint16` value. The returned 32-bit float is stored in the output tensor. Thus the callback contract is effectively `float converter(uint16_t half_bits)`.

Important distinction: SSE2 selection changes the broader operation table, but the F16 converter remains the scalar `LAB_18003cb70`; only the AVX2/F16C table installs `FUN_1800a58b0`.

## Follow-up boundary

The above establishes static control flow and pointer wiring. It does not establish which path a particular runtime process actually took, nor does it measure numerical output or performance on a given CPU/OS combination.
