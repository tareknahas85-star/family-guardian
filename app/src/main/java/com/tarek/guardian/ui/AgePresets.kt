package com.tarek.guardian.ui

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.tarek.guardian.L10n
import com.tarek.guardian.R
import com.tarek.guardian.data.CallMode
import com.tarek.guardian.data.Policy
import com.tarek.guardian.data.ScheduleRule
import java.util.Calendar

/**
 * One-tap age presets so new parents get sensible daily limits, schedules,
 * call filtering, and safe browsing without tweaking every slider manually.
 */
object AgePresets {

    enum class Group { YOUNG_6_9, PRETEEN_10_13, TEEN_14_17 }

    fun applyToPolicy(p: Policy, group: Group) {
        val weekdays = ScheduleRule.maskOf(
            Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY,
            Calendar.WEDNESDAY, Calendar.THURSDAY
        )
        when (group) {
            Group.YOUNG_6_9 -> {
                p.dailyLimitMinutes = 120
                p.lockWhenLimitReached = true
                p.filterWeb = true
                p.callMode = CallMode.BLOCK_UNKNOWN
                p.schedules = listOf(
                    ScheduleRule(
                        id = "bedtime",
                        name = "Bedtime",
                        enabled = true,
                        daysMask = ScheduleRule.EVERY_DAY,
                        startMinute = 20 * 60 + 30,
                        endMinute = 7 * 60,
                        blockInternet = true,
                        lockDevice = true
                    )
                )
            }
            Group.PRETEEN_10_13 -> {
                p.dailyLimitMinutes = 180
                p.lockWhenLimitReached = true
                p.filterWeb = true
                p.callMode = CallMode.BLOCK_UNKNOWN
                p.schedules = listOf(
                    ScheduleRule(
                        id = "bedtime",
                        name = "Bedtime",
                        enabled = true,
                        daysMask = ScheduleRule.EVERY_DAY,
                        startMinute = 21 * 60 + 30,
                        endMinute = 6 * 60 + 30,
                        blockInternet = true,
                        lockDevice = true
                    ),
                    ScheduleRule(
                        id = "study",
                        name = "Study time",
                        enabled = true,
                        daysMask = weekdays,
                        startMinute = 16 * 60,
                        endMinute = 18 * 60,
                        blockInternet = false,
                        lockDevice = false
                    )
                )
            }
            Group.TEEN_14_17 -> {
                p.dailyLimitMinutes = 240
                p.lockWhenLimitReached = false
                p.filterWeb = true
                p.callMode = CallMode.OFF
                p.schedules = listOf(
                    ScheduleRule(
                        id = "bedtime",
                        name = "Bedtime",
                        enabled = true,
                        daysMask = ScheduleRule.EVERY_DAY,
                        startMinute = 23 * 60,
                        endMinute = 6 * 60 + 30,
                        blockInternet = true,
                        lockDevice = false
                    )
                )
            }
        }
    }

    fun showPickerDialog(ctx: Context, host: MainActivity?, isOnboarding: Boolean = false) {
        val options = arrayOf(
            L10n.s(R.string.preset_age_6_9),
            L10n.s(R.string.preset_age_10_13),
            L10n.s(R.string.preset_age_14_17)
        )
        val groups = arrayOf(Group.YOUNG_6_9, Group.PRETEEN_10_13, Group.TEEN_14_17)

        AlertDialog.Builder(ctx)
            .setTitle(if (isOnboarding) R.string.preset_age_onboard_title else R.string.preset_age_title)
            .setItems(options) { _, which ->
                val g = groups[which]
                host?.savePolicy { applyToPolicy(it, g) }
                Toast.makeText(ctx, L10n.s(R.string.preset_age_applied), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(if (isOnboarding) R.string.skip else R.string.cancel, null)
            .show()
    }
}
