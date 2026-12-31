package com.kmj.vea.engine

/**
 * Ports FUN_18007E140's 32-Float butterfly and the final direction-specific
 * permutation in FUN_18007D700 / FUN_18007FCA0.
 *
 * The native helper consumes coefficient-table entries [1], [2], and [3]
 * (byte offsets +0x04, +0x08, +0x0C from the supplied Float pointer).
 */
object S5MegpoidNativeFftThirtyTwoFloatButterfly {
    fun transformInPlace(
        work: FloatArray,
        coefficientTable: FloatArray,
        direction: S5MegpoidNativeFftDirection
    ) {
        require(work.size >= 32) {
            "Native 32-Float FFT work buffer is shorter than 32 values."
        }
        require(coefficientTable.size >= 4) {
            "Native 32-Float butterfly requires coefficient entries [1..3]."
        }

        val fVar8 = work[8] + work[24]
        val fVar11 = work[8] - work[24]
        val fVar5 = work[9] + work[25]
        val fVar15 = work[9] - work[25]
        val fVar7 = coefficientTable[3]
        val fVar10 = coefficientTable[2]
        val fVar31 = work[1] + work[17]
        val fVar28 = work[0] + work[16]
        val fVar13 = work[0] - work[16]
        val fVar19 = work[1] - work[17]
        val fVar18 = coefficientTable[1]

        val fVar1 = fVar5 + fVar31
        val fVar2 = fVar8 + fVar28
        val fVar28Reduced = fVar28 - fVar8
        val fVar31Reduced = fVar31 - fVar5
        val fVar5Reduced = fVar13 - fVar15
        val fVar15Reduced = fVar15 + fVar13
        val fVar3 = fVar11 + fVar19
        val fVar19Reduced = fVar19 - fVar11
        val fVar11Pair = work[11] + work[27]
        val fVar14 = work[11] - work[27]
        val fVar8Pair = work[10] + work[26]
        val fVar12 = work[10] - work[26]
        val fVar29 = work[2] + work[18]
        val fVar16 = work[2] - work[18]
        val fVar32 = work[3] + work[19]
        val fVar20 = work[3] - work[19]

        val fVar4 = fVar8Pair + fVar29
        val fVar29Reduced = fVar29 - fVar8Pair
        val fVar13Reduced = fVar16 - fVar14
        val fVar8Reduced = fVar11Pair + fVar32
        val fVar32Reduced = fVar32 - fVar11Pair
        val fVar11Reduced = fVar12 + fVar20
        val fVar20Reduced = fVar20 - fVar12
        val fVar14Reduced = fVar14 + fVar16
        val fVar6 = fVar13Reduced * fVar10 - fVar11Reduced * fVar7
        val fVar9 = fVar13Reduced * fVar7 + fVar11Reduced * fVar10

        val fVar24 = work[4] + work[20]
        val fVar17 = work[4] - work[20]
        val fVar21 = fVar20Reduced * fVar7 + fVar14Reduced * fVar10
        val fVar16Reduced = fVar14Reduced * fVar7 - fVar20Reduced * fVar10
        val fVar10Pair = work[12] + work[28]
        val fVar7Pair = work[13] + work[29]
        val fVar13Pair = work[12] - work[28]
        val fVar12Pair = work[13] - work[29]
        val fVar22 = work[5] - work[21]
        val fVar26 = work[5] + work[21]
        val fVar11Triple = fVar10Pair + fVar24
        val fVar24Reduced = fVar24 - fVar10Pair
        val fVar35 = fVar13Pair + fVar22
        val fVar22Reduced = fVar22 - fVar13Pair
        val fVar14Pair = work[14] + work[30]
        val fVar20Pair = work[14] - work[30]
        val fVar13Triple = fVar7Pair + fVar26
        val fVar26Reduced = fVar26 - fVar7Pair
        val fVar7Reduced = fVar17 - fVar12Pair
        val fVar12Reduced = fVar12Pair + fVar17
        val fVar10Triple = work[15] + work[31]
        val fVar27 = work[15] - work[31]

        val fVar23 = (fVar22Reduced - fVar12Reduced) * fVar18
        val fVar34 = (fVar7Reduced - fVar35) * fVar18
        val fVar36 = (fVar35 + fVar7Reduced) * fVar18
        val fVar38 = work[7] + work[23]
        val fVar35Pair = work[7] - work[23]
        val fVar33 = (fVar22Reduced + fVar12Reduced) * fVar18
        val fVar37 = work[6] + work[22]
        val fVar7PairDifference = work[6] - work[22]
        val fVar12Triple = fVar14Pair + fVar37
        val fVar17Pair = fVar7PairDifference - fVar27
        val fVar27Pair = fVar27 + fVar7PairDifference
        val fVar22Pair = fVar20Pair + fVar35Pair
        val fVar35Reduced = fVar35Pair - fVar20Pair
        val fVar37Reduced = fVar37 - fVar14Pair
        val fVar7Triple = coefficientTable[2]
        val fVar14Triple = fVar10Triple + fVar38
        val fVar38Reduced = fVar38 - fVar10Triple
        val fVar10Quad = coefficientTable[3]

        val fVar25 = fVar17Pair * fVar10Quad - fVar22Pair * fVar7Triple
        val fVar30 = fVar22Pair * fVar10Quad + fVar17Pair * fVar7Triple
        val fVar22Triple = fVar27Pair * fVar7Triple - fVar35Reduced * fVar10Quad
        val fVar35Triple = fVar27Pair * fVar10Quad + fVar35Reduced * fVar7Triple
        val fVar17Triple = fVar15Reduced - fVar33
        val fVar33Reduced = fVar33 + fVar15Reduced
        val fVar20Triple = fVar19Reduced - fVar23
        val fVar23Reduced = fVar23 + fVar19Reduced
        val fVar7Quad = fVar16Reduced - fVar22Triple
        val fVar10Quint = fVar21 - fVar35Triple
        val fVar35Quint = fVar35Triple + fVar21
        val fVar22Quad = fVar22Triple + fVar16Reduced

        val core = FloatArray(32)
        core[24] = fVar7Quad + fVar17Triple
        core[25] = fVar10Quint + fVar20Triple
        core[26] = fVar17Triple - fVar7Quad
        core[27] = fVar20Triple - fVar10Quint
        core[30] = fVar35Quint + fVar33Reduced
        val fVar17Quad = fVar36 + fVar3
        val fVar3Reduced = fVar3 - fVar36
        val fVar16Triple = fVar34 + fVar5Reduced
        core[28] = fVar33Reduced - fVar35Quint
        core[31] = fVar23Reduced - fVar22Quad
        val fVar5Triple = fVar5Reduced - fVar34
        val fVar7Quint = fVar25 + fVar6
        core[29] = fVar22Quad + fVar23Reduced
        val fVar6Reduced = fVar6 - fVar25
        val fVar10Sext = fVar30 + fVar9
        val fVar9Reduced = fVar9 - fVar30
        core[16] = fVar7Quint + fVar16Triple
        core[18] = fVar16Triple - fVar7Quint
        core[17] = fVar10Sext + fVar17Quad
        core[20] = fVar5Triple - fVar9Reduced
        core[19] = fVar17Quad - fVar10Sext
        core[22] = fVar9Reduced + fVar5Triple
        val fVar16Quad = fVar37Reduced + fVar32Reduced
        val fVar32Quad = fVar32Reduced - fVar37Reduced
        core[21] = fVar6Reduced + fVar3Reduced
        core[23] = fVar3Reduced - fVar6Reduced
        val fVar7Sext = fVar29Reduced - fVar38Reduced
        val fVar38Quint = fVar38Reduced + fVar29Reduced
        val fVar10Sept = fVar24Reduced + fVar31Reduced
        val fVar31ReducedFinal = fVar31Reduced - fVar24Reduced
        val fVar3Quad = (fVar7Sext - fVar16Quad) * fVar18
        val fVar5Quad = (fVar38Quint - fVar32Quad) * fVar18
        val fVar17Quint = (fVar32Quad + fVar38Quint) * fVar18
        val fVar18Reduced = (fVar16Quad + fVar7Sext) * fVar18
        val fVar7Sept = fVar28Reduced - fVar26Reduced
        val fVar26ReducedAgain = fVar26Reduced + fVar28Reduced
        core[9] = fVar18Reduced + fVar10Sept
        core[11] = fVar10Sept - fVar18Reduced
        core[8] = fVar3Quad + fVar7Sept
        core[10] = fVar7Sept - fVar3Quad
        core[13] = fVar5Quad + fVar31ReducedFinal
        core[15] = fVar31ReducedFinal - fVar5Quad
        core[14] = fVar17Quint + fVar26ReducedAgain
        val fVar5Quint = fVar13Triple + fVar1
        core[12] = fVar26ReducedAgain - fVar17Quint
        val fVar18Triple = fVar11Triple + fVar2
        val fVar2Reduced = fVar2 - fVar11Triple
        val fVar1Reduced = fVar1 - fVar13Triple
        val fVar10Oct = fVar14Triple + fVar8Reduced
        val fVar8Quint = fVar8Reduced - fVar14Triple
        val fVar7Oct = fVar12Triple + fVar4
        val fVar4Reduced = fVar4 - fVar12Triple
        core[1] = fVar10Oct + fVar5Quint
        core[3] = fVar5Quint - fVar10Oct
        core[0] = fVar7Oct + fVar18Triple
        core[2] = fVar18Triple - fVar7Oct
        core[5] = fVar4Reduced + fVar1Reduced
        core[7] = fVar1Reduced - fVar4Reduced
        core[4] = fVar2Reduced - fVar8Quint
        core[6] = fVar8Quint + fVar2Reduced

        val order = when (direction) {
            S5MegpoidNativeFftDirection.NEGATIVE -> intArrayOf(
                0, 1, 30, 31, 14, 15, 22, 23,
                6, 7, 26, 27, 10, 11, 18, 19,
                2, 3, 28, 29, 12, 13, 20, 21,
                4, 5, 24, 25, 8, 9, 16, 17
            )
            S5MegpoidNativeFftDirection.POSITIVE -> intArrayOf(
                0, 1, 16, 17, 8, 9, 24, 25,
                4, 5, 20, 21, 12, 13, 28, 29,
                2, 3, 18, 19, 10, 11, 26, 27,
                6, 7, 22, 23, 14, 15, 30, 31
            )
        }

        for (index in order.indices) {
            work[index] = core[order[index]]
        }
    }
}
