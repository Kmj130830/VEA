# S5API SIMD override consumers

> Evidence is static Ghidra decompilation and cross-branch source documentation. No S5API DLL execution is claimed here.

## Confirmed direct consumers of S5_SIMD_TIER

### Layer-normalization statistics: FUN_180130b70

- Reads `MRW_LNSTATS_SIMD`.
- If the environment value begins with `0`, caches the scalar label at `0x180130ce0` immediately.
- Otherwise it reads the cached `S5_SIMD_TIER`; values greater than 1 take the scalar branch.
- The optimized branch additionally requires CPUID leaf 1 ECX bits 27 (OSXSAVE), 28 (AVX), and 12 (FMA), XCR0 XMM/YMM state bits 1 and 2, and CPUID leaf 7 EBX bit 5 (AVX2).
- On success it caches `FUN_180130d90`; on failure it uses the scalar label.

The callsite at `0x1800c6367` installs the returned function pointer for the statistics reduction path. The earlier `analysis/model-object-tree` branch documents its caller as `FUN_1800c5d50` and the scalar sum/sum-of-squares contract in `docs/S5API_CORE_OPERATOR_TRACE.md`.

### Conditional projection-Q gate: FUN_180130fa0

- Reads the same cached `S5_SIMD_TIER`; the AVX2/F16C capability probe runs only when the tier is less than 2.
- The CPU probe requires OSXSAVE, AVX, FMA, XCR0 XMM/YMM state, and AVX2. When AVX2 is available, it separately reads CPUID leaf 1 ECX bit 29 (F16C).
- It then reads `MRW_CONDPROJ_Q`.
- When the variable is absent, the return value is the detected F16C capability (which is only established after the AVX2 gate).
- The raw constants are the strings `fp32`, `fp16`, and `int8` (five-byte comparisons include the terminating NUL in the stored data). Their behavior is:
  - `fp32`: returns false;
  - `fp16`: returns true only when the AVX2 gate and F16C bit are both satisfied;
  - `int8`: returns false (the exact five-byte string comparison completes and reaches the final false return);
  - unset: returns the detected F16C capability, which is only populated after the AVX2 gate;
  - a value beginning with `0`: returns false;
  - another nonzero-leading value that does not match the three named tokens: returns the detected F16C capability.

Its result is cached at `0x1801d5cf8` by the caller around `0x1801311fc`.

### SIMD initialization flag: FUN_180011a30

- Reads the cached `S5_SIMD_TIER` and CPUID leaf 7 EBX bit 5.
- Writes `param_1[3] = 0` only when the tier is less than 2 and AVX2 is present; otherwise it writes 1.
- Allocates a 32-byte-aligned 0x80-byte buffer and fills it with a deterministic integer sequence.
- It is called from two object initialization paths (callsites near `0x1800118ce` and `0x180013bb6`). The downstream consumer of this flag has not yet been identified, so its exact algorithmic purpose remains open.

## Conditional projection consumer

The capability result is cached by `FUN_1801311b0` at `DAT_1801d5cf8`. Its only recovered code caller is `FUN_1800ced10`, which consumes the return value as an exact boolean:

- The block is entered only when `param_1[0x15] == 1`.
- It calls `FUN_1801311b0()` and proceeds only when the return value equals 1.
- The buffer size is computed as `param_1[0x13] * param_1[2] * align8(param_1[0] + 7)`.
- It allocates the buffer, then calls `FUN_180131320(**(param_1 + 0x44), param_1[0x13] * param_1[2], param_1[0], **(param_1 + 0x5a))`.
- Afterward it updates `param_1[0x58] = 1`.

This proves the capability gate changes model-initialization data preparation and is not merely diagnostic. `FUN_180131320` is now identified as an FP32-to-FP16 row packer: input rows are contiguous, output rows are padded to an eight-half boundary, and the padded area is zero-filled. See [`docs/S5API_CONDPROJ_Q_FP16_PACKING.md`](S5API_CONDPROJ_Q_FP16_PACKING.md) for the recovered buffer contract and rounding detail.

## Separate operation-specific overrides found on other analysis branches

The earlier `analysis/model-object-tree` branch contains independent operator traces:

- `MRW_DWCONV_SIMD` controls the depthwise-convolution kernel selector `FUN_18012e0d0`; a leading `0` selects scalar `FUN_18012f280`, while the AVX2 path is selected only after the CPU feature gate.
- `MRW_LNSTATS_SIMD` controls the layer-normalization-statistics dispatcher `FUN_180130b70`.

These variables are separate from `S5_SIMD_TIER`. The latter acts as a common tier ceiling: a value of 2 (`sse2`) or 3 (`naive`) prevents the AVX2 branches described above, even if an operation-specific variable does not request scalar mode. The current Ghidra export of `FUN_18012e0d0` confirms the depthwise path: `MRW_DWCONV_SIMD` beginning with `0` selects `FUN_18012f280`; otherwise tier 2 falls back to `FUN_18012e220`, tier 3 to `FUN_18012f280`, and tier 0/1 attempts the AVX2 gate before the same fallback.

## Additional sighting not yet fully mapped

The recurrent/model-processing function containing `FUN_1800c7ad0` also reads `MRW_MODROT_SIMD`. Its scalar fallback condition includes `FUN_18003cbe0() == 3`, so the global tier parser affects that path as well. The complete operator dispatch and its callsite contract have not yet been isolated in this branch.

## Evidence boundary

All statements above describe recovered static control flow. They do not establish which path a live process selected on a particular host. The conditional-projection tokens and the downstream meaning of the initialization flag remain unresolved.
