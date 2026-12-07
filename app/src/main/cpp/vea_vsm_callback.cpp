#include "vea_vsm_callback.h"

#include <cstdio>
#include <cstddef>
#include <cstring>
#include <limits>
#include <mutex>
#include <new>
#include <string>
#include <vector>

// The callback bridge is a 64-bit port of the recovered x64/ARM64 contract.
// Keep the explicit C transport layouts stable across host tests and Android.
static_assert(sizeof(void*) == 8, "VSM callback bridge requires a 64-bit target");
static_assert(offsetof(VeaVsmRenderBlockView, metadata_u32) == 0);
static_assert(offsetof(VeaVsmRenderBlockView, metadata_f64) == 8);
static_assert(offsetof(VeaVsmRenderBlockView, sample_count) == 16);
static_assert(offsetof(VeaVsmRenderBlockView, plane_a) == 24);
static_assert(offsetof(VeaVsmRenderBlockView, plane_b) == 32);
static_assert(sizeof(VeaVsmRenderBlockView) == 40);
static_assert(offsetof(VeaVsmCapturedBlockInfo, metadata_f64) == 8);
static_assert(offsetof(VeaVsmCapturedBlockInfo, first_sample_index) == 16);
static_assert(offsetof(VeaVsmCapturedBlockInfo, sample_count) == 24);
static_assert(sizeof(VeaVsmCapturedBlockInfo) == 32);

struct VeaVsmCapture {
    explicit VeaVsmCapture(uint32_t rate) : sample_rate(rate) {}

    uint32_t sample_rate;
    mutable std::mutex mutex;
    std::vector<float> plane_a;
    std::vector<float> plane_b;
    std::vector<VeaVsmCapturedBlockInfo> blocks;
    uint64_t block_count = 0;
};

namespace {

void WriteU16(FILE* file, uint16_t value) {
    const unsigned char bytes[2] = {
        static_cast<unsigned char>(value & 0xffu),
        static_cast<unsigned char>((value >> 8u) & 0xffu)
    };
    (void)std::fwrite(bytes, 1, sizeof(bytes), file);
}

void WriteU32(FILE* file, uint32_t value) {
    const unsigned char bytes[4] = {
        static_cast<unsigned char>(value & 0xffu),
        static_cast<unsigned char>((value >> 8u) & 0xffu),
        static_cast<unsigned char>((value >> 16u) & 0xffu),
        static_cast<unsigned char>((value >> 24u) & 0xffu)
    };
    (void)std::fwrite(bytes, 1, sizeof(bytes), file);
}

bool WriteBytes(FILE* file, const void* data, size_t size) {
    return size == 0 || std::fwrite(data, 1, size, file) == size;
}

bool ValidSampleRate(uint32_t rate) {
    return rate >= 8000u && rate <= 384000u;
}

}  // namespace

extern "C" uint32_t vea_vsm_callback_abi_version(void) {
    return VEA_VSM_CALLBACK_ABI_VERSION;
}

extern "C" uint32_t vea_vsm_default_sample_rate(void) {
    return VEA_VSM_DEFAULT_SAMPLE_RATE;
}

extern "C" VeaVsmStatus vea_vsm_capture_create(
    uint32_t sample_rate,
    VeaVsmCapture** out_capture) {
    if (out_capture == nullptr || !ValidSampleRate(sample_rate)) {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }

    *out_capture = nullptr;
    try {
        *out_capture = new VeaVsmCapture(sample_rate);
        return VEA_VSM_STATUS_OK;
    } catch (const std::bad_alloc&) {
        return VEA_VSM_STATUS_OUT_OF_MEMORY;
    } catch (...) {
        return VEA_VSM_STATUS_OUT_OF_MEMORY;
    }
}

