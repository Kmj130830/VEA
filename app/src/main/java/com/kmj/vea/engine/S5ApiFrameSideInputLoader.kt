package com.kmj.vea.engine

/**
 * Loads the numeric-array path used by FUN_18005e120 from a stage side-input
 * object. Geometry remains explicit because the native caller supplies the
 * row count and feature width independently of the JSON payload.
 *
 * The native type-3 string path is intentionally not accepted here until
 * its two four-byte format markers and conversion callback are identified.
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
}
