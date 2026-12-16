package com.kmj.vea.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Frame-continuous periodic + Gaussian excitation generator recovered from
 * S5API.dll FUN_18012ad70.
 *
 * The transform-state constructor still supplies the exact native scales and
 * threshold. Their physical units are not yet confirmed; do not infer Hz from
 * the field names or model tensor dimensions.
 */
internal data class S5MegpoidExcitationFrameSamples(
    /** Per-sample cumulative phase copied by the native render root +0xA0 path. */
    val phaseTrajectorySamples: FloatArray,
    /** Generated periodic/noise excitation hop copied by the native +0xB8 path. */
    val excitationSamples: FloatArray
)

internal class S5MegpoidExcitationGenerator(
    private val phaseScale: Float,
    private val periodScale: Float,
    private val sineDenominatorThreshold: Float,
    private val wrapPhase: Boolean,
    private val gaussianNoise: () -> Float
) {
    private var previousF0 = 0f
    private var previousNoiseGain = 0f
    private var previousHarmonicGain = 0f
    private var phase = 0f

    init {
        require(phaseScale.isFinite() && phaseScale > 0f) {
            "Phase scale must be finite and positive."
        }
        require(periodScale.isFinite() && periodScale > 0f) {
            "Period scale must be finite and positive."
        }
        require(sineDenominatorThreshold.isFinite() && sineDenominatorThreshold >= 0f) {
            "Sine denominator threshold must be finite and non-negative."
        }
    }

    fun reset(initialPhase: Float = 0f) {
        require(initialPhase.isFinite()) {
            "Initial excitation phase must be finite."
        }
        previousF0 = 0f
        previousNoiseGain = 0f
        previousHarmonicGain = 0f
        phase = initialPhase
    }

    fun generate(
        sampleCount: Int,
        targetF0: Float,
        targetNoiseGain: Float,
        targetHarmonicGain: Float
    ): FloatArray = generateFrame(
        sampleCount = sampleCount,
        targetF0 = targetF0,
        targetNoiseGain = targetNoiseGain,
        targetHarmonicGain = targetHarmonicGain
    ).excitationSamples

    /**
     * Returns both native per-hop payloads from FUN_18012AD70:
     * the cumulative phase trajectory and the generated excitation samples.
     */
    fun generateFrame(
        sampleCount: Int,
        targetF0: Float,
        targetNoiseGain: Float,
        targetHarmonicGain: Float
    ): S5MegpoidExcitationFrameSamples {
        require(sampleCount > 0)
        require(targetF0.isFinite() && targetF0 >= 0f) {
            "Target F0 must be finite and non-negative."
        }
        require(targetNoiseGain.isFinite() && targetHarmonicGain.isFinite()) {
            "Excitation gains must be finite."
        }
        val inverseCount = if (sampleCount < 2) 0f else 1f / sampleCount
        val f0Step = (targetF0 - previousF0) * inverseCount
        val oldF0 = previousF0
        val oldNoiseGain = previousNoiseGain
        val oldHarmonicGain = previousHarmonicGain
        val phaseStepScale = TWO_PI / phaseScale
        require(phaseStepScale.isFinite()) {
            "Excitation phase increment scale overflowed float32."
        }
        val phases = FloatArray(sampleCount)

        var nextPhase = phase
        for (i in 0 until sampleCount) {
            nextPhase += (i * f0Step + oldF0) * phaseStepScale
            if (wrapPhase) {
                nextPhase %= TWO_PI
                if (nextPhase < 0f) nextPhase += TWO_PI
            }
            require(nextPhase.isFinite()) {
                "Excitation phase trajectory contains a non-finite sample."
            }
            phases[i] = nextPhase
        }

        val output = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val alpha = i * inverseCount
            val f0 = i * f0Step + oldF0
            val safeF0 = max(f0, MIN_F0)
            var period = floor(periodScale / safeF0)
            if (period <= 1f) period = 1f
            require(period.isFinite()) {
                "Excitation period overflowed float32."
            }

            val currentPhase = phases[i]
            val halfPhase = currentPhase * 0.5f
            val sinHalf = sin(halfPhase)
            val twiceSinHalf = sinHalf + sinHalf
            val periodicShape = if (abs(twiceSinHalf) <= sineDenominatorThreshold) {
                0f
            } else {
                (cos(halfPhase) - cos((period + 0.5f) * currentPhase)) / twiceSinHalf
            }

            val periodicScale = sqrt(2f / period)
            val noiseGain = alpha * (targetNoiseGain - oldNoiseGain) + oldNoiseGain
            val harmonicGain = alpha * (targetHarmonicGain - oldHarmonicGain) + oldHarmonicGain
            val voicedGate = if (f0 > 0f) 1f else 0f

            val periodic = periodicScale * harmonicGain * periodicShape * voicedGate
            val noiseSample = gaussianNoise()
            require(noiseSample.isFinite()) {
                "Gaussian excitation source returned a non-finite sample."
            }
            val noise = noiseSample * noiseGain
            val sample = periodic + noise
            require(sample.isFinite()) {
                "Generated excitation contains a non-finite sample."
            }
            output[i] = sample
        }

        // Commit frame state only after both native output payloads pass
        // validation. Invalid inputs/float overflow must not poison the next hop.
        phase = nextPhase
        previousF0 = targetF0
        previousNoiseGain = targetNoiseGain
        previousHarmonicGain = targetHarmonicGain

        return S5MegpoidExcitationFrameSamples(
            phaseTrajectorySamples = phases,
            excitationSamples = output
        )
    }

    internal val phaseForTesting: Float
        get() = phase

    internal companion object {
        /**
         * Creates an excitation source using the recovered S5API MT19937 /
         * cached-pair Gaussian path. Phase and period scales remain explicit
         * because their values belong to the transform-state constructor.
         */
        fun withRecoveredRandomSource(
            phaseScale: Float,
            periodScale: Float,
            sineDenominatorThreshold: Float,
            wrapPhase: Boolean,
            randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED,
            randomizeInitialPhase: Boolean = false
        ): S5MegpoidExcitationGenerator {
            // FUN_180128c40 forwards owner+0x618 as FUN_180127a40's
            // initial-phase flag. The normal setup path sets it false through
            // FUN_180127630(handle, 0); callers may enable the alternate path.
            val random = S5MegpoidNativeMersenneTwister(randomSeed)
            val initialPhase = if (randomizeInitialPhase) {
                random.nextUniformUnitInterval() * TWO_PI
            } else {
                0f
            }
            val noise = S5MegpoidGaussianNoise(random::nextUniformMinusOneToOne)
            return S5MegpoidExcitationGenerator(
                phaseScale = phaseScale,
                periodScale = periodScale,
                sineDenominatorThreshold = sineDenominatorThreshold,
                wrapPhase = wrapPhase,
                gaussianNoise = noise::nextSample
            ).apply {
                reset(initialPhase)
            }
        }

        const val TWO_PI = 6.2831855f
        const val MIN_F0 = 1e-5f
    }
}

