package com.cricketsim.server

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Passwords, recovery codes and session tokens. A password is never stored: only "pbkdf2_sha256$iterations$salt$hash" (PBKDF2 with a random salt). The number of iterations is
 * a trade-off between safety and the free host's slow CPU (PBKDF2_ITERATIONS in the environment changes it; each stored hash remembers its own number).
 */
object Passwords {
    private const val SEP = "$"
    private val random = SecureRandom()
    private val iterations: Int = System.getenv("PBKDF2_ITERATIONS")?.toIntOrNull()?.coerceIn(10_000, 1_000_000) ?: 120_000

    // No 0, 1, I, O: a recovery code is written down and read out, so the look-alikes are left out.
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

    private fun pbkdf2(password: String, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun hash(password: String): String {
        val salt = ByteArray(16)
        random.nextBytes(salt)
        return "pbkdf2_sha256" + SEP + iterations + SEP + b64(salt) + SEP + b64(pbkdf2(password, salt, iterations))
    }

    fun verify(password: String, stored: String): Boolean {
        val parts = stored.split(SEP)
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val rounds = parts[1].toIntOrNull() ?: return false
        val salt = try { unb64(parts[2]) } catch (e: IllegalArgumentException) { return false }
        val expected = try { unb64(parts[3]) } catch (e: IllegalArgumentException) { return false }
        return MessageDigest.isEqual(pbkdf2(password, salt, rounds), expected)
    }

    /** A hash of nothing, checked against when a username does not exist, so a wrong username takes as long as a wrong password. */
    val DUMMY_HASH: String by lazy { hash("this is not a real password") }

    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    /** A new session token: 32 random bytes. The phone keeps the token; the database keeps only its SHA-256. */
    fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** A new recovery code like "ABCD-EFGH-JKLM-NPQR" (16 characters, about 80 bits). */
    fun newRecoveryCode(): String {
        val sb = StringBuilder()
        for (i in 0 until 16) {
            if (i > 0 && i % 4 == 0) sb.append('-')
            sb.append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    /** Capitals, with dashes and spaces taken out, so a code typed any way matches. */
    fun normalizeRecovery(code: String): String = code.uppercase().filter { it.isLetterOrDigit() }
}
