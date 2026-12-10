package com.tarek.guardian.monitor

import com.tarek.guardian.data.Policy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerMenuDetectorTest {

    @Test fun detectsEnglishAndArabicPowerMenus() {
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("Emergency", "Power off", "Restart")))
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("Shut down", "Reboot")))
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("طوارئ", "إيقاف التشغيل", "إعادة التشغيل")))
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("Tap again to power off")))
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("اضغط مرة أخرى لإعادة التشغيل")))
        assertTrue(PowerMenuDetector.containsPowerMenuLabels(listOf("Restart", "Emergency")))
    }

    @Test fun ignoresNormalAppsAndArbitraryText() {
        assertTrue(PowerMenuDetector.isSystemPowerPackage("com.android.systemui"))
        assertTrue(PowerMenuDetector.isSystemPowerPackage("android"))
        assertTrue(PowerMenuDetector.isSystemPowerPackage("com.samsung.android.globalactions"))
        assertFalse(PowerMenuDetector.isSystemPowerPackage("com.whatsapp"))
        assertFalse(PowerMenuDetector.isSystemPowerPackage("com.tarek.guardian"))

        assertTrue(PowerMenuDetector.isPowerDialogClassName("com.android.server.policy.GlobalActionsDialog"))
        assertFalse(PowerMenuDetector.isPowerDialogClassName("com.android.systemui.statusbar.NotificationShadeWindowView"))

        assertFalse(PowerMenuDetector.containsPowerMenuLabels(listOf("Settings", "Wi-Fi", "Bluetooth")))
        assertFalse(PowerMenuDetector.containsPowerMenuLabels(listOf("Restart")))
    }

    @Test fun defaultPolicyProtectsPowerWhenLocked() {
        val p = Policy()
        assertTrue(p.blockPowerWhenLocked)
        assertFalse(p.blockPowerAlways)
    }
}
