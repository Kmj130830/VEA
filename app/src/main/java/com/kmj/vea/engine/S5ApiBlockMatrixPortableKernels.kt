package com.kmj.vea.engine

/**
 * IEEE-754 binary16 to binary32 conversion used by the native F16C
 * BlockMatrix kernels (vcvtph2ps).
 */
object S5ApiIeee754Half {
    fun toFloat(valueBits: Short): Float {
        val half = valueBits.toInt() and 0xffff
        val sign = (half and 0x8000) shl 16
        val exponent = (half ushr 10) and 0x1f
        val fraction = half and 0x03ff

        val floatBits = when (exponent) {
            0 -> {
                if (fraction == 0) {
                    sign
                } else {
                    var normalized = fraction
                    var unbiasedExponent = -14
                    while ((normalized and 0x0400) == 0) {
                        normalized = normalized shl 1
                        unbiasedExponent--
                    }
                    normalized = normalized and 0x03ff
                    sign or
                        ((unbiasedExponent + 127) shl 23) or
                        (normalized shl 13)
                }
            }
            0x1f -> sign or 0x7f800000 or (fraction shl 13)
            else -> sign or
                ((exponent - 15 + 127) shl 23) or
                (fraction shl 13)
        }
        return Float.fromBits(floatBits)
    }
}

/**
 * Portable scalar equivalents of the recovered BlockMatrix vector kernels.
 *
 * The scalar computation is:
 *   output[row] += sum_k(weight[k * outputRows + row] * input[k])
 *
 * vtable +0x30 starts from the caller's existing output values and
 * accumulates. vtable +0x28 starts from zero and overwrites output.
 *
 * This preserves the mathematical operation and data layout. It does not
 * claim bit-for-bit parity with native AVX2/SSE kernels, which may differ in
 * FMA usage and reduction order. These factories are Android-safe fallbacks;
 * they do not inspect x64 CPUID tags or reuse vendor function addresses.
 */
object S5ApiBlockMatrixPortableKernels {
    fun float32Context(): S5ApiBlockMatrix32KernelContext =
        S5ApiBlockMatrix32KernelContext(
            vtable28 = float32KernelSet(accumulate = false),
            vtable30 = float32KernelSet(accumulate = true)
        )

    fun float16Context(): S5ApiBlockMatrix16KernelContext =
        S5ApiBlockMatrix16KernelContext(
            vtable28 = float16KernelSet(accumulate = false),
            vtable30 = float16KernelSet(accumulate = true)
        )

    private fun float32KernelSet(
        accumulate: Boolean
    ): S5ApiBlockMatrixFloat32KernelSet {
        val kernel = S5ApiBlockMatrixFloat32Kernel { invocation ->
            require(invocation.input.size == invocation.inputFeatures)
            require(invocation.outputElementOffset >= 0)
            for (row in 0 until invocation.outputRows) {
                val outputIndex = invocation.outputElementOffset + row
                var sum = if (accumulate) invocation.output[outputIndex] else 0f
                for (feature in 0 until invocation.inputFeatures) {
                    val weightIndex = invocation.weightElementOffset +
                        feature * invocation.outputRows + row
                    sum += invocation.weightStorage[weightIndex] * invocation.input[feature]
                }
                require(sum.isFinite()) {
                    "Portable BlockMatrix32 kernel produced a non-finite output."
                }
                invocation.output[outputIndex] = sum
            }
        }
        return S5ApiBlockMatrixFloat32KernelSet(
            rows96 = kernel,
            tail32 = kernel,
            tail64 = kernel
        )
    }

    private fun float16KernelSet(
        accumulate: Boolean
    ): S5ApiBlockMatrixFloat16KernelSet {
        val kernel = S5ApiBlockMatrixFloat16Kernel { invocation ->
            require(invocation.input.size == invocation.inputFeatures)
            require(invocation.outputElementOffset >= 0)
            for (row in 0 until invocation.outputRows) {
                val outputIndex = invocation.outputElementOffset + row
                var sum = if (accumulate) invocation.output[outputIndex] else 0f
                for (feature in 0 until invocation.inputFeatures) {
                    val weightIndex = invocation.weightElementOffset +
                        feature * invocation.outputRows + row
                    val weight = S5ApiIeee754Half.toFloat(
                        invocation.weightStorage[weightIndex]
                    )
                    sum += weight * invocation.input[feature]
                }
                require(sum.isFinite()) {
                    "Portable BlockMatrix16 kernel produced a non-finite output."
                }
                invocation.output[outputIndex] = sum
            }
        }
        return S5ApiBlockMatrixFloat16KernelSet(
            rows96 = kernel,
            tail32 = kernel,
            tail64 = kernel
        )
    }
}
