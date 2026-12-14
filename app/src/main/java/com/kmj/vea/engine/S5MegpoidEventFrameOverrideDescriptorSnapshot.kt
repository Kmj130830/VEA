package com.kmj.vea.engine

/**
 * Owned snapshot of one contiguous native VSM event descriptor range.
 *
 * The caller must copy the bytes while the native event's +0x80/+0x88
 * range is valid. This class deliberately accepts no native address and
 * retains no pointer: it takes a defensive copy and only exposes copies.
 */
internal class S5MegpoidEventFrameOverrideDescriptorSnapshot(
    descriptorBytes: ByteArray
) {
    private val ownedBytes = descriptorBytes.copyOf()

    init {
        require(ownedBytes.size % S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES == 0) {
            "Event descriptor snapshot must contain complete 0x10-byte rows."
        }
    }

    val descriptorCount: Int
        get() = ownedBytes.size / S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES

    /** Returns an independent copy suitable for passing across another boundary. */
    fun copyBytes(): ByteArray = ownedBytes.copyOf()

    /** Decodes only from this snapshot's owned bytes. */
    fun decode(): List<S5MegpoidEventFrameOverrideTrackBuilder.Descriptor> =
        S5MegpoidEventFrameOverrideTrackBuilder.decodeDescriptors(ownedBytes)

    /** Builds the event override track without exposing the owned byte storage. */
    fun buildTrack(
        frameCount: Int,
        eventRecordOffset08Value: Long,
        eventStartFrameAt18: Long,
        initialValueBits: Int = S5MegpoidEventFrameOverrideTrackBuilder.DEFAULT_SENTINEL_BITS
    ): FloatArray = S5MegpoidEventFrameOverrideTrackBuilder.buildFromEventRecordFields(
        frameCount = frameCount,
        eventRecordOffset08Value = eventRecordOffset08Value,
        eventStartFrameAt18 = eventStartFrameAt18,
        littleEndianDescriptorBytes = ownedBytes,
        initialValueBits = initialValueBits
    )
}
