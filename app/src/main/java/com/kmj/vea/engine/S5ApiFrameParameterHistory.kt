package com.kmj.vea.engine

/**
 * Owned copy of FUN_1800656e0's parameter-history matrix.
 *
 * Native descriptor fields are:
 * - elementCount = column count / selected frame width;
 * - frameCount = row count / number of physical history rows;
 * - rowStrideElements = alignUpToEight(elementCount);
 * - storage = [frame][paddedFeature].
 *
 * The model payload itself is row-major [frame][feature]. Padding is only
 * present in the native destination buffer; selection never exposes it.
 */
class S5ApiFrameParameterHistory private constructor(
    val frameCount: Int,
    val frameWidth: Int,
    val rowStrideElements: Int,
    paddedFrameMajorValues: FloatArray
) {
    private val paddedValues = paddedFrameMajorValues.copyOf()

    init {
        require(frameCount > 0 && frameWidth > 0)
        require(rowStrideElements >= frameWidth && (rowStrideElements and 7) == 0)
        require(paddedValues.size.toLong() ==
            frameCount.toLong() * rowStrideElements.toLong()) {
            "Parameter-history storage does not match its padded frame geometry."
        }
        require(paddedValues.all { it.isFinite() }) {
            "Parameter-history storage contains a non-finite value."
        }
    }

    /** Selects or interpolates one native physical history row. */
    fun selectFromNativeControls(
        firstFrameIndex: Int,
        param8: Float,
        param9: Float
    ): FloatArray {
        require(firstFrameIndex in 0 until frameCount) {
            "First parameter-history frame index is outside the native history matrix."
        }
        require(param8.isFinite()) { "Native history selector param_8 must be finite." }
        val secondFrameIndex = if (param8 < 0f) {
            null
        } else {
            require(param8.toDouble() <= Int.MAX_VALUE.toDouble()) {
                "Native history selector param_8 exceeds the supported index range."
            }
            param8.toInt().also {
                require(it in 0 until frameCount) {
                    "Second parameter-history frame index is outside the native history matrix."
                }
            }
        }

        if (secondFrameIndex == null) {
            return copyFrame(firstFrameIndex)
        }

        require(param9.isFinite()) {
            "Native history interpolation weight must be finite."
        }
        val weight = param9.coerceIn(0f, 1f)
        val inverseWeight = 1f - weight
        val firstOffset = firstFrameIndex * rowStrideElements
        val secondOffset = secondFrameIndex * rowStrideElements
        return FloatArray(frameWidth) { feature ->
            inverseWeight * paddedValues[firstOffset + feature] +
                weight * paddedValues[secondOffset + feature]
        }
    }

    fun copyFrame(frameIndex: Int): FloatArray {
        require(frameIndex in 0 until frameCount)
        val offset = frameIndex * rowStrideElements
        return paddedValues.copyOfRange(offset, offset + frameWidth)
    }

    /** Returns the exact padded native storage shape for diagnostics/tests. */
    fun copyPaddedStorage(): FloatArray = paddedValues.copyOf()

    /** Returns compact row-major [frame][feature] storage. */
    fun copyCompactRows(): FloatArray {
        val compact = FloatArray(Math.multiplyExact(frameCount, frameWidth))
        for (frame in 0 until frameCount) {
            copyFrame(frame).copyInto(compact, destinationOffset = frame * frameWidth)
        }
        return compact
    }

    companion object {
        fun fromNativeRows(
            values: FloatArray,
            frameCount: Int,
            frameWidth: Int
        ): S5ApiFrameParameterHistory {
            require(frameCount > 0 && frameWidth > 0) {
                "Parameter-history frame count and width must be positive."
            }
            val expected = frameCount.toLong() * frameWidth.toLong()
            require(expected <= Int.MAX_VALUE.toLong() && expected == values.size.toLong()) {
                "Parameter-history payload must contain frameCount * frameWidth values."
            }
            require(values.all { it.isFinite() }) {
                "Parameter-history payload contains a non-finite value."
            }
            val strideLong = (frameWidth.toLong() + 7L) and -8L
            val storageCount = strideLong * frameCount.toLong()
            require(strideLong <= Int.MAX_VALUE.toLong() &&
                storageCount <= Int.MAX_VALUE.toLong()) {
                "Padded parameter-history allocation exceeds the Kotlin array limit."
            }
            val stride = strideLong.toInt()
            val padded = FloatArray(storageCount.toInt())
            for (frame in 0 until frameCount) {
                values.copyInto(
                    destination = padded,
                    destinationOffset = frame * stride,
                    startIndex = frame * frameWidth,
                    endIndex = (frame + 1) * frameWidth
                )
            }
            return S5ApiFrameParameterHistory(
                frameCount = frameCount,
                frameWidth = frameWidth,
                rowStrideElements = stride,
                paddedFrameMajorValues = padded
            )
        }
    }
}

/**
 * Port of the root auxiliary history-object materializer in FUN_1800656e0.
 *
 * Numeric arrays are native type-4 data and typed strings are the recovered
 * typed F32 or F16 type-3 data. All decoded sources are feature-row-major; the
 * destination is padded to an eight-float frame stride, matching the native
 * descriptor at state +0x10.
 */
object S5ApiFrameParameterHistoryLoader {
    fun loadOrNull(
        modelTree: S5ApiFrameModelTreeIndex,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiFrameParameterHistory? {
        val frameWidth = modelTree.auxiliaryHistoryMatrixColumnCount
        if (frameWidth == 0) return null
        val frameCount = modelTree.auxiliaryHistoryMatrixRowCount
        require(frameCount > 0) {
            "Native auxiliary history matrix has columns but no rows."
        }
        val node = modelTree.auxiliaryHistoryNode
            ?: throw IllegalArgumentException(
                "Native auxiliary history dimensions are nonzero but its model object is missing."
            )
        val payload = node.fields[S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY]
            ?: throw IllegalArgumentException(
                "Auxiliary history object is missing payload property '" +
                    S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY + "'."
            )
        val expectedCount = frameCount.toLong() * frameWidth.toLong()
        require(expectedCount <= Int.MAX_VALUE.toLong()) {
            "Auxiliary history payload exceeds the supported FloatArray size."
        }
        val values = when (payload) {
            is S5ModelValue.ArrayValue -> FloatArray(payload.values.size) { index ->
                val number = payload.values[index] as? S5ModelValue.NumberValue
                    ?: throw IllegalArgumentException(
                        "Auxiliary history numeric payload contains a non-number at index " +
                            index + "."
                    )
                number.value.toFloat().also {
                    require(it.isFinite()) {
                        "Auxiliary history double-to-float conversion produced a non-finite value."
                    }
                }
            }

            is S5ModelValue.StringValue -> {
                require(payload.value.startsWith("*F32") || payload.value.startsWith("*F16")) {
                    "Auxiliary history typed payload must use *F32 or *F16."
                }
                tensorDecoder.decodeFloatArray(payload.value)
            }

            else -> throw IllegalArgumentException(
                "Auxiliary history payload must be a numeric array or packed *F32/*F16 string."
            )
        }
        require(values.size.toLong() == expectedCount) {
            "Auxiliary history payload element count does not match its native row/column dimensions."
        }
        require(values.all { it.isFinite() }) {
            "Auxiliary history payload contains a non-finite value."
        }
        return S5ApiFrameParameterHistory.fromNativeRows(
            values = values,
            frameCount = frameCount,
            frameWidth = frameWidth
        )
    }
}
