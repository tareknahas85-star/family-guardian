package com.tarek.guardian.monitor

/**
 * Pure detection helper for Android / OEM Power Off & Restart menus
 * (stock AOSP, Samsung One UI, Xiaomi MIUI/HyperOS, Huawei EMUI, etc.).
 */
object PowerMenuDetector {

    private val POWER_OFF_EXACT = setOf(
        "power off",
        "shut down",
        "shutdown",
        "turn off",
        "power off?",
        "إيقاف التشغيل",
        "ايقاف التشغيل",
        "إغلاق الهاتف",
        "اغلاق الهاتف",
        "إيقاف تشغيل",
        "ايقاف تشغيل"
    )

    private val RESTART_EXACT = setOf(
        "restart",
        "reboot",
        "restart?",
        "إعادة التشغيل",
        "اعادة التشغيل",
        "إعادة تشغيل",
        "اعادة تشغيل"
    )

    private val CONFIRM_SUBSTRINGS = listOf(
        "tap again to power off",
        "tap again to turn off",
        "tap again to restart",
        "tap to power off",
        "tap to restart",
        "اضغط مرة أخرى لإيقاف التشغيل",
        "انقر مجدداً لإيقاف التشغيل",
        "اضغط مرة أخرى لإعادة التشغيل",
        "انقر مجدداً لإعادة التشغيل"
    )

    private val CONTEXT_COMPANIONS = setOf(
        "emergency",
        "emergency call",
        "emergency mode",
        "lockdown",
        "lock down",
        "طوارئ",
        "مكالمة طوارئ",
        "وضع الإغلاق",
        "قفل"
    )

    private val POWER_CLASS_HINTS = listOf(
        "globalactions",
        "shutdownthread",
        "powermenu",
        "shutdowndialog",
        "rebootdialog"
    )

    fun isSystemPowerPackage(pkg: String): Boolean {
        val p = pkg.trim().lowercase()
        if (p.isEmpty() || p == "com.tarek.guardian") return false
        return p == "android" ||
            p.contains("systemui") ||
            p.contains("globalactions") ||
            p.contains("powermenu") ||
            p == "com.huawei.android.internal.app" ||
            p == "androidhwext"
    }

    fun isPowerDialogClassName(className: String?): Boolean {
        if (className.isNullOrBlank()) return false
        val lower = className.lowercase()
        return POWER_CLASS_HINTS.any { it in lower }
    }

    /**
     * Evaluates short trimmed accessibility labels from a system window.
     * Avoids matching arbitrary notifications by checking exact power/restart strings
     * or requiring Restart to appear alongside another power-menu companion label.
     */
    fun containsPowerMenuLabels(rawLabels: Collection<String>): Boolean {
        val labels = rawLabels
            .map { it.trim().lowercase() }
            .filter { it.length in 2..60 }
        if (labels.isEmpty()) return false

        var hasPowerOff = false
        var hasRestart = false
        var hasCompanion = false

        for (label in labels) {
            if (CONFIRM_SUBSTRINGS.any { it in label }) return true
            if (label in POWER_OFF_EXACT) {
                hasPowerOff = true
            }
            if (label in RESTART_EXACT) {
                hasRestart = true
            }
            if (label in CONTEXT_COMPANIONS) {
                hasCompanion = true
            }
        }

        if (hasPowerOff) return true
        if (hasRestart && hasCompanion) return true
        return false
    }
}
