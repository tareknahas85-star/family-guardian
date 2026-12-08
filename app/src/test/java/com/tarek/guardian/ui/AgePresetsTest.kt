package com.tarek.guardian.ui

import com.tarek.guardian.data.CallMode
import com.tarek.guardian.data.Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgePresetsTest {

    @Test fun appliesYoungChildPreset() {
        val p = Policy()
        AgePresets.applyToPolicy(p, AgePresets.Group.YOUNG_6_9)
        assertEquals(120, p.dailyLimitMinutes)
        assertTrue(p.lockWhenLimitReached)
        assertTrue(p.filterWeb)
        assertEquals(CallMode.BLOCK_UNKNOWN, p.callMode)
        assertEquals(1, p.schedules.size)
        assertEquals(20 * 60 + 30, p.schedules.first().startMinute)
    }

    @Test fun appliesPreteenPreset() {
        val p = Policy()
        AgePresets.applyToPolicy(p, AgePresets.Group.PRETEEN_10_13)
        assertEquals(180, p.dailyLimitMinutes)
        assertEquals(2, p.schedules.size)
        assertTrue(p.schedules.any { it.id == "bedtime" })
        assertTrue(p.schedules.any { it.id == "study" })
    }

    @Test fun appliesTeenPreset() {
        val p = Policy()
        AgePresets.applyToPolicy(p, AgePresets.Group.TEEN_14_17)
        assertEquals(240, p.dailyLimitMinutes)
        assertFalse(p.lockWhenLimitReached)
        assertTrue(p.filterWeb)
        assertEquals(CallMode.OFF, p.callMode)
        assertFalse(p.schedules.first().lockDevice)
        assertTrue(p.schedules.first().blockInternet)
    }

    @Test fun pausedUntilDateMatchesOnlyToday() {
        val p = Policy(pausedUntilDate = "20261209")
        assertTrue(p.isPausedToday("20261209"))
        assertFalse(p.isPausedToday("20261210"))
        assertFalse(Policy().isPausedToday("20261209"))
    }
}
