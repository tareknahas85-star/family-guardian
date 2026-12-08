package com.tarek.guardian.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrPairingTest {

    @Test fun parsesPrefixedAndPlainCodes() {
        assertEquals("ABC234", QrPairing.parsePairCode("FG:abc234"))
        assertEquals("XYZ789", QrPairing.parsePairCode("FG-PARENT:xyz789"))
        assertEquals("K9M4P2", QrPairing.parsePairCode("  k9m4p2 \n"))
    }

    @Test fun rejectsTooShortOrBlankCodes() {
        assertNull(QrPairing.parsePairCode(null))
        assertNull(QrPairing.parsePairCode("   "))
        assertNull(QrPairing.parsePairCode("FG:AB"))
    }
}
