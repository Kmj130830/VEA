package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VdmVoiceBankVersionMetadataReaderTest {
    @Test
    fun readsTheNativeNestedVersionMajorMinorAndRevisionFields() {
        val version = VdmVoiceBankVersionMetadataReader.parse(
            """{"Version":{"Major":7,"Minor":2,"Revision":1}}"""
        )

        assertEquals(VdmVoiceBankVersion(7, 2, 1), version)
    }

    @Test
    fun doesNotTreatTheDisplayVersionStringAsVdmMetadata() {
        val version = VdmVoiceBankVersionMetadataReader.parse(
            """{"version":"7.0.0"}"""
        )

        assertNull(version)
    }

    @Test
    fun rejectsMissingOrNegativeVersionComponents() {
        assertNull(
            VdmVoiceBankVersionMetadataReader.parse(
                """{"Version":{"Major":7,"Minor":2}}"""
            )
        )
        assertNull(
            VdmVoiceBankVersionMetadataReader.parse(
                """{"Version":{"Major":-1,"Minor":0,"Revision":0}}"""
            )
        )
    }

    @Test
    fun rejectsFractionalStringAndOutOfRangeComponents() {
        assertNull(
            VdmVoiceBankVersionMetadataReader.parse(
                """{"Version":{"Major":6.5,"Minor":0,"Revision":0}}"""
            )
        )
        assertNull(
            VdmVoiceBankVersionMetadataReader.parse(
                """{"Version":{"Major":"7","Minor":0,"Revision":0}}"""
            )
        )
        assertNull(
            VdmVoiceBankVersionMetadataReader.parse(
                """{"Version":{"Major":2147483648,"Minor":0,"Revision":0}}"""
            )
        )
    }

    @Test
    fun malformedJsonReturnsNullWithoutThrowing() {
        assertNull(VdmVoiceBankVersionMetadataReader.parse("{"))
    }
}
