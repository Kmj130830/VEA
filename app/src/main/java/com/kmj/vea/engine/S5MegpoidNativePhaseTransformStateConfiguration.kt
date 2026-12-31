package com.kmj.vea.engine

import kotlin.math.PI
import kotlin.math.tan

/**
 * The twelve arguments forwarded by FUN_1801292f0 to FUN_180128ee0.
 *
 * [interpolationShapeCount] and [nextStateIndex] are renderer-state controls:
 * the scalar path supplies 0/0; the batched path supplies the state count and
 * the next cyclic state index. They are not derived from the FFT geometry.
 */
data class S5MegpoidNativePhaseTransformConstructorArguments(
    val frameSampleCount: Int,
    val windowGeometry: Int,
    val fftSize: Int,
    val phaseScale: Float,
    val windowCoreLength: Int,
    val invertOddComplexBins: Boolean,
    val windowShapeMode: Int,
    val interpolationShapeCount: Int,
    val nextStateIndex: Int,
    val recursiveFrequency: Float,
    val recursiveMode: Int
)

/**
 * Validated native state configuration for one FUN_180128ee0 instance.
 *
 * This captures the state fields which are directly established by the
 * constructor: frame window, phase-history ring geometry, frequency scale,
 * odd-bin sign control, interpolation shape/offset, and optional recursive
 * coefficients. The embedded FFT executor plan/workspace remains a separate
 * resource and is not allocated by this descriptor.
 */
