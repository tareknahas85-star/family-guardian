package com.tarek.guardian.monitor

/**
 * Pure JVM-testable rules for unlocking a locked child phone offline using the
 * Parent PIN (permanently or temporarily) and rate-limiting wrong PIN tries.
 */
enum class UnlockMode(val durationMs: Long) {
    PERMANENT(0L),
    TEMP_30M(30 * 60_000L),
    TEMP_60M(60 * 60_000L)
}

data class OfflineUnlockState(
    val permanent: Boolean = false,
    val untilMs: Long = 0L,
    val unlockedAtMs: Long = 0L
)

object OfflineUnlockLogic {

    fun isUnlockActive(state: OfflineUnlockState, nowMs: Long): Boolean =
        state.permanent || (state.untilMs > 0L && nowMs < state.untilMs)

    fun isTempUnlockExpired(state: OfflineUnlockState, nowMs: Long): Boolean =
        !state.permanent && state.untilMs > 0L && nowMs >= state.untilMs

    /**
     * Ignores stale LOCK_NOW commands queued before the parent unlocked offline,
     * while honoring newer LOCK_NOW commands issued afterwards.
     */
    fun shouldIgnoreLockCommand(state: OfflineUnlockState, cmdTs: Long): Boolean =
        (state.permanent || state.untilMs > 0L) && cmdTs > 0L && cmdTs <= state.unlockedAtMs

    fun createForMode(mode: UnlockMode, nowMs: Long): OfflineUnlockState =
        if (mode == UnlockMode.PERMANENT) {
            OfflineUnlockState(permanent = true, untilMs = 0L, unlockedAtMs = nowMs)
        } else {
            OfflineUnlockState(permanent = false, untilMs = nowMs + mode.durationMs, unlockedAtMs = nowMs)
        }
}

sealed class PinCheckResult {
    object NoPinSet : PinCheckResult()
    data class Cooldown(val remainingSeconds: Int) : PinCheckResult()
    object Success : PinCheckResult()
    data class Wrong(
        val newFailCount: Int,
        val attemptsLeft: Int,
        val cooldownUntilMs: Long
    ) : PinCheckResult()
}

object PinAttemptGuard {
    const val MAX_ATTEMPTS = 3
    const val COOLDOWN_MS = 60_000L

    fun check(
        entered: String,
        expected: String,
        currentFails: Int,
        cooldownUntilMs: Long,
        nowMs: Long
    ): PinCheckResult {
        val cleanExpected = expected.trim()
        if (cleanExpected.length < 4) return PinCheckResult.NoPinSet
        if (cooldownUntilMs > nowMs) {
            val remSec = ((cooldownUntilMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(1)
            return PinCheckResult.Cooldown(remSec)
        }
        if (entered.trim() == cleanExpected) return PinCheckResult.Success
        val next = currentFails + 1
        return if (next >= MAX_ATTEMPTS) {
            PinCheckResult.Wrong(
                newFailCount = 0,
                attemptsLeft = 0,
                cooldownUntilMs = nowMs + COOLDOWN_MS
            )
        } else {
            PinCheckResult.Wrong(
                newFailCount = next,
                attemptsLeft = MAX_ATTEMPTS - next,
                cooldownUntilMs = 0L
            )
        }
    }
}
