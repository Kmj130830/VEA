package com.kmj.vea.engine

/**
 * One typed tensor member inside a generic S5API frame operator object.
 *
 * Unlike the generic BlockMatrix factory adapter's fixed payload field, the
 * supplied Megpoid frame-model objects store their tensor members under the
 * ordinary hashed names "weight" and, when present, "bias".
 */
class S5ApiFrameOperatorTensorPayload internal constructor(
    val propertyName: String,
    val lookupKey: String,
    val marker: String,
    private val encodedValue: String
) {
    init {
        require(propertyName == "weight" || propertyName == "bias")
        require(marker == "*F32" || marker == "*F16") {
            "Frame operator $propertyName must use a packed *F32 or *F16 tensor."
        }
        require(encodedValue.startsWith(marker))
    }

    /** Returns the original packed value for the native BlockMatrix loader. */
    fun copyEncodedValue(): String = encodedValue

    fun decodeFloatArray(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): FloatArray {
        val decoded = tensorDecoder.decodeFloatArray(encodedValue)
        require(decoded.isNotEmpty()) {
            "Frame operator $propertyName tensor must not be empty."
        }
        require(decoded.all(Float::isFinite)) {
            "Frame operator $propertyName tensor contains a non-finite value."
        }
        return decoded
    }
}

/**
 * Hashed tensor members decoded from one actual Megpoid S5API frame operator
 * object. The bias member is optional because the native terminal operator
 * object may contain only a weight matrix.
 *
 * The index does not infer matrix dimensions, bank count, or bias broadcast
 * semantics. Those remain separate native render-state fields.
 */
class S5ApiFrameOperatorTensorIndex private constructor(
    val weight: S5ApiFrameOperatorTensorPayload,
    val bias: S5ApiFrameOperatorTensorPayload?
) {
    companion object {
        const val WEIGHT_PROPERTY_KEY = "30c16498ff30815c43d58f610a91f938"
        const val BIAS_PROPERTY_KEY = "c169d8ef47cc23f097ff312d08a6f829"

        fun from(operatorNode: S5ModelValue.ObjectValue): S5ApiFrameOperatorTensorIndex {
            val weightKey = S5ModelTensorKey.deriveParameterName("weight")
            val biasKey = S5ModelTensorKey.deriveParameterName("bias")
            check(weightKey == WEIGHT_PROPERTY_KEY && biasKey == BIAS_PROPERTY_KEY) {
                "The frame-operator tensor-name hash mapping changed unexpectedly."
            }

            val weight = requiredTensor(operatorNode, "weight", weightKey)
            val bias = optionalTensor(operatorNode, "bias", biasKey)
            return S5ApiFrameOperatorTensorIndex(weight, bias)
        }

        private fun requiredTensor(
            operatorNode: S5ModelValue.ObjectValue,
            name: String,
            key: String
        ): S5ApiFrameOperatorTensorPayload {
            val value = operatorNode.fields[key]
                ?: throw IllegalArgumentException(
                    "Frame operator object is missing its '$name' tensor property '$key'."
                )
            return tensorPayload(value, name, key)
        }

        private fun optionalTensor(
            operatorNode: S5ModelValue.ObjectValue,
            name: String,
            key: String
        ): S5ApiFrameOperatorTensorPayload? {
            val value = operatorNode.fields[key] ?: return null
            if (value is S5ModelValue.NullValue) return null
            return tensorPayload(value, name, key)
        }

        private fun tensorPayload(
            value: S5ModelValue,
            name: String,
            key: String
        ): S5ApiFrameOperatorTensorPayload {
            val encoded = (value as? S5ModelValue.StringValue)?.value
                ?: throw IllegalArgumentException(
                    "Frame operator '$name' property '$key' must be a packed tensor string."
                )
            val marker = encoded.take(4)
            require(marker == "*F32" || marker == "*F16") {
                "Frame operator '$name' property '$key' has unsupported tensor marker '$marker'."
            }
            return S5ApiFrameOperatorTensorPayload(
                propertyName = name,
                lookupKey = key,
                marker = marker,
                encodedValue = encoded
            )
        }
    }
}
