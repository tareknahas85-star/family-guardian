package com.tarek.guardian.monitor

import com.tarek.guardian.data.ScheduleRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ScheduleRuleTest {

    @Test fun daytimeRuleMatchesInsideWindowOnly() {
        val study = ScheduleRule(
            id = "study",
            name = "Study",
            enabled = true,
            daysMask = ScheduleRule.maskOf(Calendar.MONDAY, Calendar.TUESDAY),
            startMinute = 16 * 60,
            endMinute = 18 * 60
        )
        assertTrue(study.isActiveAt(Calendar.MONDAY, 16 * 60))
        assertTrue(study.isActiveAt(Calendar.MONDAY, 17 * 60 + 59))
        assertFalse(study.isActiveAt(Calendar.MONDAY, 18 * 60))
        assertFalse(study.isActiveAt(Calendar.WEDNESDAY, 16 * 60 + 30))
    }

    @Test fun overnightRuleCrossesMidnight() {
        val bedtime = ScheduleRule(
            id = "bedtime",
            name = "Bedtime",
            enabled = true,
            daysMask = ScheduleRule.maskOf(Calendar.FRIDAY),
            startMinute = 22 * 60,
            endMinute = 7 * 60
        )
        assertTrue(bedtime.isActiveAt(Calendar.FRIDAY, 23 * 60))
        assertTrue(bedtime.isActiveAt(Calendar.SATURDAY, 6 * 60 + 59))
        assertFalse(bedtime.isActiveAt(Calendar.SATURDAY, 7 * 60))
        assertFalse(bedtime.isActiveAt(Calendar.FRIDAY, 6 * 60))
    }

    @Test fun disabledRuleNeverActive() {
        val rule = ScheduleRule(
            id = "off",
            name = "Off",
            enabled = false,
            daysMask = ScheduleRule.EVERY_DAY,
            startMinute = 0,
            endMinute = 23 * 60 + 59
        )
        assertFalse(rule.isActiveAt(Calendar.SUNDAY, 12 * 60))
    }
}
