#include "vea_s5_projection.h"

#include <cassert>
#include <cmath>
#include <vector>

int main() {
    // VTMG [bank][input][paddedOutput] -> GEMM [bank][output][input].
    constexpr size_t output_features = 2;
    constexpr size_t input_features = 2;
    constexpr size_t padded_output_features = 8;
    constexpr size_t banks = 2;
    std::vector<float> packed(banks * input_features * padded_output_features, 0.0f);
    for (size_t bank = 0; bank < banks; ++bank) {
        for (size_t input = 0; input < input_features; ++input) {
            for (size_t output = 0; output < output_features; ++output) {
                packed[(bank * input_features + input) * padded_output_features + output] =
                    static_cast<float>(bank * 100u + input * 10u + output);
            }
        }
    }
    std::vector<float> converted(banks * output_features * input_features, -1.0f);
    assert(vea_s5_vtmg_bank_to_v0_naive_a_f32(
        packed.data(), packed.size(), output_features, input_features,
        padded_output_features, banks, converted.data(), converted.size()) ==
        VEA_S5_TENSOR_STATUS_OK);
    const float expected_converted[] = {0.0f, 10.0f, 1.0f, 11.0f,
                                        100.0f, 110.0f, 101.0f, 111.0f};
    for (size_t i = 0; i < converted.size(); ++i) assert(converted[i] == expected_converted[i]);

    // C5440: stride-two, three-tap convolution with zero-padded boundaries.
    const float stride_input[] = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
    const float stride_weights[] = {1.0f, 10.0f, 100.0f};
    const float stride_bias[] = {0.5f};
    float stride_output[3] = {};
    assert(vea_s5_stride2_conv1d_projection_f32(
        stride_input, stride_weights, stride_bias, stride_output, 1, 1, 5, 3) ==
        VEA_S5_TENSOR_STATUS_OK);
    const float expected_stride[] = {210.5f, 432.5f, 54.5f};
    for (size_t i = 0; i < 3; ++i) {
        assert(std::fabs(stride_output[i] - expected_stride[i]) < 1.0e-5f);
    }

    // C72D0: endpoint-clamped 2x interpolation followed by zero-padded 3-tap projection.
    const float upsample_input[] = {2.0f, 4.0f};
    const float upsample_weights[] = {1.0f, 10.0f, 100.0f};
    const float upsample_bias[] = {0.25f};
    float upsample_output[4] = {};
    assert(vea_s5_upsample2_conv3_projection_f32(
        upsample_input, upsample_weights, upsample_bias, upsample_output, 1, 1, 2) ==
        VEA_S5_TENSOR_STATUS_OK);
    const float expected_upsample[] = {270.25f, 377.25f, 437.75f, 43.75f};
    for (size_t i = 0; i < 4; ++i) {
        assert(std::fabs(upsample_output[i] - expected_upsample[i]) < 1.0e-5f);
    }

    assert(vea_s5_vtmg_bank_to_v0_naive_a_f32(
        nullptr, 0, 1, 1, 8, 1, converted.data(), converted.size()) ==
        VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT);
    assert(vea_s5_stride2_conv1d_projection_f32(
        nullptr, stride_weights, nullptr, stride_output, 1, 1, 5, 3) ==
        VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT);
    assert(vea_s5_upsample2_conv3_projection_f32(
        upsample_input, nullptr, nullptr, upsample_output, 1, 1, 2) ==
        VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT);
    return 0;
}
