package com.kmj.vea.engine

/**
 * Voicebank-neutral float-vector history ring used by S5API
 * FUN_180076080's initial operator list and the nested stage operator lists.
 *
 * Native descriptor words observed at the call site:
 * - word +0: copied element count for one frame;
 * - word +1: per-slot float stride;
 * - word +2: monotonically advanced write cursor;
 * - word +4: slot mask (capacity - 1);
 * - word +6: ring data pointer.
 *
 * The initial operator list uses a unit delay step:
 *   ((writeCursor - operatorIndex - 1) & mask) * slotStride
 *
 * The nested 0x38-byte stage records instead obtain a stage-specific delay
 * step from an integer array in the enclosing state. Their operator list
 * reads:
 *   ((writeCursor - operatorIndex * stageDelayStep - 1) & mask) * slotStride
 *
 * [readDelayed] and [appendAndReadDelayed] retain the initial/unit-step
 * behavior. The explicit *WithStep methods cover the nested stage path.
 * This class does not execute vtable-backed operators or infer model weights.
 */
class S5ApiFrameHistoryRing(
    val elementCount: Int,
    val slotStride: Int,
    val historySlots: Int
) {
    private val mask: Int
    private val storage: FloatArray
    private var writeCursor = 0L

    init {
        require(elementCount > 0) {
            "Frame history element count must be positive."
        }
        require(slotStride >= elementCount) {
            "Frame history slot stride must be at least elementCount."
        }
        require(historySlots >= 1 && (historySlots and (historySlots - 1)) == 0) {
            "Frame history slot count must be a positive power of two."
        }
        val storageSize = slotStride.toLong() * historySlots.toLong()
        require(storageSize <= Int.MAX_VALUE.toLong()) {
            "Frame history allocation exceeds the Kotlin FloatArray limit."
        }
        mask = historySlots - 1
        storage = FloatArray(storageSize.toInt())
    }

    val cursor: Long
        @Synchronized get() = writeCursor

    /** Writes one frame at cursor & mask, then advances the native cursor. */
    @Synchronized
    fun append(frame: FloatArray): Long {
        require(frame.size == elementCount) {
            "Frame history append requires exactly $elementCount values."
        }
        require(frame.all { it.isFinite() }) {
            "Frame history append contains a non-finite value."
        }
        check(writeCursor < Long.MAX_VALUE) {
            "Frame history cursor overflowed."
        }

        val slot = (writeCursor and mask.toLong()).toInt()
        val offset = slot * slotStride
        storage.fill(0f, offset, offset + slotStride)
        frame.copyInto(storage, destinationOffset = offset)
        val writtenSequence = writeCursor
        writeCursor++
        return writtenSequence
    }

    /**
     * Reads the frame at the native delayed slot after the latest append:
     * age zero is the just-appended frame, age one the previous frame.
     *
     * Unwritten startup history remains zero-filled, matching the native
     * zero-initialized ring allocation.
     */
    @Synchronized
    fun readDelayed(operatorIndex: Int): FloatArray =
        readDelayedWithStep(operatorIndex, delayStep = 1)

    /**
     * Reads a native delayed slot where source age advances by [delayStep]
     * for each operator in the list:
     * slot = (writeCursor - operatorIndex * delayStep - 1) & slotMask.
     */
    @Synchronized
    fun readDelayedWithStep(operatorIndex: Int, delayStep: Int): FloatArray {
        require(operatorIndex >= 0) {
            "Frame history operator index cannot be negative."
        }
        require(delayStep >= 0) {
            "Frame history delay step must be non-negative for a valid native ring."
        }
        val age = operatorIndex.toLong() * delayStep.toLong()
        val slot = ((writeCursor - age - 1L) and mask.toLong()).toInt()
        val offset = slot * slotStride
        return storage.copyOfRange(offset, offset + elementCount)
    }

    /**
     * Appends one frame and snapshots the delayed inputs for a contiguous
     * operator list under one lock.
     *
     * The returned delayed frame at index 0 is the just-appended frame,
     * index 1 is the preceding frame, and so forth. Keeping the append and
     * reads atomic prevents concurrent frame submissions from shifting the
     * history between operators in the same native frame tick.
     */
    @Synchronized
    fun appendAndReadDelayed(
        frame: FloatArray,
        delayedFrameCount: Int
    ): S5ApiFrameHistoryReadBatch {
        require(delayedFrameCount >= 0) {
            "Delayed frame count cannot be negative."
        }
        return appendAndReadDelayedWithStep(frame, delayedFrameCount, delayStep = 1)
    }

    /** Appends and snapshots a nested stage list with its per-stage delay step. */
    @Synchronized
    fun appendAndReadDelayedWithStep(
        frame: FloatArray,
        delayedFrameCount: Int,
        delayStep: Int
    ): S5ApiFrameHistoryReadBatch {
        require(delayedFrameCount >= 0) {
            "Delayed frame count cannot be negative."
        }
        require(delayStep >= 0) {
            "Frame history delay step must be non-negative for a valid native ring."
        }
        val sequence = append(frame)
        val delayed = List(delayedFrameCount) { operatorIndex ->
            readDelayedWithStep(operatorIndex, delayStep)
        }
        return S5ApiFrameHistoryReadBatch(sequence, delayed, delayStep)
    }

    /** Reads a physical ring slot by index, independent of the current cursor. */
    @Synchronized
    fun readSlot(slotIndex: Int): FloatArray {
        require(slotIndex in 0 until historySlots)
        val offset = slotIndex * slotStride
        return storage.copyOfRange(offset, offset + elementCount)
    }

    /** Returns ring slots oldest-to-newest relative to the next write slot. */
    @Synchronized
    fun copyHistoryOldestToNewest(): FloatArray {
        val result = FloatArray(storage.size)
        val nextSlot = (writeCursor and mask.toLong()).toInt()
        for (age in 0 until historySlots) {
            val sourceSlot = (nextSlot + age) and mask
            val destinationOffset = age * slotStride
            storage.copyInto(
                destination = result,
                destinationOffset = destinationOffset,
                startIndex = sourceSlot * slotStride,
                endIndex = sourceSlot * slotStride + slotStride
            )
        }
        return result
    }

    @Synchronized
    fun reset() {
        storage.fill(0f)
        writeCursor = 0L
    }
}


/**
 * Owned delayed-frame snapshot captured immediately after one ring append.
 * Each access returns a fresh array so operator code cannot mutate the
 * retained snapshot or the underlying history ring.
 */
class S5ApiFrameHistoryReadBatch internal constructor(
    val writeSequence: Long,
    delayedFrames: List<FloatArray>,
    val delayStep: Int = 1
) {
    private val frames = delayedFrames.map(FloatArray::copyOf)

    init {
        require(writeSequence >= 0L)
        require(delayStep >= 0)
        require(frames.all { it.all(Float::isFinite) }) {
            "Delayed frame snapshot contains a non-finite value."
        }
        require(frames.map { it.size }.distinct().size <= 1) {
            "Delayed frame snapshot rows must have a consistent width."
        }
    }

    val frameCount: Int
        get() = frames.size

    val featureWidth: Int
        get() = frames.firstOrNull()?.size ?: 0

    fun delayedFrame(operatorIndex: Int): FloatArray {
        require(operatorIndex in frames.indices) {
            "Delayed operator index is outside this frame snapshot."
        }
        return frames[operatorIndex].copyOf()
    }

    fun copyDelayedFrames(): List<FloatArray> =
        frames.map(FloatArray::copyOf)
}
