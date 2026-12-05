package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiPhoneDescriptorWriterSourceTest {
    private fun source(
        maximumPhoneCategoryIndex: Int = 13,
        minimumPhoneSecondsAt48: Float = 0.01f,
        maximumPhoneSecondsAt4C: Float = 1.5f,
        followingContextCountAtA0: Int = 3,
        precedingContextCountAt9C: Int = 2,
        includeLeadingFlagPairRawAtA8: Int = 0x80,
        layoutModeRawAtA9: Int = 0,
        auxiliaryByteRawAtAA: Int = 0xa5,
        opaqueDwordAtA4: Int = 0x12345678,
        opaqueDwordAtAC: Int = 0x89abcdef.toInt(),
        framePeriodNumeratorIntAt50: Int = 44_100,
        framePeriodDenominatorFloatAt54: Float = 44_100f,
        contextFlagRawAtCE0: Int = 0x7f,
        contextFlagRawAtCE1: Int = 0x02
    ) = S5ApiPhoneDescriptorWriterSource(
        maximumPhoneCategoryIndex = maximumPhoneCategoryIndex,
        minimumPhoneSecondsAt48 = minimumPhoneSecondsAt48,
        maximumPhoneSecondsAt4C = maximumPhoneSecondsAt4C,
        followingContextCountAtA0 = followingContextCountAtA0,
        precedingContextCountAt9C = precedingContextCountAt9C,
        includeLeadingFlagPairRawAtA8 = includeLeadingFlagPairRawAtA8,
        layoutModeRawAtA9 = layoutModeRawAtA9,
        auxiliaryByteRawAtAA = auxiliaryByteRawAtAA,
        opaqueDwordAtA4 = opaqueDwordAtA4,
        opaqueDwordAtAC = opaqueDwordAtAC,
        framePeriodNumeratorIntAt50 = framePeriodNumeratorIntAt50,
        framePeriodDenominatorFloatAt54 = framePeriodDenominatorFloatAt54,
        contextFlagRawAtCE0 = contextFlagRawAtCE0,
        contextFlagRawAtCE1 = contextFlagRawAtCE1
    )

    @Test
    fun mapsFunc5fd62874SourceFieldsIntoTheWrittenPhoneDescriptor() {
        val descriptor = source().toDescriptor()

        assertEquals(14, descriptor.categoryWidthAt10)
        assertEquals(0.01f, descriptor.minimumPhoneSecondsAt14, 0f)
        assertEquals(1.5f, descriptor.maximumPhoneSecondsAt18, 0f)
        assertEquals(3, descriptor.followingContextCountAt1C)
        assertEquals(2, descriptor.precedingContextCountAt20)
        assertTrue(descriptor.includeLeadingFlagPairAt24)
        assertEquals(0, descriptor.layoutModeAt25)
        assertEquals(0xa5, descriptor.auxiliaryByteAt26)
        assertEquals(0x89abcdef.toInt(), descriptor.opaqueDwordAt28)
        assertEquals(0x12345678, descriptor.opaqueDwordAt2C)
        assertEquals(1f, descriptor.framePeriodSecondsAt30!!, 0f)
        assertEquals(0x7f, descriptor.contextFlagRawAt34)
        assertEquals(0x02, descriptor.contextFlagRawAt35)

        val layout = descriptor.requireDefaultMode0()
        assertEquals(87, layout.rowWidth)
    }

    @Test
    fun categoryWidthIsMaximumCategoryIndexPlusOne() {
        val descriptor = source(maximumPhoneCategoryIndex = 17).toDescriptor()

        assertEquals(18, descriptor.categoryWidthAt10)
    }

    @Test
    fun narrowsIntegerNumeratorToFloatBeforeFramePeriodDivision() {
        val input = source(
            framePeriodNumeratorIntAt50 = 123_456_789,
            framePeriodDenominatorFloatAt54 = 44_100f
        )
        val expected = 123_456_789.toFloat() / 44_100f

        assertEquals(expected, input.toDescriptor().requireFramePeriodSeconds(), 0f)
    }

    @Test
    fun preservesZeroAndNonzeroRawBooleanFlagsWithoutChangingOtherBytes() {
        val descriptor = source(
            includeLeadingFlagPairRawAtA8 = 0,
            contextFlagRawAtCE0 = 0,
            contextFlagRawAtCE1 = 0xff
        ).toDescriptor()

        assertFalse(descriptor.includeLeadingFlagPairAt24)
        assertEquals(0, descriptor.contextFlagRawAt34)
        assertEquals(0xff, descriptor.contextFlagRawAt35)
    }

    @Test
    fun rejectsInvalidCategoryWidthAndContextCounts() {
        assertThrows(IllegalArgumentException::class.java) {
            source(maximumPhoneCategoryIndex = 12)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(followingContextCountAtA0 = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(precedingContextCountAt9C = -1)
        }
    }

    @Test
    fun rejectsInvalidDurationBoundsAndByteFields() {
        assertThrows(IllegalArgumentException::class.java) {
            source(minimumPhoneSecondsAt48 = Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(maximumPhoneSecondsAt4C = 0.01f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(layoutModeRawAtA9 = 256)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(contextFlagRawAtCE1 = -1)
        }
    }

    @Test
    fun rejectsInvalidFramePeriodSourceOperands() {
        assertThrows(IllegalArgumentException::class.java) {
            source(framePeriodNumeratorIntAt50 = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(framePeriodDenominatorFloatAt54 = 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source(framePeriodDenominatorFloatAt54 = Float.NaN)
        }
    }
}
