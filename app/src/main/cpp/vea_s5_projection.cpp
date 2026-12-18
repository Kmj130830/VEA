#include "vea_s5_projection.h"

#include <cstddef>
#include <cstdint>
#include <limits>
#include <new>
#include <stdexcept>
#include <vector>

namespace {
bool MultiplyOverflow(size_t a, size_t b, size_t* out) {
    if (out == nullptr || (a != 0u && b > std::numeric_limits<size_t>::max() / a)) {
        return true;
    }
    *out = a * b;
    return false;
}

bool AddOverflow(size_t a, size_t b, size_t* out) {
    if (out == nullptr || b > std::numeric_limits<size_t>::max() - a) {
        return true;
    }
    *out = a + b;
    return false;
}
}  // namespace

extern "C" VeaS5TensorStatus vea_s5_vtmg_bank_to_v0_naive_a_f32(
    const float* packed_vtmg, size_t packed_count,
    size_t output_features, size_t input_features,
    size_t padded_output_features, size_t banks,
    float* gemm_a, size_t gemm_a_count) {
    if (packed_vtmg == nullptr || gemm_a == nullptr ||
        output_features == 0u || input_features == 0u || banks == 0u ||
        padded_output_features < output_features ||
        (padded_output_features % VEA_S5_MATRIX_AXIS0_ALIGNMENT) != 0u) {
        return VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT;
    }

    size_t source_bank_stride = 0u;
    size_t expected_source_count = 0u;
    size_t destination_bank_stride = 0u;
    size_t expected_destination_count = 0u;
    if (MultiplyOverflow(input_features, padded_output_features, &source_bank_stride) ||
        MultiplyOverflow(source_bank_stride, banks, &expected_source_count) ||
        MultiplyOverflow(output_features, input_features, &destination_bank_stride) ||
        MultiplyOverflow(destination_bank_stride, banks, &expected_destination_count)) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }
    if (packed_count != expected_source_count || gemm_a_count != expected_destination_count) {
        return VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT;
    }

    for (size_t bank = 0; bank < banks; ++bank) {
        const float* source_bank = packed_vtmg + bank * source_bank_stride;
        float* destination_bank = gemm_a + bank * destination_bank_stride;
        for (size_t output = 0; output < output_features; ++output) {
            float* destination_row = destination_bank + output * input_features;
            for (size_t input = 0; input < input_features; ++input) {
                destination_row[input] = source_bank[input * padded_output_features + output];
            }
        }
    }
    return VEA_S5_TENSOR_STATUS_OK;
}

extern "C" VeaS5TensorStatus vea_s5_stride2_conv1d_projection_f32(
    const float* input,
    const float* weights,
    const float* bias,
    float* output,
    size_t input_channels,
    size_t output_channels,
    size_t positions,
    size_t kernel_width) {
    if (input == nullptr || weights == nullptr || output == nullptr ||
        input_channels == 0u || output_channels == 0u || positions == 0u ||
        kernel_width == 0u) {
        return VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT;
    }

    // Exact integer form of the native output-length expression.
    const size_t output_positions = (positions - (kernel_width & 1u)) / 2u + 1u;
    const size_t radius = kernel_width / 2u;
    const uint64_t signed_max = static_cast<uint64_t>(std::numeric_limits<int64_t>::max());
    if (kernel_width > signed_max ||
        output_positions - 1u > (signed_max - (kernel_width - 1u)) / 2u) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }

    size_t input_count = 0u;
    size_t inner_features = 0u;
    size_t weight_count = 0u;
    size_t window_count = 0u;
    size_t output_count = 0u;
    if (MultiplyOverflow(input_channels, positions, &input_count) ||
        MultiplyOverflow(input_channels, kernel_width, &inner_features) ||
        MultiplyOverflow(output_channels, inner_features, &weight_count) ||
        MultiplyOverflow(inner_features, output_positions, &window_count) ||
        MultiplyOverflow(output_channels, output_positions, &output_count)) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }
    (void)input_count;
    (void)weight_count;
    (void)output_count;

    try {
        // Lower the strided convolution to [channel*tap][outputPosition].
        std::vector<float> windows(window_count, 0.0f);
        for (size_t channel = 0; channel < input_channels; ++channel) {
            for (size_t tap = 0; tap < kernel_width; ++tap) {
                const size_t row = channel * kernel_width + tap;
                for (size_t out_pos = 0; out_pos < output_positions; ++out_pos) {
                    const int64_t input_pos =
                        static_cast<int64_t>(out_pos * 2u) +
                        static_cast<int64_t>(tap) -
                        static_cast<int64_t>(radius);
                    if (input_pos >= 0 && static_cast<uint64_t>(input_pos) < positions) {
                        windows[row * output_positions + out_pos] =
                            input[channel * positions + static_cast<size_t>(input_pos)];
                    }
                }
            }
        }

        const VeaS5TensorStatus gemm_status = vea_s5_gemm_row_major_f32(
            weights, windows.data(), output,
            output_channels, output_positions, inner_features,
            1.0f, inner_features, output_positions, 0.0f, output_positions);
        if (gemm_status != VEA_S5_TENSOR_STATUS_OK) return gemm_status;

        if (bias != nullptr) {
            for (size_t channel = 0; channel < output_channels; ++channel) {
                float* row = output + channel * output_positions;
                for (size_t position = 0; position < output_positions; ++position) {
                    row[position] += bias[channel];
                }
            }
        }
    } catch (const std::bad_alloc&) {
        return VEA_S5_TENSOR_STATUS_OUT_OF_MEMORY;
    } catch (const std::length_error&) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }
    return VEA_S5_TENSOR_STATUS_OK;
}

