#pragma once

#include "vea_s5_tensor.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Converts the native VTMG packed layout [bank][input][paddedOutput]
 * into row-major GEMM weights [bank][output][input].
 */
VEA_S5_TENSOR_API VeaS5TensorStatus vea_s5_vtmg_bank_to_v0_naive_a_f32(
    const float* packed_vtmg, size_t packed_count,
    size_t output_features, size_t input_features,
    size_t padded_output_features, size_t banks,
    float* gemm_a, size_t gemm_a_count);

/*
 * S5API C5440: stride-two Conv1D.
 * input=[inputChannel][position]
 * weights=[outputChannel][inputChannel][kernelTap]
 * output=[outputChannel][outputPosition], with zero-padded boundaries.
 */
VEA_S5_TENSOR_API VeaS5TensorStatus vea_s5_stride2_conv1d_projection_f32(
    const float* input, const float* weights, const float* bias, float* output,
    size_t input_channels, size_t output_channels, size_t positions,
    size_t kernel_width);

/*
 * S5API C72D0: endpoint-clamped 2x interpolation followed by a
 * zero-padded three-tap projection.
 * input=[inputChannel][position], weights=[outputChannel][inputChannel][3]
 * output=[outputChannel][2*position].
 */
VEA_S5_TENSOR_API VeaS5TensorStatus vea_s5_upsample2_conv3_projection_f32(
    const float* input, const float* weights, const float* bias, float* output,
    size_t input_channels, size_t output_channels, size_t positions);

#ifdef __cplusplus
}
#endif
