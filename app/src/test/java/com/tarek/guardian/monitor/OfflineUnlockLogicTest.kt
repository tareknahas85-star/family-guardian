package com.tarek.guardian.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineUnlockLogicTest {

    @Test
    fun permanentUnlockStaysActiveAndIgnoresStaleLockCommands() {
        val t0 = 1_000_000L
        val state = OfflineUnlockLogic.createForMode(UnlockMode.PERMANENT, t0)

        assertTrue(OfflineUnlockLogic.isUnlockActive(state, t0))
        assertTrue(OfflineUnlockLogic.isUnlockActive(state, t0 + 86_400_000L * 30))
        assertFalse(OfflineUnlockLogic.isTempUnlockExpired(state, t0 + 86_400_000L * 30))

        // Queued before offline unlock -> ignored.
        assertTrue(OfflineUnlockLogic.shouldIgnoreLockCommand(state, t0 - 5_000L))
        assertTrue(OfflineUnlockLogic.shouldIgnoreLockCommand(state, t0))
        // Issued after offline unlock -> honored.
        assertFalse(OfflineUnlockLogic.shouldIgnoreLockCommand(state, t0 + 1L))
    }

    @Test
    fun temp30mAnd60mUnlockExpireAtDeadline() {
        val t0 = 5_000_000L
        val s30 = OfflineUnlockLogic.createForMode(UnlockMode.TEMP_30M, t0)
        assertTrue(OfflineUnlockLogic.isUnlockActive(s30, t0 + 29 * 60_000L))
        assertFalse(OfflineUnlockLogic.isTempUnlockExpired(s30, t0 + 29 * 60_000L))
        assertFalse(OfflineUnlockLogic.isUnlockActive(s30, t0 + 30 * 60_000L))
        assertTrue(OfflineUnlockLogic.isTempUnlockExpired(s30, t0 + 30 * 60_000L))

        val s60 = OfflineUnlockLogic.createForMode(UnlockMode.TEMP_60M, t0)
        assertTrue(OfflineUnlockLogic.isUnlockActive(s60, t0 + 59 * 60_000L))
        assertTrue(OfflineUnlockLogic.isTempUnlockExpired(s60, t0 + 60 * 60_000L))
    }

    @Test
    fun pinGuardReturnsNoPinWhenShorterThanFourDigits() {
        assertEquals(
            PinCheckResult.NoPinSet,
            PinAttemptGuard.check("1234", "", 0, 0L, 1_000L)
        )
        assertEquals(
            PinCheckResult.NoPinSet,
            PinAttemptGuard.check("123", "123", 0, 0L, 1_000L)
        )
    }

    @Test
    fun pinGuardSucceedsOnMatchAndRateLimitsAfterThreeWrongTries() {
        val t0 = 10_000L
        assertEquals(
            PinCheckResult.Success,
            PinAttemptGuard.check("4321", "4321", 1, 0L, t0)
        )

        val w1 = PinAttemptGuard.check("0000", "4321", 0, 0L, t0) as PinCheckResult.Wrong
        assertEquals(1, w1.newFailCount)
        assertEquals(2, w1.attemptsLeft)
        assertEquals(0L, w1.cooldownUntilMs)

        val w2 = PinAttemptGuard.check("1111", "4321", w1.newFailCount, 0L, t0 + 1_000L) as PinCheckResult.Wrong
        assertEquals(2, w2.newFailCount)
        assertEquals(1, w2.attemptsLeft)
        assertEquals(0L, w2.cooldownUntilMs)

        val w3 = PinAttemptGuard.check("2222", "4321", w2.newFailCount, 0L, t0 + 2_000L) as PinCheckResult.Wrong
        assertEquals(0, w3.newFailCount)
        assertEquals(0, w3.attemptsLeft)
        assertEquals(t0 + 2_000L + PinAttemptGuard.COOLDOWN_MS, w3.cooldownUntilMs)

        // Even the correct PIN is blocked while cooldown is active.
        val cd = PinAttemptGuard.check("4321", "4321", 0, w3.cooldownUntilMs, t0 + 10_000L) as PinCheckResult.Cooldown
        assertEquals(52, cd.remainingSeconds)

        // After cooldown expires, correct PIN unlocks normally.
        assertEquals(
            PinCheckResult.Success,
            PinAttemptGuard.check("4321", "4321", 0, w3.cooldownUntilMs, w3.cooldownUntilMs)
        )
    }
}
