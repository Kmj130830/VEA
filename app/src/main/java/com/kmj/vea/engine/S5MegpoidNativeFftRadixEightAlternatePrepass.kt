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
            maxOf(
                half - 1,
                7 + (loopCount - 1) * 4
            )
        }
        val maxCoefficientIndex = maxOf(
            1,
            finalCoefficientIndex,
            interiorCoefficientIndex
        )
        require(coefficientOffset <= coefficientTable.size - maxCoefficientIndex - 1) {
            "Coefficient table is too short for the alternate radix-eight prepass."
        }

        var fVar15 = coefficientTable[coefficientOffset + 1]

        var fVar19 = work[0] - work[half + 1]
        val fVar24 = work[half + 1] + work[0]
        var fVar17 = work[half] + work[1]
        var fVar21 = work[1] - work[half]
        var fVar10 = work[threeQuarters] + work[quarter + 1]
        var fVar14 = work[quarter + 1] - work[threeQuarters]
        var fVar9 = work[quarter] - work[threeQuarters + 1]
        var fVar12 = work[threeQuarters + 1] + work[quarter]

        var fVar8 = (fVar9 - fVar10) * fVar15
        fVar10 = (fVar10 + fVar9) * fVar15
        work[0] = fVar8 + fVar19
        fVar9 = (fVar12 - fVar14) * fVar15
        work[1] = fVar10 + fVar17
        work[quarter] = fVar19 - fVar8
        work[quarter + 1] = fVar17 - fVar10
        fVar15 = (fVar14 + fVar12) * fVar15
        work[half + 1] = fVar9 + fVar21
        work[half] = fVar24 - fVar15
        work[threeQuarters] = fVar15 + fVar24
        work[threeQuarters + 1] = fVar21 - fVar9

        if (loopCount > 0) {
            var pfVar6 = quarter * 2 + 3
            var pfVar7 = quarter * 2 - 1
            var leftCoefficientCursor = coefficientOffset + 2
            var rightCoefficientCursor = coefficientOffset + half + 2

            repeat(loopCount) {
                fVar24 = work[pfVar6 - quarter * 2 - 1] - work[pfVar6]
                fVar15 = coefficientTable[leftCoefficientCursor + 4]
                val fVar25 = work[pfVar6] + work[pfVar6 - quarter * 2 - 1]
                fVar8 = coefficientTable[leftCoefficientCursor + 2]
                fVar9 = coefficientTable[leftCoefficientCursor + 3]
                fVar10 = coefficientTable[rightCoefficientCursor - 6]
                fVar12 = coefficientTable[rightCoefficientCursor - 5]
                fVar14 = coefficientTable[leftCoefficientCursor + 5]
                fVar18 = work[pfVar6 - 1 - quarter] - work[pfVar6 + quarter]
                fVar23 = work[pfVar6 - 1 - quarter] + work[pfVar6 + quarter]
                fVar17 = coefficientTable[rightCoefficientCursor - 4]
                fVar19 = coefficientTable[rightCoefficientCursor - 3]
                fVar21 = work[pfVar6 - 1] + work[pfVar6 - quarter * 2]
                fVar22 = work[pfVar6 - quarter * 2] - work[pfVar6 - 1]
                fVar11 = work[pfVar6 + quarter - 1] + work[pfVar6 - quarter]
                fVar20 = work[pfVar6 - quarter] - work[pfVar6 + quarter - 1]

                var fVar16 = fVar8 * fVar24 - fVar9 * fVar21
                var fVar13 = fVar8 * fVar21 + fVar9 * fVar24
                fVar24 = fVar12 * fVar18 - fVar10 * fVar11
                fVar21 = fVar12 * fVar11 + fVar10 * fVar18

                work[pfVar6 - quarter * 2 - 1] = fVar24 + fVar16
                work[pfVar6 - quarter * 2] = fVar21 + fVar13
                work[pfVar6 - quarter] = fVar13 - fVar21
                work[pfVar6 - 1 - quarter] = fVar16 - fVar24

                fVar13 = fVar14 * fVar22 + fVar15 * fVar25
                fVar11 = fVar15 * fVar22 - fVar14 * fVar25
                fVar24 = fVar17 * fVar20 + fVar19 * fVar23
                fVar21 = fVar19 * fVar20 - fVar17 * fVar23

                work[pfVar6 - 1] = fVar24 + fVar13
                work[pfVar6] = fVar21 + fVar11
                work[pfVar6 + quarter] = fVar11 - fVar21
                work[pfVar6 + quarter - 1] = fVar13 - fVar24

                fVar21 = work[pfVar7 + quarter - 1] + work[pfVar7 - quarter]
                fVar20 = work[pfVar7 - quarter] - work[pfVar7 + quarter - 1]
                fVar16 = work[pfVar7 - 1 - quarter] - work[pfVar7 + quarter]
                fVar23 = work[pfVar7 - 1 - quarter] + work[pfVar7 + quarter]
                fVar24 = work[pfVar7 + quarter * 2 - 1] + work[pfVar7]
                fVar18 = work[pfVar7] - work[pfVar7 + quarter * 2 - 1]
                fVar13 = work[pfVar7 - 1] - work[pfVar7 + quarter * 2]
                fVar22 = work[pfVar7 - 1] + work[pfVar7 + quarter * 2]

                fVar11 = fVar10 * fVar16 - fVar12 * fVar21
                fVar12 = fVar10 * fVar21 + fVar12 * fVar16
                fVar10 = fVar9 * fVar13 - fVar8 * fVar24
                fVar8 = fVar9 * fVar24 + fVar8 * fVar13

                work[pfVar7 - 1 - quarter] = fVar10 + fVar11
                work[pfVar7 - quarter] = fVar8 + fVar12
                work[pfVar7 - 1] = fVar11 - fVar10
                fVar9 = fVar19 * fVar20 + fVar17 * fVar23
                work[pfVar7] = fVar12 - fVar8
                fVar10 = fVar17 * fVar20 - fVar19 * fVar23
                fVar8 = fVar15 * fVar18 + fVar14 * fVar22
                fVar15 = fVar14 * fVar18 - fVar15 * fVar22

                work[pfVar7 + quarter - 1] = fVar8 + fVar9
                pfVar6 += 2
                work[pfVar7 + quarter] = fVar15 + fVar10
                work[pfVar7 + quarter * 2 - 1] = fVar9 - fVar8
                work[pfVar7 + quarter * 2] = fVar10 - fVar15
                pfVar7 -= 2
                leftCoefficientCursor += 4
                rightCoefficientCursor -= 4
            }
        }

        fVar15 = coefficientTable[coefficientOffset + quarter]
        fVar8 = coefficientTable[coefficientOffset + quarter + 1]

        val finalFiveEighths = eighth * 5
        val finalThreeEighths = eighth * 3
        val finalSevenEighths = eighth * 7

        fVar10 = work[eighth] - work[finalFiveEighths + 1]
        fVar9 = work[finalFiveEighths] + work[eighth + 1]
        fVar11 = work[eighth + 1] - work[finalFiveEighths]
        fVar13 = work[eighth] + work[finalFiveEighths + 1]
        fVar12 = work[finalSevenEighths] + work[finalThreeEighths + 1]
        fVar21 = work[finalThreeEighths + 1] - work[finalSevenEighths]
        fVar19 = work[finalThreeEighths] - work[finalSevenEighths + 1]
        fVar24 = work[finalSevenEighths + 1] + work[finalThreeEighths]

        var fVar17Final = fVar15 * fVar10 - fVar8 * fVar9
        var fVar14 = fVar15 * fVar9 + fVar8 * fVar10
        fVar10 = fVar8 * fVar19 - fVar15 * fVar12
        fVar9 = fVar8 * fVar12 + fVar15 * fVar19
        work[eighth] = fVar10 + fVar17Final
        fVar12 = fVar8 * fVar13 - fVar15 * fVar11
        work[eighth + 1] = fVar9 + fVar14
        work[finalThreeEighths] = fVar17Final - fVar10
        work[finalThreeEighths + 1] = fVar14 - fVar9
        fVar10 = fVar8 * fVar11 + fVar15 * fVar13
        fVar9 = fVar15 * fVar24 - fVar8 * fVar21
        fVar15 = fVar15 * fVar21 + fVar8 * fVar24
        work[finalFiveEighths] = fVar12 - fVar9
        work[finalFiveEighths + 1] = fVar10 - fVar15
        work[finalSevenEighths + 1] = fVar15 + fVar10
        work[finalSevenEighths] = fVar9 + fVar12
    }
}
