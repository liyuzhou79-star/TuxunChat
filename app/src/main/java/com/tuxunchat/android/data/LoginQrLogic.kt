package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.KeyBackup
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The two-in-one login code payload (design card §75.5).
 *
 * One picture plus one code password replaces typing the account
 * id, the account password AND the 32-digit key code on a new
 * device: the payload carries the synthetic login email, the
 * account password and the account's current key code, sealed
 * with [KeyBackup] under a password the user sets for the code
 * itself. The picture alone opens nothing — the sealing password
 * is never stored anywhere; the plaintext exists only in memory
 * while the login chain runs.
 */
object LoginQrLogic {

    @Serializable
    data class Payload(
        val email: String,
        val password: String,
        val code: String
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Seals a payload under [qrPassword]; the result rides in the QR. */
    fun seal(payload: Payload, qrPassword: String): String =
        KeyBackup.encrypt(
            json.encodeToString(payload).toByteArray(Charsets.UTF_8),
            qrPassword
        )

    /** Opens a sealed payload; null on a wrong password or damage. */
    fun open(sealed: String, qrPassword: String): Payload? {
        val plain = KeyBackup.decrypt(sealed, qrPassword) ?: return null
        return try {
            val parsed = json.decodeFromString<Payload>(String(plain, Charsets.UTF_8))
            parsed.takeIf {
                it.email.isNotBlank() && it.password.isNotEmpty() && it.code.isNotEmpty()
            }
        } catch (e: Exception) {
            null
        }
    }
}