extern "C" VeaVsmStatus vea_vsm_capture_append(
    VeaVsmCapture* capture,
    const VeaVsmRenderBlockView* block) {
    if (capture == nullptr || block == nullptr ||
        block->sample_count == 0 ||
        block->sample_count > VEA_VSM_MAX_BLOCK_SAMPLES ||
        block->sample_count > static_cast<uint64_t>(std::numeric_limits<size_t>::max()) ||
        block->plane_a == nullptr || block->plane_b == nullptr) {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }

    const size_t count = static_cast<size_t>(block->sample_count);
    std::lock_guard<std::mutex> lock(capture->mutex);
    const size_t old_a = capture->plane_a.size();
    const size_t old_b = capture->plane_b.size();
    const size_t old_blocks = capture->blocks.size();

    if (count > capture->plane_a.max_size() - old_a ||
        count > capture->plane_b.max_size() - old_b ||
        old_blocks == capture->blocks.max_size()) {
        return VEA_VSM_STATUS_RIFF_LIMIT_EXCEEDED;
    }

    const uint64_t next_samples = static_cast<uint64_t>(old_a) + block->sample_count;
    // This WAV inspection format uses two float32 channels (8 bytes/frame).
    // Keep the accumulated data below the classic RIFF 32-bit chunk limit.
    if (next_samples > (static_cast<uint64_t>(UINT32_MAX) - 36u) / 8u) {
        return VEA_VSM_STATUS_RIFF_LIMIT_EXCEEDED;
    }

    try {
        // Reserve every destination before modifying any of them. Float and
        // metadata inserts are trivial after reserve, keeping each callback
        // block and its two planes transactionally aligned.
        capture->plane_a.reserve(old_a + count);
        capture->plane_b.reserve(old_b + count);
        capture->blocks.reserve(old_blocks + 1u);

        capture->plane_a.insert(capture->plane_a.end(), block->plane_a, block->plane_a + count);
        capture->plane_b.insert(capture->plane_b.end(), block->plane_b, block->plane_b + count);
        capture->blocks.push_back(VeaVsmCapturedBlockInfo{
            block->metadata_u32,
            block->metadata_f64,
            static_cast<uint64_t>(old_a),
            block->sample_count
        });
        capture->block_count = static_cast<uint64_t>(capture->blocks.size());
        return VEA_VSM_STATUS_OK;
    } catch (const std::bad_alloc&) {
        capture->plane_a.resize(old_a);
        capture->plane_b.resize(old_b);
        capture->blocks.resize(old_blocks);
        capture->block_count = static_cast<uint64_t>(old_blocks);
        return VEA_VSM_STATUS_OUT_OF_MEMORY;
    } catch (...) {
        capture->plane_a.resize(old_a);
        capture->plane_b.resize(old_b);
        capture->blocks.resize(old_blocks);
        capture->block_count = static_cast<uint64_t>(old_blocks);
        return VEA_VSM_STATUS_OUT_OF_MEMORY;
    }
}

extern "C" uint64_t vea_vsm_capture_sample_count(const VeaVsmCapture* capture) {
    if (capture == nullptr) return 0;
    std::lock_guard<std::mutex> lock(capture->mutex);
    return static_cast<uint64_t>(capture->plane_a.size());
}

extern "C" uint64_t vea_vsm_capture_block_count(const VeaVsmCapture* capture) {
    if (capture == nullptr) return 0;
    std::lock_guard<std::mutex> lock(capture->mutex);
    return capture->block_count;
}

extern "C" VeaVsmStatus vea_vsm_capture_get_block_info(
    const VeaVsmCapture* capture,
    uint64_t block_index,
    VeaVsmCapturedBlockInfo* out_info) {
    if (capture == nullptr || out_info == nullptr) {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }

    std::lock_guard<std::mutex> lock(capture->mutex);
    if (block_index >= static_cast<uint64_t>(capture->blocks.size())) {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }

    *out_info = capture->blocks[static_cast<size_t>(block_index)];
    return VEA_VSM_STATUS_OK;
}

extern "C" VeaVsmStatus vea_vsm_capture_write_wav_f32(
    const VeaVsmCapture* capture,
    const char* utf8_path) {
    if (capture == nullptr || utf8_path == nullptr || utf8_path[0] == '\0') {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }

    std::lock_guard<std::mutex> lock(capture->mutex);
    const uint64_t frames = static_cast<uint64_t>(capture->plane_a.size());
    if (frames != capture->plane_b.size()) {
        return VEA_VSM_STATUS_INVALID_ARGUMENT;
    }
    if (frames > (static_cast<uint64_t>(UINT32_MAX) - 36u) / 8u) {
        return VEA_VSM_STATUS_RIFF_LIMIT_EXCEEDED;
    }

    const uint32_t data_bytes = static_cast<uint32_t>(frames * 8u);
    const uint32_t byte_rate = capture->sample_rate * 8u;
    FILE* file = std::fopen(utf8_path, "wb");
    if (file == nullptr) return VEA_VSM_STATUS_IO_ERROR;

    bool ok = true;
    ok = ok && WriteBytes(file, "RIFF", 4);
    WriteU32(file, 36u + data_bytes);
    ok = ok && WriteBytes(file, "WAVE", 4);
    ok = ok && WriteBytes(file, "fmt ", 4);
    WriteU32(file, 16u);
    WriteU16(file, 3u);  // WAVE_FORMAT_IEEE_FLOAT
    WriteU16(file, 2u);
    WriteU32(file, capture->sample_rate);
    WriteU32(file, byte_rate);
    WriteU16(file, 8u);
    WriteU16(file, 32u);
    ok = ok && WriteBytes(file, "data", 4);
    WriteU32(file, data_bytes);

    // Write frame-interleaved channel data without changing sample values.
    for (size_t i = 0; ok && i < capture->plane_a.size(); ++i) {
        ok = WriteBytes(file, &capture->plane_a[i], sizeof(float));
        ok = ok && WriteBytes(file, &capture->plane_b[i], sizeof(float));
    }

    if (std::fclose(file) != 0) ok = false;
    return ok ? VEA_VSM_STATUS_OK : VEA_VSM_STATUS_IO_ERROR;
}

extern "C" void vea_vsm_capture_destroy(VeaVsmCapture* capture) {
    delete capture;
}
