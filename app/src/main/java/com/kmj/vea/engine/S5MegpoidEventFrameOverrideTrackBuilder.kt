package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Expands the per-event 16-byte frame override descriptors used by
 * FUN_18009CD20 before it calls FUN_1801454A0.
 *
 * Native layout, interpreted conservatively:
 * - +0x00: signed 64-bit frame index
 * - +0x08: 32-bit value word copied to the float override vector
 * - +0x0C: opaque 32-bit word (not read by the visible expansion loop)
 *
 * The vector is initialized with the exact DAT_180351FC8 bit pattern
 * (-FLT_MAX). Consecutive descriptors fill [currentFrame, nextFrame)
 * with the current descriptor's value; the final descriptor writes its
 * value at its own frame index. The native base offset is retained as an
 * explicit argument and is not inferred from event timing here.
 */
internal object S5MegpoidEventFrameOverrideTrackBuilder {
    const val DESCRIPTOR_BYTES = 0x10
    const val DEFAULT_SENTINEL_BITS: Int = -8388609
    val DEFAULT_SENTINEL: Float = Float.fromBits(DEFAULT_SENTINEL_BITS)

    data class Descriptor(
        val frameIndex: Long,
        val valueBits: Int,
        val opaqueWordAt0C: Int = 0
    )

    /**
     * Decodes an owned copy of the native contiguous descriptor range.
     *
     * The target is Windows x64, so each 16-byte row is read little-endian.
     * The +0x08 value remains an Int bit pattern rather than being converted
     * to Float; this preserves NaN payloads and the native sentinel exactly.
     */
    fun decodeDescriptors(littleEndianBytes: ByteArray): List<Descriptor> {
        require(littleEndianBytes.size % DESCRIPTOR_BYTES == 0) {
            "Descriptor bytes must contain complete 0x10-byte rows."
        }
        if (littleEndianBytes.isEmpty()) return emptyList()

        val source = ByteBuffer.wrap(littleEndianBytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = littleEndianBytes.size / DESCRIPTOR_BYTES
        return List(count) { index ->
            val offset = index * DESCRIPTOR_BYTES
            Descriptor(
                frameIndex = source.getLong(offset),
                valueBits = source.getInt(offset + 0x08),
                opaqueWordAt0C = source.getInt(offset + 0x0C)
            )
        }
    }

    /**
     * Binary-input convenience boundary. The byte array must be a copied
     * contiguous range of 16-byte native descriptors; raw native pointers
     * and begin/end ownership are deliberately handled by the caller.
     */
    fun buildFromRawDescriptors(
        frameCount: Int,
        frameBaseOffset: Long,
        littleEndianDescriptorBytes: ByteArray,
        initialValueBits: Int = DEFAULT_SENTINEL_BITS
    ): FloatArray = build(
        frameCount = frameCount,
        frameBaseOffset = frameBaseOffset,
        descriptors = decodeDescriptors(littleEndianDescriptorBytes),
        initialValueBits = initialValueBits
    )

    /**
     * Builds one event's override track using the two signed 64-bit fields
     * consumed by FUN_18009CD20:
     *
     *   descriptorFrameBaseOffset = eventRecord[+0x08] - eventRecord[+0x18]
     *
     * +0x18 is the event's inclusive start-frame index used by the event
     * loop. +0x08 is retained as a raw source value; this method does not
     * assign it a UI-facing semantic name. The +0x80/+0x88 descriptor
     * pointer range must already have been copied to [littleEndianDescriptorBytes].
     */
    fun buildFromEventRecordFields(
        frameCount: Int,
        eventRecordOffset08Value: Long,
        eventStartFrameAt18: Long,
        littleEndianDescriptorBytes: ByteArray,
        initialValueBits: Int = DEFAULT_SENTINEL_BITS
    ): FloatArray {
        val frameBaseOffset = Math.subtractExact(
            eventRecordOffset08Value,
            eventStartFrameAt18
        )
        return buildFromRawDescriptors(
            frameCount = frameCount,
            frameBaseOffset = frameBaseOffset,
            littleEndianDescriptorBytes = littleEndianDescriptorBytes,
            initialValueBits = initialValueBits
        )
    }

    /**
     * Mirrors the native piecewise fill.
     *
     * For intermediate intervals, negative translated indices write slot
     * zero, in-range indices write their matching slot, and the first
     * translated index >= frameCount aborts the remaining descriptor fill.
     * The final descriptor is a point write, not an open-ended fill.
     *
     * [frameBaseOffset] is the native signed offset added to descriptor
     * frame indices. Every descriptor field remains a raw word except the
     * 64-bit frame index.
     */
    fun build(
        frameCount: Int,
        frameBaseOffset: Long,
        descriptors: List<Descriptor>,
        initialValueBits: Int = DEFAULT_SENTINEL_BITS
    ): FloatArray {
        require(frameCount > 0) { "Frame count must be greater than zero." }

        val output = FloatArray(frameCount) {
            Float.fromBits(initialValueBits)
        }
        if (descriptors.isEmpty()) return output

        var currentFrame = descriptors.first().frameIndex
        var currentValueBits = descriptors.first().valueBits
        var abortedByPositiveOutOfRange = false

        for (descriptorIndex in 1 until descriptors.size) {
            val next = descriptors[descriptorIndex]
            if (currentFrame < next.frameIndex) {
                val translatedStart = Math.addExact(frameBaseOffset, currentFrame)
                val translatedEnd = Math.addExact(frameBaseOffset, next.frameIndex)

                // The native loop repeatedly writes slot zero for every
                // translated negative frame; one equivalent write is enough.
                if (translatedStart < 0L) {
                    output[0] = Float.fromBits(currentValueBits)
                }

                val firstWritable = maxOf(0L, translatedStart)
                val endExclusive = minOf(frameCount.toLong(), translatedEnd)
                if (firstWritable < endExclusive) {
                    val value = Float.fromBits(currentValueBits)
                    for (frame in firstWritable until endExclusive) {
                        output[frame.toInt()] = value
                    }
                }

                // Native code exits the descriptor-expansion loop on the
                // first positive out-of-range interval element.
                if (translatedStart >= frameCount.toLong() ||
                    translatedEnd > frameCount.toLong()
                ) {
                    abortedByPositiveOutOfRange = true
                    break
                }
            }

            currentFrame = next.frameIndex
            currentValueBits = next.valueBits
        }

        if (!abortedByPositiveOutOfRange) {
            val translatedTerminal = Math.addExact(frameBaseOffset, currentFrame)
            when {
                translatedTerminal < 0L -> output[0] = Float.fromBits(currentValueBits)
                translatedTerminal < frameCount.toLong() ->
                    output[translatedTerminal.toInt()] = Float.fromBits(currentValueBits)
                // The native terminal point write is silently skipped when
                // its translated index is beyond the output vector.
            }
        }

        return output
    }
}
