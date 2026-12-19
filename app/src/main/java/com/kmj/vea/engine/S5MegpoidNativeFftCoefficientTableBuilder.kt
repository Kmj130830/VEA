package com.kmj.vea.engine

import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds the structured Float coefficient table produced by FUN_180082220
 * and the suffix extension in FUN_18004EC80.
 *
 * The integer stage schedule is built separately by
 * S5MegpoidNativeFftStageScheduleBuilder.
 */
object S5MegpoidNativeFftCoefficientTableBuilder {
    fun build(fftSize: Int): FloatArray {
        require(fftSize >= 2 && (fftSize and (fftSize - 1)) == 0) {
            "Native FFT coefficient table requires a power-of-two FFT size of at least two."
        }

        val quarterSize = fftSize ushr 2
        val coefficients = FloatArray(fftSize ushr 1)

        buildNativePrefix(quarterSize, coefficients)
        appendNativeSuffix(fftSize, quarterSize, coefficients)
        return coefficients
    }

    private fun buildNativePrefix(quarterSize: Int, table: FloatArray) {
        if (quarterSize < 3) return

        var stageSize = quarterSize ushr 1
        val step = atan(1.0f) / stageSize.toFloat()
        val cosinePiOverFour = cos(stageSize.toFloat() * step)

        table[0] = 1.0f
        table[1] = cosinePiOverFour

        var stageOffset = 0
        if (stageSize == 4) {
            table[2] = cos(step + step)
            table[3] = sin(step + step)
        } else {
            if (stageSize > 4) {
                table[2] = 0.5f / cos(step + step)
                table[3] = 0.5f / cos(step * 6.0f)

                var coefficientIndex = 4
                while (coefficientIndex < stageSize) {
                    val angle = coefficientIndex.toFloat() * step
                    table[coefficientIndex] = cos(angle)
                    table[coefficientIndex + 1] = sin(angle)

                    val tripleAngle = angle * 3.0f
                    table[coefficientIndex + 2] = cos(tripleAngle)
                    table[coefficientIndex + 3] = -sin(tripleAngle)
                    coefficientIndex += 4
                }
            }

            if (stageSize < 3) return
        }

        while (true) {
            val nextStageOffset = stageOffset + stageSize
            stageSize = stageSize ushr 1

            table[nextStageOffset] = 1.0f
            table[nextStageOffset + 1] = cosinePiOverFour

            when {
                stageSize == 4 -> {
                    table[nextStageOffset + 2] = table[stageOffset + 4]
                    table[nextStageOffset + 3] = table[stageOffset + 5]
                    stageOffset = nextStageOffset
                }

                stageSize > 4 -> {
                    table[nextStageOffset + 2] = 0.5f / table[stageOffset + 4]
                    table[nextStageOffset + 3] = 0.5f / table[stageOffset + 6]

                    val copyGroupCount = ((stageSize - 5) ushr 2) + 1
                    var sourceIndex = stageOffset + 8
                    var targetIndex = nextStageOffset + 4
                    repeat(copyGroupCount) {
                        table[targetIndex] = table[sourceIndex]
                        table[targetIndex + 1] = table[sourceIndex + 1]
                        table[targetIndex + 2] = table[sourceIndex + 2]
                        table[targetIndex + 3] = table[sourceIndex + 3]
                        sourceIndex += 8
                        targetIndex += 4
                    }
                    stageOffset = nextStageOffset
                }

                else -> {
                    stageOffset = nextStageOffset
                }
            }

            if (stageSize < 3) return
        }
    }

    private fun appendNativeSuffix(
        fftSize: Int,
        quarterSize: Int,
        table: FloatArray
    ) {
        if (quarterSize <= 1) return

        val segmentCount = fftSize ushr 3
        if (segmentCount <= 0) return

        val step = atan(1.0f) / segmentCount.toFloat()
        val cosinePiOverFour = cos(segmentCount.toFloat() * step)
        table[quarterSize] = cosinePiOverFour
        table[quarterSize + segmentCount] = cosinePiOverFour * 0.5f

        var index = 1
        while (index < segmentCount) {
            val angle = index.toFloat() * step
            table[quarterSize + index] = cos(angle) * 0.5f
            table[(fftSize ushr 1) - index] = sin(angle) * 0.5f
            index += 1
        }
    }
}
