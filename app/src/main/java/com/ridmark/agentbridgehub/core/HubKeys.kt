package com.ridmark.agentbridgehub.core

import java.security.MessageDigest

/**
 * Hub key rules — the single place that decides what a valid hub key looks like.
 *
 * A hub key is `AGENTBRIDGE_<suffix>`, where `<suffix>` is 4..124 characters of
 * `[A-Za-z0-9_-]`. Nothing is hardcoded: the hub ships no key of its own. It validates
 * the key an external agent presents and binds it to that agent on first registration —
 * as a SHA-256 digest, so no plaintext secret is ever written to the database.
 */
object HubKeys {

    /** Every hub key starts with this prefix. */
    const val PREFIX = "AGENTBRIDGE_"

    private const val MIN_SUFFIX_LENGTH = 4
    private const val MAX_KEY_LENGTH = 128

    private val SUFFIX_REGEX = Regex("^[A-Za-z0-9_-]+$")

    /** Why a presented hub key was rejected. */
    enum class Rejection { MISSING, TOO_LONG, BAD_PREFIX, TOO_SHORT, BAD_CHARS }

    /** Returns `null` when [key] is a well-formed hub key, otherwise the rejection reason. */
    fun validate(key: String?): Rejection? {
        if (key.isNullOrBlank()) return Rejection.MISSING
        if (key.length > MAX_KEY_LENGTH) return Rejection.TOO_LONG
        if (!key.startsWith(PREFIX)) return Rejection.BAD_PREFIX
        val suffix = key.substring(PREFIX.length)
        if (suffix.length < MIN_SUFFIX_LENGTH) return Rejection.TOO_SHORT
        if (!SUFFIX_REGEX.matches(suffix)) return Rejection.BAD_CHARS
        return null
    }

    fun isValid(key: String?): Boolean = validate(key) == null

    /** Safe-for-display form: keeps the prefix and at most the last two characters. */
    fun masked(key: String): String {
        val suffix = if (key.startsWith(PREFIX)) key.substring(PREFIX.length) else key
        val tail = if (suffix.length <= 2) suffix else suffix.takeLast(2)
        return PREFIX + "***" + tail
    }

    /** Lowercase SHA-256 hex digest of [key] — what gets persisted at registration. */
    fun hash(key: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[(v shr 4) and 0xF]).append(HEX[v and 0xF])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"
}
