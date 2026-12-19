package com.kmj.vea.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parameters read by FUN_18012B620 for the direct (non-recursive) weighting
 * branch. Integer fields retain the native int-to-float conversion points.
 */
data class S5MegpoidNativeInterpolationParameters(
    val geometryScalar: Int,
    val currentFrequency: Float,
    val interpolationShapeCount: Int,
    val interpolationOffset: Int
)

/** Result of the scalar direct interpolation-weight stage. */
data class S5MegpoidNativeInterpolationWeights(
    val frequencyLimit: Float,
    val normalizationScale: Float,
    val interpolationTapCount: Float,
    val kernelWeights: FloatArray,
    val weightedOutput: FloatArray
)

/**
 * Ports the direct weighting branch in FUN_18012B620.
 *
 * This covers only the branch selected when the native mode byte at state
 * +0x8C is zero. It does not model the recursive coefficient/filter path.
 */
object S5MegpoidNativeInterpolationWeightsBuilder {
    private const val MIN_FREQUENCY = 1.0e-5f
    private const val DENOMINATOR_EPSILON = 1.0e-6f
    private const val KERNEL_GAIN = 0.1

    fun buildDirect(
        phaseDifferencesRadians: FloatArray,
        perOutputMultipliers: FloatArray,
        parameters: S5MegpoidNativeInterpolationParameters
    ): S5MegpoidNativeInterpolationWeights {
        require(phaseDifferencesRadians.size == perOutputMultipliers.size) {
            "Native interpolation requires one multiplier for each output sample."
        }
        require(parameters.currentFrequency.isFinite()) {
            "Native interpolation frequency must be finite."
        }
        require(phaseDifferencesRadians.all { it.isFinite() }) {
            "Native phase-difference input contains a non-finite value."
        }
        require(perOutputMultipliers.all { it.isFinite() }) {
            "Native interpolation multiplier contains a non-finite value."
        }

        val safeFrequency = if (parameters.currentFrequency <= MIN_FREQUENCY) {
            MIN_FREQUENCY
        } else {
            parameters.currentFrequency
        }
        // Native promotes the geometry/frequency expression to Double
        // before floorf, then stores the integral result back to Float.
        val frequencyLimit = floor(
            (parameters.geometryScalar.toFloat().toDouble() * 0.5) /
                safeFrequency.toDouble()
        ).toFloat()
        val normalizationDenominator = if (frequencyLimit <= 1.0f) {
            1.0f
        } else {
            frequencyLimit
        }
        // The native literal 2.0 is Double; its quotient is rounded to Float
        // before the square-root operation.
        val normalizationRatio = (
            2.0 / normalizationDenominator.toDouble()
            ).toFloat()
        val normalizationScale = sqrt(normalizationRatio)
        val positiveFrequencyGate = if (parameters.currentFrequency <= 0.0f) {
            0.0f
        } else {
            1.0f
        }

        val shapeCount = parameters.interpolationShapeCount
        val shapeCountFloat = shapeCount.toFloat()
        val interpolationTapCount = if (shapeCount < 2) {
            0.0f
        } else {
            val count = floor(
                (frequencyLimit - parameters.interpolationOffset.toFloat()) /
                    shapeCountFloat
            ) + 1.0f
            if (count <= 0.0f) 0.0f else count
        }

        val kernel = FloatArray(phaseDifferencesRadians.size)
        val weighted = FloatArray(phaseDifferencesRadians.size)
        for (index in phaseDifferencesRadians.indices) {
            val difference = phaseDifferencesRadians[index]
            var coefficient = 0.0f

            if (shapeCount < 2) {
                val halfDifference = difference * 0.5f
                val sineHalf = sin(halfDifference)
                val denominator = sineHalf + sineHalf
                if (DENOMINATOR_EPSILON < abs(denominator)) {
                    val cosineHalf = cos(halfDifference)
                    val cosineLimit = cos((frequencyLimit + 0.5f) * difference)
                    coefficient = (cosineHalf - cosineLimit) / denominator
                }
            } else if (interpolationTapCount > 0.0f) {
                val halfShapeDifference = shapeCountFloat * 0.5f * difference
                val denominator = sin(halfShapeDifference)
                if (abs(denominator) <= DENOMINATOR_EPSILON) {
                    coefficient = sin(
                        difference * parameters.interpolationOffset.toFloat()
                    ) * interpolationTapCount
                } else {
                    val upperShape = (
                        (interpolationTapCount - 1.0f) * shapeCountFloat * 0.5f +
                            parameters.interpolationOffset.toFloat()
                        ) * difference
                    val upperSine = sin(upperShape)
                    val repeatedSine = sin(halfShapeDifference * interpolationTapCount)
                    coefficient = (upperSine * repeatedSine) / denominator
                }
            }

            // The native expression rounds the Float*Float product first,
            // then applies the 0.1 literal and positivity gate in double
            // precision before storing back to float.
            coefficient = (
                (coefficient * normalizationScale).toDouble() *
                    KERNEL_GAIN * positiveFrequencyGate.toDouble()
                ).toFloat()
            kernel[index] = coefficient
            weighted[index] = coefficient * perOutputMultipliers[index]
        }

        return S5MegpoidNativeInterpolationWeights(
            frequencyLimit = frequencyLimit,
            normalizationScale = normalizationScale,
            interpolationTapCount = interpolationTapCount,
            kernelWeights = kernel,
            weightedOutput = weighted
        )
    }