/**
 * Marsaglia polar normal sampler matching the native cached-pair strategy.
 * The injectable constructor keeps deterministic test inputs possible;
 * fromNativeSeed() supplies the recovered MT19937 stream for synthesis.
 */
internal class S5MegpoidGaussianNoise(
    private val nextUniformMinusOneToOne: () -> Float
) {
    private var hasCachedSample = false
    private var cachedSample = 0f

    fun nextSample(): Float {
        if (hasCachedSample) {
            hasCachedSample = false
            return cachedSample
        }

        var x: Float
        var y: Float
        var radiusSquared: Float
        do {
            x = nextUniformMinusOneToOne()
            y = nextUniformMinusOneToOne()
            radiusSquared = x * x + y * y
        } while (radiusSquared >= 1f || radiusSquared == 0f || x == 0f || y == 0f)

        // The native routine rescales exceptionally small radii before logf
        // to avoid precision loss, then compensates the logarithm by ln(4)*e.
        var sampleX = x
        var sampleY = y
        var normalizationRadiusSquared = radiusSquared
        var logRadiusSquared = kotlin.math.ln(radiusSquared)
        if (radiusSquared <= 0.0001f) {
            val exponent = Math.getExponent(radiusSquared)
            sampleX = Math.scalb(x, -exponent)
            sampleY = Math.scalb(y, -exponent)
            normalizationRadiusSquared = sampleX * sampleX + sampleY * sampleY
            logRadiusSquared = kotlin.math.ln(normalizationRadiusSquared) +
                exponent.toFloat() * 1.3862944f
        }

        val scale = sqrt((-2f * logRadiusSquared) / normalizationRadiusSquared)
        cachedSample = sampleY * scale
        hasCachedSample = true
        return sampleX * scale
    }

    companion object {
        /**
         * S5API constructs this stream with seed 0x2a (42). A zero seed is
         * replaced by the native default in FUN_180127a40.
         */
        fun fromNativeSeed(seed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED): S5MegpoidGaussianNoise {
            val random = S5MegpoidNativeMersenneTwister(seed)
            return S5MegpoidGaussianNoise(random::nextUniformMinusOneToOne)
        }
    }
}
