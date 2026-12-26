package com.tarek.guardian

import android.content.Context

/** Local, on-device settings. The child's role is locked once chosen. */
object Prefs {
    private const val FILE = "guardian_prefs"
    const val ROLE_PARENT = "parent"
    const val ROLE_CHILD = "child"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun setRole(c: Context, role: String) = sp(c).edit().putString("role", role).apply()
    fun getRole(c: Context): String? = sp(c).getString("role", null)

    fun setPairCode(c: Context, code: String) {
        val norm = code.trim().uppercase()
        if (norm.isBlank()) {
            sp(c).edit().remove("pair").apply()
            return
        }
        addPairCode(c, norm)
    }

    fun getPairCode(c: Context): String? = sp(c).getString("pair", null)

    /** All child pair codes saved on this parent device (preserving order). */
    fun getPairCodes(c: Context): List<String> {
        val raw = sp(c).getString("pair_codes", "") ?: ""
        val list = raw.split(',').map { it.trim().uppercase() }.filter { it.isNotBlank() }.toMutableList()
        val active = getPairCode(c)?.trim()?.uppercase()
        if (!active.isNullOrBlank() && active !in list) {
            list.add(0, active)
        }
        return list.distinct()
    }

    /** Adds [code] to the saved children list and makes it the active code. */
    fun addPairCode(c: Context, code: String) {
        val norm = code.trim().uppercase()
        if (norm.isBlank()) return
        val list = getPairCodes(c).toMutableList()
        if (norm !in list) list.add(norm)
        sp(c).edit()
            .putString("pair", norm)
            .putString("pair_codes", list.joinToString(","))
            .apply()
    }

    /** Removes [code] from the saved children list and returns the new active code (or null). */
    fun removePairCode(c: Context, code: String): String? {
        val norm = code.trim().uppercase()
        val list = getPairCodes(c).filter { it != norm }
        val next = if (getPairCode(c)?.equals(norm, ignoreCase = true) == true) {
            list.firstOrNull()
        } else {
            getPairCode(c)?.trim()?.uppercase() ?: list.firstOrNull()
        }
        val ed = sp(c).edit().putString("pair_codes", list.joinToString(","))
        if (next != null) ed.putString("pair", next) else ed.remove("pair")
        ed.apply()
        return next
    }

    fun setChildLabel(c: Context, code: String, label: String) {
        val norm = code.trim().uppercase()
        if (norm.isBlank() || label.isBlank()) return
        sp(c).edit().putString("label_$norm", label.trim()).apply()
    }

    fun getChildLabel(c: Context, code: String): String? =
        sp(c).getString("label_${code.trim().uppercase()}", null)

    fun setChildPin(c: Context, pin: String) =
        sp(c).edit().putString("child_parent_pin", pin.trim()).apply()

    fun getChildPin(c: Context): String =
        sp(c).getString("child_parent_pin", "") ?: ""

    /** Persists active blocked packages (including "*") so lock state survives offline reboots. */
    fun setPersistedBlockedPackages(c: Context, pkgs: Set<String>) =
        sp(c).edit().putStringSet("persisted_blocked", pkgs.toSet()).apply()

    fun getPersistedBlockedPackages(c: Context): HashSet<String> =
        HashSet(sp(c).getStringSet("persisted_blocked", emptySet()) ?: emptySet())

    fun setPowerGuardPrefs(c: Context, whenLocked: Boolean, always: Boolean) =
        sp(c).edit()
            .putBoolean("power_guard_locked", whenLocked)
            .putBoolean("power_guard_always", always)
            .apply()

    fun isBlockPowerWhenLocked(c: Context): Boolean =
        sp(c).getBoolean("power_guard_locked", true)

    fun isBlockPowerAlways(c: Context): Boolean =
        sp(c).getBoolean("power_guard_always", false)

    // ── Offline Parent PIN Unlock & Attempt Guard ───────────────────────────

    fun setOfflineUnlock(c: Context, state: com.tarek.guardian.monitor.OfflineUnlockState) =
        sp(c).edit()
            .putBoolean("offline_unlock_perm", state.permanent)
            .putLong("offline_unlock_until", state.untilMs)
            .putLong("offline_unlock_at", state.unlockedAtMs)
            .apply()

    fun getOfflineUnlock(c: Context): com.tarek.guardian.monitor.OfflineUnlockState {
        val s = sp(c)
        return com.tarek.guardian.monitor.OfflineUnlockState(
            permanent = s.getBoolean("offline_unlock_perm", false),
            untilMs = s.getLong("offline_unlock_until", 0L),
            unlockedAtMs = s.getLong("offline_unlock_at", 0L)
        )
    }

    fun clearOfflineUnlock(c: Context) =
        sp(c).edit()
            .remove("offline_unlock_perm")
            .remove("offline_unlock_until")
            .remove("offline_unlock_at")
            .apply()

    fun setPinGuardState(c: Context, fails: Int, cooldownUntilMs: Long) =
        sp(c).edit()
            .putInt("pin_guard_fails", fails)
            .putLong("pin_guard_cooldown_until", cooldownUntilMs)
            .apply()

    fun getPinFailCount(c: Context): Int = sp(c).getInt("pin_guard_fails", 0)

    fun getPinCooldownUntil(c: Context): Long = sp(c).getLong("pin_guard_cooldown_until", 0L)

    /**
     * One-shot upgrade flag: turns "notify me about" up to every event type on
     * this parent's phone the first time the policy loads after this feature
     * shipped, without overriding a deliberate narrower choice made afterwards.
     */
    fun isNotifyAllMigrated(c: Context): Boolean = sp(c).getBoolean("notify_all_migrated", false)
    fun setNotifyAllMigrated(c: Context) = sp(c).edit().putBoolean("notify_all_migrated", true).apply()
}
