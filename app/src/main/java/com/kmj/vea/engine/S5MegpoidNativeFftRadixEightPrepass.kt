package com.kmj.vea.engine

/**
 * Exact Float32 port of FUN_1800803F0.
 *
 * The native routine transforms an in-place Float workspace whose length is
 * [stageSize]. Its coefficient pointer addresses a Float table and the
 * routine reads coefficient entries [1] and, for the interior loop,
 * [4], [5], [6], [7] in groups of four.
 *
 * This kernel is intentionally independent from E140/E820. It models only
 * FUN_1800803F0; parent-stage scheduling and workspace offsets are handled
 * by S5MegpoidNativeFft512StageCallPlan.
 */
object S5MegpoidNativeFftRadixEightPrepass {
    fun transformInPlace(
        stageSize: Int,
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(stageSize >= 16 && stageSize % 8 == 0) {
            "FUN_1800803F0 requires a positive multiple-of-eight stage size of at least 16."
        }
        require(work.size >= stageSize) {
            "The radix-eight prepass workspace is shorter than stageSize."
        }
        require(coefficientOffset >= 0) {
            "The radix-eight prepass coefficient offset must be non-negative."
        }

        val quarter = stageSize ushr 3
        val loopCount = if (quarter > 2) ((quarter - 3) ushr 1) + 1 else 0
        val maxCoefficientIndex = if (loopCount == 0) {
            1
        } else {
            4 + (loopCount - 1) * 4 + 3
        }
        require(coefficientOffset <= coefficientTable.size - maxCoefficientIndex - 1) {
            "Coefficient table is too short for the native radix-eight prepass."
        }

        val lVar6 = quarter * 4
        val lVar2 = quarter * 6
        val lVar1 = quarter * 2

        var fVar16 = work[lVar6] + work[0]
        var fVar20 = work[0] - work[lVar6]
        var fVar14 = work[lVar6 + 1] + work[1]
        var fVar8 = work[lVar1 + 1] + work[lVar2 + 1]
        var fVar10 = work[lVar1 + 1] - work[lVar2 + 1]
        var fVar18 = work[1] - work[lVar6 + 1]
        var fVar9 = work[lVar1] + work[lVar2]
        var fVar12 = work[lVar1] - work[lVar2]

        work[1] = fVar8 + fVar14
        work[0] = fVar9 + fVar16
        work[lVar1] = fVar16 - fVar9
        work[lVar1 + 1] = fVar14 - fVar8
        work[lVar6 + 1] = fVar12 + fVar18
        work[lVar6] = fVar20 - fVar10
        work[lVar2] = fVar10 + fVar20
        work[lVar2 + 1] = fVar18 - fVar12

        fVar8 = coefficientTable[coefficientOffset + 1]
        var fVar11 = 0f
        var fVar13 = 0f
        var fVar17 = 0f
        var fVar19 = 0f

        var pfVar3 = lVar1 * 2 + 3
        var pfVar4 = lVar1 * 2 - 1
        var coefficientCursor = coefficientOffset + 2

        repeat(loopCount) {
            fVar18 = work[pfVar3 - 1 - lVar1] + work[pfVar3 + lVar1 - 1]
            var fVar15 = work[pfVar3 - 1 - lVar1] - work[pfVar3 + lVar1 - 1]
            fVar13 = work[pfVar3 - lVar1 * 2 - 1] + work[pfVar3 - 1]
            fVar19 = work[pfVar3 - lVar1 * 2 - 1] - work[pfVar3 - 1]
            fVar11 = work[pfVar3] + work[pfVar3 - lVar1 * 2]
            fVar9 = coefficientTable[coefficientCursor + 2]
            var fVar21 = work[pfVar3 - lVar1 * 2] - work[pfVar3]
            fVar10 = coefficientTable[coefficientCursor + 3]
            fVar12 = coefficientTable[coefficientCursor + 4]
            fVar16 = work[pfVar3 + lVar1] + work[pfVar3 - lVar1]
            fVar14 = coefficientTable[coefficientCursor + 5]
            fVar17 = work[pfVar3 - lVar1] - work[pfVar3 + lVar1]
            var fVar20 = fVar15 + fVar21

            work[pfVar3 - lVar1 * 2 - 1] = fVar18 + fVar13
            fVar21 = fVar21 - fVar15
            work[pfVar3 - lVar1 * 2] = fVar16 + fVar11
            work[pfVar3 - lVar1] = fVar11 - fVar16
            work[pfVar3 - 1 - lVar1] = fVar13 - fVar18

            fVar16 = fVar19 - fVar17
            fVar17 = fVar17 + fVar19
            work[pfVar3 - 1] = fVar9 * fVar16 - fVar10 * fVar20
            work[pfVar3] = fVar9 * fVar20 + fVar10 * fVar16
            work[pfVar3 + lVar1 - 1] = fVar14 * fVar21 + fVar12 * fVar17
            work[pfVar3 + lVar1] = fVar12 * fVar21 - fVar14 * fVar17

            fVar13 = work[pfVar4 + lVar1] + work[pfVar4 - lVar1]
            var fVar22 = work[pfVar4 - lVar1] - work[pfVar4 + lVar1]
            fVar15 = work[pfVar4 - 1 - lVar1] + work[pfVar4 + lVar1 - 1]
            fVar21 = work[pfVar4 - 1 - lVar1] - work[pfVar4 + lVar1 - 1]
            fVar20 = work[pfVar4 - 1] + work[pfVar4 + lVar1 * 2 - 1]
            fVar17 = work[pfVar4 - 1] - work[pfVar4 + lVar1 * 2 - 1]
            fVar16 = work[pfVar4 + lVar1 * 2] + work[pfVar4]
            fVar19 = work[pfVar4] - work[pfVar4 + lVar1 * 2]

            pfVar3 += 2
            var fVar11Second = fVar21 - fVar19
            work[pfVar4 - lVar1] = fVar16 + fVar13
            fVar18 = fVar17 + fVar22
            work[pfVar4 - 1 - lVar1] = fVar20 + fVar15
            fVar19 = fVar19 + fVar21
            work[pfVar4 - 1] = fVar15 - fVar20
            fVar22 = fVar22 - fVar17
            work[pfVar4] = fVar13 - fVar16
            work[pfVar4 + lVar1 - 1] = fVar10 * fVar11Second - fVar9 * fVar18
            work[pfVar4 + lVar1] = fVar10 * fVar18 + fVar9 * fVar11Second
            work[pfVar4 + lVar1 * 2 - 1] = fVar12 * fVar22 + fVar14 * fVar19
            work[pfVar4 + lVar1 * 2] = fVar14 * fVar22 - fVar12 * fVar19

            pfVar4 -= 2
            coefficientCursor += 4
        }

        val lVar5 = quarter * 5
        val finalLVar2 = quarter * 7
        val finalLVar1 = quarter * 3

        // Ghidra resets lVar6 from 4 * quarter to quarter after the
        // interior loop. The final butterfly uses this smaller index.
        val finalLVar6 = quarter
        fVar16 = work[lVar5 + 1] + work[finalLVar6 + 1]
        fVar13 = work[finalLVar6 + 1] - work[lVar5 + 1]
        fVar10 = work[finalLVar1 + 1] + work[finalLVar2 + 1]
        fVar20 = work[finalLVar1 + 1] - work[finalLVar2 + 1]
        fVar18 = work[lVar5] + work[finalLVar6]
        fVar9 = work[finalLVar1] - work[finalLVar2]
        fVar14 = work[finalLVar1] + work[finalLVar2]
        fVar11 = work[finalLVar6] - work[lVar5]
        fVar12 = fVar9 + fVar13

        work[finalLVar6 + 1] = fVar10 + fVar16
        fVar13 = fVar13 - fVar9
        fVar9 = fVar11 - fVar20
        work[finalLVar6] = fVar14 + fVar18
        fVar20 = fVar20 + fVar11
        work[finalLVar1] = fVar18 - fVar14
        work[finalLVar1 + 1] = fVar16 - fVar10
        work[lVar5] = (fVar9 - fVar12) * fVar8
        work[lVar5 + 1] = (fVar12 + fVar9) * fVar8
        work[finalLVar2 + 1] = (fVar13 - fVar20) * -fVar8
        work[finalLVar2] = (fVar13 + fVar20) * -fVar8
    }
}