class S5MegpoidNativePhaseTransformStateConfiguration private constructor(
    val frameSampleCount: Int,
    val windowGeometry: Int,
    val fftSize: Int,
    val frequencyGeometryScalar: Int,
    val windowCoreLength: Int,
    val windowShapeMode: Int,
    val invertOddComplexBins: Boolean,
    val interpolationShapeCount: Int,
    val interpolationOffset: Int,
    val recursiveModeEnabled: Boolean,
    val recursiveMode: Int,
    val recursiveCoefficientA: Double,
    val recursiveCoefficientB: Double,
    val phaseHistoryLagBlocks: Int,
    val phaseHistoryLeftPadding: Int,
    val fftHalfSize: Int,
    val phaseHistoryMask: Int,
    frameWindow: FloatArray
) {
    private val windowValues = frameWindow.copyOf()

    val phaseHistoryCapacity: Int
        get() = phaseHistoryMask + 1

    val phaseWindowSize: Int
        get() = windowValues.size

    init {
        require(windowValues.size == windowGeometry)
        require(windowValues.all { it.isFinite() })
        require(phaseHistoryMask >= 0 &&
            (phaseHistoryCapacity and (phaseHistoryCapacity - 1)) == 0) {
            "Phase-history mask must describe a power-of-two sample ring."
        }
        require(phaseHistoryCapacity.toLong() > phaseHistoryMask.toLong())
        require(recursiveCoefficientA.isFinite() && recursiveCoefficientB.isFinite()) {
            "Recursive phase-transform coefficients must be finite."
        }
    }

    fun copyFrameWindow(): FloatArray = windowValues.copyOf()

    /** Parameters consumed by the already ported direct/recursive interpolation kernels. */
    fun interpolationParameters(
        currentFrequencyHz: Float
    ): S5MegpoidNativeInterpolationParameters =
        S5MegpoidNativeInterpolationParameters(
            geometryScalar = frequencyGeometryScalar,
            currentFrequency = currentFrequencyHz,
            interpolationShapeCount = interpolationShapeCount,
            interpolationOffset = interpolationOffset
        )

    /** Creates the phase-history ring with the constructor-derived native mask. */
    fun createHistoryBuffer(): S5MegpoidPhaseTransformHistoryBuffer =
        S5MegpoidPhaseTransformHistoryBuffer(historyMask = phaseHistoryMask)

    /**
     * Runs the already recovered interpolation part of FUN_18012b620 using
     * this state's frame window and native interpolation controls.
     *
     * FFT execution and odd-bin sign inversion remain separate stages; this
     * result is the exact float track to hand to the state's FFT executor.
     */
    fun interpolatePhaseDifferences(
        phaseDifferencesRadians: FloatArray,
        currentFrequencyHz: Float
    ): S5MegpoidNativePhaseTransformInterpolatedFrame {
        require(phaseDifferencesRadians.size == fftSize) {
            "Phase-difference track must match the configured FFT size."
        }
        require(phaseDifferencesRadians.all { it.isFinite() }) {
            "Phase-difference track contains a non-finite sample."
        }
        val multipliers = copyFrameWindow()
        val parameters = interpolationParameters(currentFrequencyHz)

        return if (recursiveModeEnabled) {
            val recursive = S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive(
                phaseDifferencesRadians = phaseDifferencesRadians,
                perOutputMultipliers = multipliers,
                parameters = parameters,
                recursiveCoefficientA = recursiveCoefficientA,
                recursiveCoefficientB = recursiveCoefficientB
            )
            S5MegpoidNativePhaseTransformInterpolatedFrame(
                recursive = true,
                rawKernelWeights = recursive.rawKernelBuffer,
                weightedOutput = recursive.weightedOutput,
                recursiveAccumulatorTrace = recursive.accumulatorTrace
            )
        } else {
            val direct = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
                phaseDifferencesRadians = phaseDifferencesRadians,
                perOutputMultipliers = multipliers,
                parameters = parameters
            )
            S5MegpoidNativePhaseTransformInterpolatedFrame(
                recursive = false,
                rawKernelWeights = direct.kernelWeights,
                weightedOutput = direct.weightedOutput,
                recursiveAccumulatorTrace = null
            )
        }
    }

    companion object {
        fun build(
            arguments: S5MegpoidNativePhaseTransformConstructorArguments
        ): S5MegpoidNativePhaseTransformStateConfiguration {
            require(arguments.frameSampleCount > 0) {
                "Native phase-transform frame sample count must be positive."
            }
            require(arguments.windowGeometry >= 2) {
                "Native phase-transform window geometry must be at least two samples."
            }
            require(arguments.fftSize >= 2 &&
                (arguments.fftSize and (arguments.fftSize - 1)) == 0) {
                "Native phase-transform FFT size must be a radix-2 size of at least two."
            }
            // The recovered AI Megpoid caller passes root[1] as both values.
            // Retain that invariant for this implementation instead of making
            // the window/FFT length mismatch silently index a short array.
            require(arguments.windowGeometry == arguments.fftSize) {
                "The native phase-transform window and FFT lengths must match."
            }
            require(arguments.frameSampleCount <= arguments.fftSize) {
                "Native phase-transform frame hop cannot exceed the FFT size."
            }
            require(arguments.phaseScale.isFinite() &&
                arguments.phaseScale > 0f &&
                arguments.phaseScale <= Int.MAX_VALUE.toFloat()) {
                "Native phase-transform phase scale must convert to a positive int."
            }
            require(arguments.windowCoreLength >= 0 &&
                arguments.windowCoreLength <= arguments.windowGeometry) {
                "Native phase-transform window core length is outside the frame geometry."
            }
            require(arguments.interpolationShapeCount >= 0) {
                "Native interpolation shape count cannot be negative."
            }
            require(arguments.recursiveFrequency.isFinite()) {
                "Native recursive phase frequency must be finite."
            }

            val shapeCount = arguments.interpolationShapeCount
            val nextIndex = arguments.nextStateIndex
            require(
                if (shapeCount == 0) nextIndex == 0
                else shapeCount >= 2 && nextIndex in 0 until shapeCount
            ) {
                "Native phase-transform state count/index must be 0/0 or a valid multi-state pair."
            }

            // FUN_180128ee0: param[0x22] = param10, falling back to param9
            // only when param10 is below one. In the multi-state loop this is
            // the next cyclic state index; when it wraps to zero it falls back
            // to the full state count.
            val interpolationOffset = if (nextIndex < 1) shapeCount else nextIndex

            val phaseScaleInt = arguments.phaseScale.toInt()
            require(phaseScaleInt > 0) {
                "Native phase-transform phase scale truncates to zero."
            }

            val recursiveEnabled = arguments.recursiveFrequency > 0f
            val recursiveA: Double
            val recursiveB: Double
            if (recursiveEnabled) {
                require(arguments.recursiveMode == 1) {
                    "Native FUN_180128ee0 raises E101B when recursive phase mode is enabled without mode 1."
                }
                val tangent = tan(
                    arguments.recursiveFrequency.toDouble() * PI /
                        arguments.phaseScale.toDouble()
                )
                require(tangent.isFinite() && tangent != 0.0) {
                    "Native recursive phase coefficient tangent is singular."
                }
                val denominator = 1.0 / tangent + 1.0
                recursiveA = 1.0 / denominator
                recursiveB = -((1.0 - 1.0 / tangent) / denominator)
            } else {
                recursiveA = 0.0
                recursiveB = 0.0
            }

            val lagBlocks = ceilDiv(arguments.windowGeometry, arguments.frameSampleCount) + 1
            val leftPadding =
                (arguments.fftSize - arguments.frameSampleCount) / 2 // native signed division
            val ringMaskSeed = (
                (lagBlocks.toLong() + 1L) * arguments.frameSampleCount.toLong() +
                    leftPadding.toLong() +
                    arguments.fftSize.toLong() +
                    arguments.frameSampleCount.toLong() - 1L
                )
            require(ringMaskSeed >= 0L && ringMaskSeed < Int.MAX_VALUE.toLong()) {
                "Native phase-history ring geometry exceeds Android array limits."
            }
            val mask = nextPowerOfTwoMask(ringMaskSeed)

            val window = S5MegpoidFrameWindowBuilder.build(
                totalLength = arguments.windowGeometry,
                coreLength = arguments.windowCoreLength,
                shapeMode = arguments.windowShapeMode
            )

            return S5MegpoidNativePhaseTransformStateConfiguration(
                frameSampleCount = arguments.frameSampleCount,
                windowGeometry = arguments.windowGeometry,
                fftSize = arguments.fftSize,
                frequencyGeometryScalar = phaseScaleInt,
                windowCoreLength = arguments.windowCoreLength,
                windowShapeMode = arguments.windowShapeMode,
                invertOddComplexBins = arguments.invertOddComplexBins,
                interpolationShapeCount = shapeCount,
                interpolationOffset = interpolationOffset,
                recursiveModeEnabled = recursiveEnabled,
                recursiveMode = arguments.recursiveMode,
                recursiveCoefficientA = recursiveA,
                recursiveCoefficientB = recursiveB,
                phaseHistoryLagBlocks = lagBlocks,
                phaseHistoryLeftPadding = leftPadding,
                fftHalfSize = arguments.fftSize / 2,
                phaseHistoryMask = mask,
                frameWindow = window
            )
        }

        private fun ceilDiv(value: Int, divisor: Int): Int {
            val quotient = value / divisor
            return if (value % divisor == 0) quotient else Math.addExact(quotient, 1)
        }

        /**
         * Ports the native OR-shift mask expansion. The returned value is
         * capacity-1; the allocated vector therefore contains mask+1 floats.
         */
        private fun nextPowerOfTwoMask(minimumIndex: Long): Int {
            require(minimumIndex >= 0L && minimumIndex < Int.MAX_VALUE.toLong())
            var mask = minimumIndex
            var shift = 1
            while (shift < 32) {
                mask = mask or (mask ushr shift)
                shift = shift shl 1
            }
            require(mask < Int.MAX_VALUE.toLong()) {
                "Native phase-history ring mask exceeds Android array limits."
            }
            val capacity = mask + 1L
            require(capacity > 0L && (capacity and (capacity - 1L)) == 0L)
            return mask.toInt()
        }
    }
}


/** Copy-isolated interpolation output from one native per-state phase transform. */
class S5MegpoidNativePhaseTransformInterpolatedFrame(
    val recursive: Boolean,
    rawKernelWeights: FloatArray,
    weightedOutput: FloatArray,
    recursiveAccumulatorTrace: DoubleArray?
) {
    private val rawKernel = rawKernelWeights.copyOf()
    private val output = weightedOutput.copyOf()
    private val accumulator = recursiveAccumulatorTrace?.copyOf()

    init {
        require(rawKernel.isNotEmpty() && rawKernel.size == output.size)
        require(rawKernel.all { it.isFinite() } && output.all { it.isFinite() })
        require(accumulator == null || accumulator.size == output.size)
        require(accumulator == null || accumulator.all { it.isFinite() })
        require(recursive == (accumulator != null)) {
            "Recursive phase output must preserve its Double accumulator trace."
        }
    }

    val sampleCount: Int
        get() = output.size

    fun copyRawKernelWeights(): FloatArray = rawKernel.copyOf()
    fun copyWeightedOutput(): FloatArray = output.copyOf()
    fun copyRecursiveAccumulatorTrace(): DoubleArray? = accumulator?.copyOf()
}
