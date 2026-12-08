# S5API conditional-projection Q: FP16 packing path

> Static Ghidra trace of the S5API Windows DLL. The DLL was not executed. No runtime-selected CPU path or generated audio is claimed.

## Control-flow chain

1. `FUN_180130fa0` evaluates CPU capability plus `MRW_CONDPROJ_Q`.
2. `FUN_1801311b0` lazily caches the boolean result at `DAT_1801d5cf8`.
3. In model initialization `FUN_1800ced10`, the block runs only when `param_1[0x15] == 1` and `FUN_1801311b0() == 1`.
4. The initializer allocates an output buffer and calls:

   `FUN_180131320(input, param_1[0x13] * param_1[2], param_1[0], output)`

5. It then sets `param_1[0x58] = 1`.

The allocation size is:

`rows * align8(width) * sizeof(uint16_t)`

where `rows = param_1[0x13] * param_1[2]` and `width = param_1[0]`.

## FUN_180131320 contract

Recovered decompiler prototype:

`void FUN_180131320(longlong input, int rows, int width, void *output)`

Behavior:

- `output_stride = (width + 7) & ~7` half elements per row.
- Zeroes the entire output region: `rows * output_stride * 2` bytes.
- Treats input as contiguous row-major FP32 data with `width` floats per row.
- Converts each input value to a 16-bit floating-point value using F16C conversion.
- Advances input by `width * 4` bytes per row.
- Advances output by `output_stride * 2` bytes per row.
- Any output padding from `width` to `output_stride - 1` remains zero due to the initial memset.

The vector loop converts eight FP32 values per operation to eight FP16 values. It uses `vcvtps2ph_f16c(..., 0)`; immediate zero selects the rounding mode from MXCSR rather than forcing one fixed rounding mode. Remaining values are converted one at a time using the same conversion instruction.

This establishes a concrete FP32-to-FP16 row-packing path for the conditional-projection Q model initialization stage. It is not the earlier `*F16` tensor-reader callback: this is a separate producer-side conversion routine that creates a padded FP16 buffer.

## Runtime consumer: FUN_180131220

The packed buffer is consumed by `FUN_180131220` from the model's runtime processing path. Its recovered prototype is:

`void FUN_180131220(int16_matrix, int rows, int width, float_vector, float_output)`

(The decompiler uses pointer-sized integer types for the matrix and vector pointers.)

For each matrix row, it:

- derives the padded half-row stride as `align8(width)`;
- converts packed FP16 blocks back to FP32 with F16C `vcvtph2ps`;
- multiplies each converted matrix value by the corresponding FP32 vector element;
- accumulates the products and reduces the vector accumulators to one scalar;
- writes one FP32 result to the output row slot.

The resulting operation is a row-wise matrix-vector product:

`output[row] = dot(FP16_matrix[row, 0..width-1], FP32_vector[0..width-1])`

The packed matrix's zero-filled tail is included in the padded loop stride; those lanes contribute zero. The kernel writes one FP32 output per matrix row. Its vector path uses two sets of eight-lane FP32 accumulators for the main loop, followed by an eight-lane tail path and horizontal reduction. Exact summation order and numerical equivalence to the fallback are not claimed from the decompiler alone.

This completes the static link from the `MRW_CONDPROJ_Q=fp16` capability gate, through FP32-to-FP16 matrix packing, to runtime FP16-matrix / FP32-vector projection output.



The runtime caller in `FUN_1800c7ad0` chooses this kernel when the model's cached FP16-path flag `param_1[0x58]` is set. Its other branch calls `FUN_1800c3840` using the FP32 matrix pointer at `param_1 + 0x44`.

`FUN_1800c3840` is not itself the FP32 arithmetic kernel. It initializes/caches a thread-local backend object using `FUN_18013a850(0)`, then forwards the call arguments through `FUN_18013aa00`. That dispatcher writes dimensions/flags into the backend object and invokes an indirect worker through the function pointer at object offset `+0x18`. The selected worker is returned by `FUN_18013a600`; that selector and its concrete worker are the next tracing target. Accordingly, the current evidence proves the FP16-flag branch switches between the specialized FP16 kernel and a generic FP32 backend-dispatch path, but does not yet establish exact arithmetic equivalence between those two paths.

## Separate FP32 backend ISA selector: RD_BLAS_AUTO_ISA

The FP32 generic-dispatch branch reaches `FUN_1800c3840`, which caches a thread-local backend object from `FUN_18013a850(0)`. The factory stores the selected worker function pointer at object offset `+0x18`; `FUN_18013aa00` later invokes that pointer. The worker is selected by `FUN_18013a600`, which reads the independent environment variable `RD_BLAS_AUTO_ISA`.

Exact override strings and function mappings:

| `RD_BLAS_AUTO_ISA` | Tier | Selected wrapper | Underlying worker |
|---|---:|---|---|
| `avx512` | 0 | `FUN_18013a2a0` | `FUN_180163a60` |
| `avx2` | 1 | `FUN_18013a3c0` | `FUN_180170d40` |
| `sse2` | 2 | `FUN_18013a420` | `FUN_180177690` |
| `neon` | 3 | `FUN_18013a5a0` | `FUN_1801832e0` |
| `scalar` | 4 | `FUN_180139b10` | `FUN_180143460` |

When the variable is unset or unrecognized, automatic detection first checks CPUID leaf 7 EBX bit 16 (AVX-512F), CPUID leaf 1 ECX bit 27 (OSXSAVE), and XCR0/XINUSE mask `0xe6` (XMM/YMM plus opmask/ZMM state). If that gate is not satisfied, it checks CPUID leaf 7 EBX bit 5 (AVX2), OSXSAVE, and XCR0/XINUSE mask `0x06` (XMM/YMM state). If neither automatic gate passes, it selects tier 2.

The explicit string branches assign the requested tier directly and do not perform the automatic CPU/OS-state checks. Therefore these values are forced ISA selections, not safe capability probes. An unsupported explicit tier can select code the current CPU/OS cannot execute.

This selector is independent of `S5_SIMD_TIER`. In particular, the specialized FP16 branch is selected through `MRW_CONDPROJ_Q` and the F16C/AVX2 gate, while the generic FP32 branch's implementation is selected through `RD_BLAS_AUTO_ISA`. The two branches can therefore use different ISA tiers. The five underlying worker functions have been mapped, but their internal arithmetic is still to be traced before claiming that they compute an operation numerically identical to the specialized FP16 kernel.

## Environment selection

The recovered `MRW_CONDPROJ_Q` string branches are:

- `fp32`: false
- `fp16`: true only when the AVX2 gate and F16C feature bit are satisfied
- `int8`: false
- unset: return the detected F16C capability
- leading `0`: false
- other nonzero-leading unrecognized values: return the detected F16C capability

The AVX2/F16C capability is only populated after the AVX2 gate has validated OSXSAVE, AVX, FMA, XCR0 XMM/YMM state and CPUID leaf 7 EBX bit 5. F16C is checked separately through CPUID leaf 1 ECX bit 29.

## Porting implications

A portable VEA implementation must preserve:

- contiguous FP32 input rows;
- FP16 output rows padded to an eight-element boundary;
- zero-filled row padding;
- MXCSR-equivalent rounding behavior where matching native output is required;
- separation between CPU capability detection and the model's `param_1[0x15]` enable flag.

The recovered path uses x86 F16C. Android ARM64 cannot call this Windows x86 implementation directly; a port needs an equivalent ARM64 FP16 conversion routine or a scalar IEEE-754 binary16 conversion with explicitly matched rounding and special-value behavior.
