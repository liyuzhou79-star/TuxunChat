package com.tuxunchat.android.util

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure relock / PIN-shape rules for the app lock (design card §18.2),
 * kept Android-free so they are unit-testable.
 */
object AppLockLogic {

    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 6
    const val MAX_FAILURES = 5
    const val COOLDOWN_MS = 30_000L

    /** A lock PIN is 4–6 characters, ASCII digits only (no full-width digits). */
    fun isPinShape(pin: String): Boolean =
        pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it in '0'..'9' }

    /**
     * Whether the app must be locked again when it comes back to the
     * foreground.
     *
     * - Lock off: never.
     * - [lastBackgroundMs] null means a cold start: always lock.
     * - [relockMinutes] 0 means "immediately": any trip to the
     *   background relocks (a null/unknown background time is a cold
     *   start and is handled by the rule above).
     * - Otherwise relock once the background stay exceeds the chosen
     *   number of minutes.
     */
    fun shouldRelock(
        enabled: Boolean,
        lastBackgroundMs: Long?,
        nowMs: Long,
        relockMinutes: Int
    ): Boolean {
        if (!enabled) return false
        if (lastBackgroundMs == null) return true
        if (relockMinutes <= 0) return true
        return nowMs - lastBackgroundMs > relockMinutes * 60_000L
    }
}

/**
 * App lock state (design card §18.2): an on/off flag, a PBKDF2-hashed
 * PIN (never plaintext), the chosen relock delay and the wrong-PIN
 * failure counter with its cooldown deadline. Everything lives in a
 * dedicated SharedPreferences file so it survives account switches —
 * the lock guards the device, not one account.
 */
class AppLock(context: Context) {

    enum class Verify { OK, WRONG, COOLDOWN }

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun hasPin(): Boolean =
        !prefs.getString(KEY_PIN_HASH, null).isNullOrEmpty() &&
            !prefs.getString(KEY_PIN_SALT, null).isNullOrEmpty()

    /** Stores [pin] as a fresh salted PBKDF2 hash and turns the lock on. */
    fun setPin(pin: String) {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(pin, salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putBoolean(KEY_ENABLED, true)
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_COOLDOWN_UNTIL, 0L)
            .apply()
    }

    /** Turns the lock off, but only when [pin] verifies. */
    fun disable(pin: String): Boolean {
        if (verifyPin(pin) != Verify.OK) return false
        prefs.edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_SALT)
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_COOLDOWN_UNTIL, 0L)
            .apply()
        return true
    }

    /**
     * Checks [pin] against the stored hash. Five wrong attempts in a
     * row start a 30-second cooldown during which every attempt —
     * even a correct one — returns [Verify.COOLDOWN]. A success
     * clears the failure counter.
     */
    fun verifyPin(pin: String): Verify {
        val now = System.currentTimeMillis()
        if (now < prefs.getLong(KEY_COOLDOWN_UNTIL, 0L)) return Verify.COOLDOWN
        val saltB64 = prefs.getString(KEY_PIN_SALT, null) ?: return Verify.WRONG
        val hashB64 = prefs.getString(KEY_PIN_HASH, null) ?: return Verify.WRONG
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull()
            ?: return Verify.WRONG
        val expected = runCatching { Base64.decode(hashB64, Base64.NO_WRAP) }.getOrNull()
            ?: return Verify.WRONG
        val actual = hashPin(pin, salt)
        return if (MessageDigest.isEqual(expected, actual)) {
            prefs.edit()
                .putInt(KEY_FAIL_COUNT, 0)
                .putLong(KEY_COOLDOWN_UNTIL, 0L)
                .apply()
            Verify.OK
        } else {
            val fails = prefs.getInt(KEY_FAIL_COUNT, 0) + 1
            val editor = prefs.edit().putInt(KEY_FAIL_COUNT, fails)
            if (fails >= AppLockLogic.MAX_FAILURES) {
                editor.putLong(KEY_COOLDOWN_UNTIL, now + AppLockLogic.COOLDOWN_MS)
                editor.putInt(KEY_FAIL_COUNT, 0)
            }
            editor.apply()
            Verify.WRONG
        }
    }

    /** Milliseconds left in the wrong-PIN cooldown; 0 when not cooling down. */
    fun cooldownRemainingMs(): Long =
        (prefs.getLong(KEY_COOLDOWN_UNTIL, 0L) - System.currentTimeMillis())
            .coerceAtLeast(0L)

    fun relockMinutes(): Int = prefs.getInt(KEY_RELOCK_MINUTES, DEFAULT_RELOCK_MINUTES)

    /** Only 0 (immediately), 1 or 5 minutes are accepted; anything else is ignored. */
    fun setRelockMinutes(minutes: Int) {
        if (minutes !in ALLOWED_RELOCK_MINUTES) return
        prefs.edit().putInt(KEY_RELOCK_MINUTES, minutes).apply()
    }

    /** Convenience for the activity layer: should the lock screen show now? */
    fun shouldRelockNow(lastBackgroundMs: Long?, nowMs: Long): Boolean =
        AppLockLogic.shouldRelock(isEnabled(), lastBackgroundMs, nowMs, relockMinutes())

    private fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
    }

    companion object {
        private const val FILE = "app_lock"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_RELOCK_MINUTES = "relock_minutes"
        private const val KEY_FAIL_COUNT = "fail_count"
        private const val KEY_COOLDOWN_UNTIL = "cooldown_until"

        private const val DEFAULT_RELOCK_MINUTES = 1
        private val ALLOWED_RELOCK_MINUTES = setOf(0, 1, 5)

        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val ITERATIONS = 120_000
        private const val SALT_BYTES = 16
        private const val KEY_BITS = 32 * 8
    }
}
