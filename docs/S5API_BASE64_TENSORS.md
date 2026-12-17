# S5API Base64 tensor encodings

## Static evidence

The S5API.dll string table contains the decoder error message:
invalid number of symbols in last base64 block: found 1, expected 2 or 3.

Disassembly at FUN_18000f5f0 shows it reserves output in groups of three bytes, then calls FUN_18000f6d0. The latter indexes a 256-entry decode table using each input byte, combines four 6-bit symbols into a 24-bit word, and emits three bytes. It also handles the final 2- or 3-symbol block and rejects a one-symbol remainder. The lookup table uses the standard Base64 alphabet A-Z a-z 0-9 + /, with = as padding and other bytes invalid.

In the tensor parser:
- FUN_1800656e0 checks the *F32 and *F16 prefix, decodes the remaining string via FUN_18000f5f0, then copies or converts the decoded payload to float32.
- Another model-array routine checks *S32 and passes the decoded 4-byte values as signed integers.
- The *F16 branch loads a function pointer directly from the supplied context at +0x208, passes one decoded little-endian uint16 value in ECX, calls the pointer, and stores the returned float from XMM0.
- FUN_18005e120 contains a parallel typed-array path with the same context+0x208 call pattern.

The callsite sequence in FUN_1800656e0 is equivalent to:

```asm
MOV RAX, qword ptr [context + 0x208]
MOVZX ECX, word ptr [decoded + index * 2]
CALL RAX
MOVSS dword ptr [float_output], XMM0
```

This is a direct callback slot in the parser context, not a second-level vtable lookup. The recovered Windows x64 call shape is compatible with `float (*)(uint16_t)`. The concrete callback address, how the context is constructed/populated, nullability, and lifetime are still unresolved. The +0x208 displacement also appears in unrelated structures, so offsets alone are not sufficient to identify the callback.

### Parser-context construction path

The caller chain is now partially recovered:

- `FUN_180060270` receives a parser-context pointer as its first argument and passes that same pointer to `FUN_1800656e0` and `FUN_18005e120`.
- `Func_47a12a73` creates the parent model state and calls `FUN_180060270` with subcontexts at parent offsets `+0x898`, `+0xce8`, and in one conditional branch `+0xac0`.
- Therefore the F16 callback slots for those contexts project to parent offsets `+0xaa0`, `+0xef0`, and `+0xcc8`, respectively. These are arithmetic projections only; no store of the F16 callback pointer at those parent offsets has yet been proven.
- `Func_47a12a73` also calls `FUN_180056d60` with parent base `+0x288`. That routine invokes `FUN_180060270` with child-context pointers at its own `+0x38` and `+0x3e8`, producing further candidate parent slots `+0x4c8` and `+0x878`.
- Other parser entry points pass contexts from different structures. Their corresponding projected slots are being inspected separately rather than assuming one common parent layout.

The top-level model state is returned by `FUN_180012530`. Its constructor calls `FUN_180012240(param_1 + 0xa2)`, which initializes the embedded block at byte offset `+0x288`; the model loader later passes that block to `FUN_180056d60`. This gives a concrete constructor-to-parser path for the `+0x4c8` and `+0x878` projected slots.

The projected-offset scan currently finds broad zero-initialization stores in `FUN_180013c00` and `FUN_1800bca40`, plus stack temporaries and unrelated buffer members. Those hits do not establish a nonzero code address being installed as the F16 converter. A superficially similar store in `FUN_1800537e0` writes a data-buffer pointer to a different object's `+0x208` field; its subsequent uses are buffer arithmetic, not the F16 conversion callback. The slot's numeric offset alone is not sufficient to classify a field.

The callback pointer's actual initialization site, nullability, and lifetime remain unresolved. The next trace adds the embedded-block initializer `FUN_180012240` and its callers to determine whether the converter is installed during construction or supplied by another owner.

This establishes typed Base64 arrays inside the model object's JSON-like representation. It does not imply that the outer VTB2/VPIT/VHNV/VTMG binary container is itself Base64 or JSON.

## Native port

vea_s5_typed_array.cpp now implements:
- standard Base64 decode with strict alphabet/padding and support for unpadded 2-/3-symbol final groups;
- *F32: little-endian IEEE-754 binary32 to float32;
- *F16: little-endian IEEE-754 binary16 to float32, including subnormal, infinity, and NaN handling;
- *S32: little-endian signed int32 values.

All size arithmetic is checked before arena allocation. Data remains in the VEA-owned 32-byte aligned arena. This is still a decoded-string-to-array primitive; the outer model container and JSON-like object tree are not yet parsed.

## Tests

Native tests cover F32 [1, 2], F16 [1, -2], a positive half-float subnormal, S32 [-123456, 42], unpadded Base64 input, malformed payload size, wrong type tag, and invalid alphabet. A synthetic callback test verifies one callback invocation per *F16 scalar, confirms *F32 bypasses the callback, and checks that callback failure leaves arena capacity and output values unchanged. This tests the adapter contract only; it does not reproduce the unknown S5API converter.

The native API exposes both the VEA status/context callback and a direct `float(uint16_t)` converter adapter matching the observed S5API call shape. Tests cover both adapters and the null-converter fallback. The direct converter test uses synthetic math only and does not reproduce the unknown vendor converter.

The existing JNI path still calls the compatibility API without a callback and therefore retains the provisional IEEE binary16 fallback. The recovered callback target must be identified and its output compared before that path can be called vendor-equivalent.