extern "C" VeaS5TensorStatus vea_s5_upsample2_conv3_projection_f32(
    const float* input,
    const float* weights,
    const float* bias,
    float* output,
    size_t input_channels,
    size_t output_channels,
    size_t positions) {
    if (input == nullptr || weights == nullptr || output == nullptr ||
        input_channels == 0u || output_channels == 0u || positions == 0u) {
        return VEA_S5_TENSOR_STATUS_INVALID_ARGUMENT;
    }

    size_t input_count = 0u;
    size_t upsampled_positions = 0u;
    size_t upsampled_count = 0u;
    size_t inner_features = 0u;
    size_t window_count = 0u;
    size_t weight_count = 0u;
    size_t output_count = 0u;
    if (MultiplyOverflow(input_channels, positions, &input_count) ||
        MultiplyOverflow(positions, 2u, &upsampled_positions) ||
        MultiplyOverflow(input_channels, upsampled_positions, &upsampled_count) ||
        MultiplyOverflow(input_channels, 3u, &inner_features) ||
        MultiplyOverflow(inner_features, upsampled_positions, &window_count) ||
        MultiplyOverflow(output_channels, inner_features, &weight_count) ||
        MultiplyOverflow(output_channels, upsampled_positions, &output_count)) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }
    (void)input_count;
    (void)weight_count;
    (void)output_count;

    try {
        std::vector<float> upsampled(upsampled_count, 0.0f);
        std::vector<float> windows(window_count, 0.0f);

        for (size_t channel = 0; channel < input_channels; ++channel) {
            const float* source = input + channel * positions;
            float* destination = upsampled.data() + channel * upsampled_positions;
            for (size_t position = 0; position < positions; ++position) {
                const float current = source[position];
                const float left = source[position == 0u ? 0u : position - 1u];
                const float right = source[position + 1u < positions ? position + 1u : positions - 1u];
                destination[position * 2u] = current * 0.75f + left * 0.25f;
                destination[position * 2u + 1u] = current * 0.75f + right * 0.25f;
            }

            const size_t channel_window_base = channel * 3u * upsampled_positions;
            for (size_t position = 0; position < upsampled_positions; ++position) {
                windows[channel_window_base + position] =
                    position == 0u ? 0.0f : destination[position - 1u];
                windows[channel_window_base + upsampled_positions + position] = destination[position];
                windows[channel_window_base + 2u * upsampled_positions + position] =
                    position + 1u < upsampled_positions ? destination[position + 1u] : 0.0f;
            }
        }

        const VeaS5TensorStatus gemm_status = vea_s5_gemm_row_major_f32(
            weights, windows.data(), output,
            output_channels, upsampled_positions, inner_features,
            1.0f, inner_features, upsampled_positions, 0.0f, upsampled_positions);
        if (gemm_status != VEA_S5_TENSOR_STATUS_OK) return gemm_status;

        if (bias != nullptr) {
            for (size_t channel = 0; channel < output_channels; ++channel) {
                float* row = output + channel * upsampled_positions;
                for (size_t position = 0; position < upsampled_positions; ++position) {
                    row[position] += bias[channel];
                }
            }
        }
    } catch (const std::bad_alloc&) {
        return VEA_S5_TENSOR_STATUS_OUT_OF_MEMORY;
    } catch (const std::length_error&) {
        return VEA_S5_TENSOR_STATUS_SIZE_OVERFLOW;
    }
    return VEA_S5_TENSOR_STATUS_OK;
}
