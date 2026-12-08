package com.tarek.guardian.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberUtilsTest {

    @Test fun matchesLocalAndInternationalFormats() {
        assertTrue(NumberUtils.sameNumber("0945830002", "+963945830002"))
        assertTrue(NumberUtils.sameNumber("00963 945 830 002", "963-945-830-002"))
        assertTrue(NumberUtils.matchesAny("+963 945 830 002", listOf("0945830002")))
        assertFalse(NumberUtils.sameNumber("0945830002", "0945830003"))
    }

    @Test fun handlesShortcodesAndWithheldNumbers() {
        assertEquals("112", NumberUtils.key("112"))
        assertTrue(NumberUtils.isWithheld(null))
        assertTrue(NumberUtils.isWithheld(""))
        assertFalse(NumberUtils.matchesAny("", listOf("0945830002")))
    }
}
