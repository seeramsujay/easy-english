package com.easyenglish.app.feature.call

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Short Authentication String. WebRTC audio is already end-to-end encrypted (DTLS-SRTP); the SAS
 * is derived from both sides' DTLS certificate fingerprints, so if a signaling server ever swapped
 * keys to listen in, the two phones would show different codes.
 */
data class SasCode(val digits: String, val emojis: List<String>) {
    val emojiString: String get() = emojis.joinToString(" ")
}

object Sas {
    val EMOJIS = listOf("🐱", "🚀", "🌟", "🍎", "🎸", "🐬", "🍕", "🎯", "💎", "🌈", "⚽", "🌸", "⚡", "🔔", "🍦", "🏆")
    private val FINGERPRINT = Regex("""a=fingerprint:sha-256 ([0-9A-Fa-f:]+)""")

    fun fingerprint(sdp: String): ByteArray? =
        FINGERPRINT.find(sdp)?.groupValues?.get(1)?.split(':')?.map { it.toInt(16).toByte() }?.toByteArray()

    /** Order-independent: both peers get the same result. Same algorithm as the browser tester. */
    fun derive(a: ByteArray, b: ByteArray): SasCode {
        val (first, second) = if (compare(a, b) <= 0) a to b else b to a
        val h = MessageDigest.getInstance("SHA-256").digest(first + second).map { it.toInt() and 0xFF }
        val digits = (((h[0] shl 8) or h[1]) % 9000) + 1000
        return SasCode(digits.toString(), (2..5).map { EMOJIS[h[it] % EMOJIS.size] })
    }

    fun fromSdp(localSdp: String, remoteSdp: String): SasCode? {
        val a = fingerprint(localSdp) ?: return null
        val b = fingerprint(remoteSdp) ?: return null
        return derive(a, b)
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}

object RoomCode {
    /** No 0/O or 1/I/L, so codes are easy to read aloud and type. Matches the signaling server. */
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LENGTH = 6
    private val random = SecureRandom()

    fun generate(): String = (1..LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    /** Uppercases and strips anything that can't be in a code, e.g. "k7q-4px " → "K7Q4PX". */
    fun normalize(input: String): String = input.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(12)

    fun isValid(code: String): Boolean = code.length in 4..12 && code.all { it in 'A'..'Z' || it in '0'..'9' }
}
