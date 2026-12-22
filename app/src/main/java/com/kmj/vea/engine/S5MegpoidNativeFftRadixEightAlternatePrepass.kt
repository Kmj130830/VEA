package com.kmj.vea.engine

/**
 * Exact Float32 port of the alternate radix-eight prepass FUN_180080940.
 *
 * This is not a sign-flipped variant of FUN_1800803F0: it consumes a
 * different coefficient layout and performs a distinct set of butterflies.
 * The parent 512-point stage call plan selects it for the alternate branch.
 */
object S5MegpoidNativeFftRadixEightAlternatePrepass {
    fun transformInPlace(
        stageSize: Int,
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(stageSize >= 16 && stageSize % 8 == 0) {
            "FUN_180080940 requires a positive multiple-of-eight stage size of at least 16."
        }
        require(work.size >= stageSize) {
            "The alternate radix-eight prepass workspace is shorter than stageSize."
        }
        require(coefficientOffset >= 0) {
            "The alternate radix-eight prepass coefficient offset must be non-negative."
        }

        val eighth = stageSize ushr 3
        val quarter = eighth * 2
        val half = eighth * 4
        val threeQuarters = eighth * 6
        val loopCount = if (eighth > 2) ((eighth - 3) ushr 1) + 1 else 0
        val finalCoefficientIndex = quarter + 1
        val interiorCoefficientIndex = if (loopCount == 0) {
            -1
        } else {
            maxOf(half - 1, 7 + (loopCount - 1) * 4)
        }
        val maxCoefficientIndex = maxOf(1, finalCoefficientIndex, interiorCoefficientIndex)
        require(coefficientOffset <= coefficientTable.size - maxCoefficientIndex - 1) {
            "Coefficient table is too short for the alternate radix-eight prepass."
        }

        var coefficientOne = coefficientTable[coefficientOffset + 1]

        var fVar19 = work[0] - work[half + 1]
        val fVar24Initial = work[half + 1] + work[0]
        var fVar17 = work[half] + work[1]
        var fVar21 = work[1] - work[half]
        var fVar10 = work[threeQuarters] + work[quarter + 1]
        var fVar14 = work[quarter + 1] - work[threeQuarters]
        var fVar9 = work[quarter] - work[threeQuarters + 1]
        var fVar12 = work[threeQuarters + 1] + work[quarter]

        var fVar8 = (fVar9 - fVar10) * coefficientOne
        fVar10 = (fVar10 + fVar9) * coefficientOne
        work[0] = fVar8 + fVar19
        fVar9 = (fVar12 - fVar14) * coefficientOne
        work[1] = fVar10 + fVar17
        work[quarter] = fVar19 - fVar8
        work[quarter + 1] = fVar17 - fVar10
        coefficientOne = (fVar14 + fVar12) * coefficientOne
        work[half + 1] = fVar9 + fVar21
        work[half] = fVar24Initial - coefficientOne
        work[threeQuarters] = coefficientOne + fVar24Initial
        work[threeQuarters + 1] = fVar21 - fVar9

        if (loopCount > 0) {
            var pfVar6 = quarter * 2 + 3
            var pfVar7 = quarter * 2 - 1
            var leftCoefficientCursor = coefficientOffset + 2
            var rightCoefficientCursor = coefficientOffset + half + 2

            repeat(loopCount) {
                var fVar24 = work[pfVar6 - quarter * 2 - 1] - work[pfVar6]
                var fVar15 = coefficientTable[leftCoefficientCursor + 4]
                val fVar25 = work[pfVar6] + work[pfVar6 - quarter * 2 - 1]
                var fVar8Loop = coefficientTable[leftCoefficientCursor + 2]
                var fVar9Loop = coefficientTable[leftCoefficientCursor + 3]
                var fVar10Loop = coefficientTable[rightCoefficientCursor - 6]
                var fVar12Loop = coefficientTable[rightCoefficientCursor - 5]
                var fVar14Loop = coefficientTable[leftCoefficientCursor + 5]
                var fVar18 = work[pfVar6 - 1 - quarter] - work[pfVar6 + quarter]
                val fVar23 = work[pfVar6 - 1 - quarter] + work[pfVar6 + quarter]
                var fVar17Loop = coefficientTable[rightCoefficientCursor - 4]
                var fVar19Loop = coefficientTable[rightCoefficientCursor - 3]
                var fVar21 = work[pfVar6 - 1] + work[pfVar6 - quarter * 2]
                var fVar22 = work[pfVar6 - quarter * 2] - work[pfVar6 - 1]
                var fVar11 = work[pfVar6 + quarter - 1] + work[pfVar6 - quarter]
                var fVar20 = work[pfVar6 - quarter] - work[pfVar6 + quarter - 1]

                var fVar16 = fVar8Loop * fVar24 - fVar9Loop * fVar21
                var fVar13 = fVar8Loop * fVar21 + fVar9Loop * fVar24
                fVar24 = fVar12Loop * fVar18 - fVar10Loop * fVar11
                fVar21 = fVar12Loop * fVar11 + fVar10Loop * fVar18

                work[pfVar6 - quarter * 2 - 1] = fVar24 + fVar16
                work[pfVar6 - quarter * 2] = fVar21 + fVar13
                work[pfVar6 - quarter] = fVar13 - fVar21
                work[pfVar6 - 1 - quarter] = fVar16 - fVar24

                fVar13 = fVar14Loop * fVar22 + fVar15 * fVar25
                fVar11 = fVar15 * fVar22 - fVar14Loop * fVar25
                fVar24 = fVar17Loop * fVar20 + fVar19Loop * fVar23
                fVar21 = fVar19Loop * fVar20 - fVar17Loop * fVar23

                work[pfVar6 - 1] = fVar24 + fVar13
                work[pfVar6] = fVar21 + fVar11
                work[pfVar6 + quarter] = fVar11 - fVar21
                work[pfVar6 + quarter - 1] = fVar13 - fVar24

                fVar21 = work[pfVar7 + quarter - 1] + work[pfVar7 - quarter]
                fVar20 = work[pfVar7 - quarter] - work[pfVar7 + quarter - 1]
                fVar16 = work[pfVar7 - 1 - quarter] - work[pfVar7 + quarter]
                val fVar23Right = work[pfVar7 - 1 - quarter] + work[pfVar7 + quarter]
                fVar24 = work[pfVar7 + quarter * 2 - 1] + work[pfVar7]
                fVar18 = work[pfVar7] - work[pfVar7 + quarter * 2 - 1]
                var fVar13Right = work[pfVar7 - 1] - work[pfVar7 + quarter * 2]
                fVar22 = work[pfVar7 - 1] + work[pfVar7 + quarter * 2]

                fVar11 = fVar10Loop * fVar16 - fVar12Loop * fVar21
                fVar12Loop = fVar10Loop * fVar21 + fVar12Loop * fVar16
                fVar10Loop = fVar9Loop * fVar13Right - fVar8Loop * fVar24
                fVar8Loop = fVar9Loop * fVar24 + fVar8Loop * fVar13Right

                work[pfVar7 - 1 - quarter] = fVar10Loop + fVar11
                work[pfVar7 - quarter] = fVar8Loop + fVar12Loop
                work[pfVar7 - 1] = fVar11 - fVar10Loop
                fVar9Loop = fVar19Loop * fVar20 + fVar17Loop * fVar23Right
                work[pfVar7] = fVar12Loop - fVar8Loop
                fVar10Loop = fVar17Loop * fVar20 - fVar19Loop * fVar23Right
                fVar8Loop = fVar15 * fVar18 + fVar14Loop * fVar22
                fVar15 = fVar14Loop * fVar18 - fVar15 * fVar22

                work[pfVar7 + quarter - 1] = fVar8Loop + fVar9Loop
                pfVar6 += 2
                work[pfVar7 + quarter] = fVar15 + fVar10Loop
                work[pfVar7 + quarter * 2 - 1] = fVar9Loop - fVar8Loop
                work[pfVar7 + quarter * 2] = fVar10Loop - fVar15
                pfVar7 -= 2
                leftCoefficientCursor += 4
                rightCoefficientCursor -= 4
            }
        }

        var finalCoefficientA = coefficientTable[coefficientOffset + quarter]
        var finalCoefficientB = coefficientTable[coefficientOffset + quarter + 1]

        val finalFiveEighths = eighth * 5
        val finalThreeEighths = eighth * 3
        val finalSevenEighths = eighth * 7

        var finalF10 = work[eighth] - work[finalFiveEighths + 1]
        val finalF9Input = work[finalFiveEighths] + work[eighth + 1]
        val finalF11 = work[eighth + 1] - work[finalFiveEighths]
        val finalF13 = work[eighth] + work[finalFiveEighths + 1]
        var finalF12 = work[finalSevenEighths] + work[finalThreeEighths + 1]
        val finalF21 = work[finalThreeEighths + 1] - work[finalSevenEighths]
        val finalF19 = work[finalThreeEighths] - work[finalSevenEighths + 1]
        val finalF24 = work[finalSevenEighths + 1] + work[finalThreeEighths]

        val finalF17 = finalCoefficientA * finalF10 - finalCoefficientB * finalF9Input
        val finalF14 = finalCoefficientA * finalF9Input + finalCoefficientB * finalF10
        finalF10 = finalCoefficientB * finalF19 - finalCoefficientA * finalF12
        val finalF9 = finalCoefficientB * finalF12 + finalCoefficientA * finalF19
        work[eighth] = finalF10 + finalF17
        finalF12 = finalCoefficientB * finalF13 - finalCoefficientA * finalF11
        work[eighth + 1] = finalF9 + finalF14
        work[finalThreeEighths] = finalF17 - finalF10
        work[finalThreeEighths + 1] = finalF14 - finalF9
        finalF10 = finalCoefficientB * finalF11 + finalCoefficientA * finalF13
        val finalF9Updated = finalCoefficientA * finalF24 - finalCoefficientB * finalF21
        finalCoefficientA = finalCoefficientA * finalF21 + finalCoefficientB * finalF24
        work[finalFiveEighths] = finalF12 - finalF9Updated
        work[finalFiveEighths + 1] = finalF10 - finalCoefficientA
        work[finalSevenEighths + 1] = finalCoefficientA + finalF10
        work[finalSevenEighths] = finalF9Updated + finalF12
    }
}
