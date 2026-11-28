package com.kmj.vea.engine

/**
 * Loads the numeric-array path used by FUN_18005e120 from a stage side-input
 * object. Geometry remains explicit because the native caller supplies the
 * row count and feature width independently of the JSON payload.
 *
 * The type-3 path is supported for the recovered *F32 and *F16 markers.
 * Both typed paths are row-major; *F16 is expanded by the existing native
 * typed-tensor decoder before the padded row copy.
 */
object S5ApiFrameSideInputLoader {
    fun loadNumericProperty(
        sideInputNode: S5ModelValue.ObjectValue,
        featureWidth: Int,
        rowCount: Int
    ): S5ApiFrameStageSideInput {
        val payload = sideInputNode.fields[S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY]
            ?: throw IllegalArgumentException(
                "Side-input object is missing payload property '" +
                    S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY + "'."
            )

        val numericValues = payload as? S5ModelValue.ArrayValue
            ?: throw IllegalArgumentException(
                "Side-input payload must be a numeric array; typed-string payloads are not enabled."
            )
        val values = DoubleArray(numericValues.values.size) { index ->
            val value = numericValues.values[index] as? S5ModelValue.NumberValue
                ?: throw IllegalArgumentException(
                    "Numeric side-input payload contains a non-number at index " + index + "."
                )
            value.value
        }
        return S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
            featureMajorValues = values,
            featureWidth = featureWidth,
            rowCount = rowCount
        )
    }
    
    /**
     * Loads the typed-string branches of FUN_18005e120.
     *
     * Ghidra recovered the exact four-byte tags: *F32 and *F16. Both branches
     * copy row-major values into the padded [row][feature] descriptor. The
     * injected decoder expands *F16 values to Float32 using the existing S5
     * conversion path.
     */
    fun loadTypedStringProperty(
        sideInputNode: S5ModelValue.ObjectValue,
        featureWidth: Int,
        rowCount: Int,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiFrameStageSideInput {
        val payload = sideInputNode.fields[S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY]
            ?: throw IllegalArgumentException(
                "Side-input object is missing payload property '" +
                    S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY + "'."
            )
        val encoded = (payload as? S5ModelValue.StringValue)?.value
            ?: throw IllegalArgumentException("Typed side-input payload must be a string.")
        val marker = encoded.take(4)
        require(marker == "*F32" || marker == "*F16") {
            "Typed side-input payload must use the recovered *F32 or *F16 marker."
        }

        val expectedCount = featureWidth.toLong() * rowCount.toLong()
        require(featureWidth > 0 && rowCount > 0 &&
            expectedCount <= Int.MAX_VALUE.toLong()) {
            "Typed side-input geometry must be positive and fit in a Kotlin array."
        }
        val decoded = tensorDecoder.decodeFloatArray(encoded)
        require(decoded.size.toLong() == expectedCount) {
            "Decoded typed side-input length does not match the supplied geometry."
        }
        require(decoded.all { it.isFinite() }) {
            "Decoded typed side-input contains a non-finite value."
        }

        // Unlike the numeric JSON array branch, the native typed-string branch
        // already stores values row-major, so it does not require a transpose.
        return S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = decoded,
            featureWidth = featureWidth,
            rowCount = rowCount
        )
    }
}