    /**
     * Ports the recursive branch selected when native state byte +0x8C is
     * nonzero. The raw kernel is first materialized in the alternate +0xA0
     * buffer; the recurrence is then evaluated in Double precision and the
     * accumulator is rounded to Float before multiplication by the +0x20
     * per-output vector into the normal +0x48 scratch output.
     *
     * Native recurrence (one invocation starts with both histories at zero):
     *   accumulator = (rawKernel + previousRawKernel) * coefficientA
     *                 + previousAccumulator * coefficientB
     *   output = float(accumulator) * perOutputMultiplier
     */
    fun buildRecursive(
        phaseDifferencesRadians: FloatArray,
        perOutputMultipliers: FloatArray,
        parameters: S5MegpoidNativeInterpolationParameters,
        recursiveCoefficientA: Double,
        recursiveCoefficientB: Double
    ): S5MegpoidNativeRecursiveInterpolationResult {
        require(recursiveCoefficientA.isFinite() && recursiveCoefficientB.isFinite()) {
            "Native recursive interpolation coefficients must be finite."
        }

        // Reuse the scalar kernel stage. Its direct weighted output is not
        // consumed in recursive mode; native stores the raw kernel separately.
        val kernelStage = buildDirect(
            phaseDifferencesRadians = phaseDifferencesRadians,
            perOutputMultipliers = perOutputMultipliers,
            parameters = parameters
        )
        val recursiveOutput = FloatArray(kernelStage.kernelWeights.size)
        val accumulatorTrace = DoubleArray(kernelStage.kernelWeights.size)
        var previousRawKernel = 0.0
        var previousAccumulator = 0.0

        for (index in kernelStage.kernelWeights.indices) {
            val rawKernel = kernelStage.kernelWeights[index].toDouble()
            val accumulator =
                (rawKernel + previousRawKernel) * recursiveCoefficientA +
                    previousAccumulator * recursiveCoefficientB
            accumulatorTrace[index] = accumulator

            // Native casts the Double accumulator to float before the final
            // multiplication by the per-output float vector.
            recursiveOutput[index] =
                accumulator.toFloat() * perOutputMultipliers[index]

            previousRawKernel = rawKernel
            previousAccumulator = accumulator
        }

        return S5MegpoidNativeRecursiveInterpolationResult(
            rawKernelBuffer = kernelStage.kernelWeights.copyOf(),
            accumulatorTrace = accumulatorTrace,
            weightedOutput = recursiveOutput
        )
    }
}

data class S5MegpoidNativeRecursiveInterpolationResult(
    /** Values materialized in native alternate buffer state +0xA0. */
    val rawKernelBuffer: FloatArray,
    /** Double-precision recurrence state before the native Float cast. */
    val accumulatorTrace: DoubleArray,
    /** Values written to the native +0x48 transform scratch buffer. */
    val weightedOutput: FloatArray
)
