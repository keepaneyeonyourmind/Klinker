package ru.cementflow.server.auth

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object Totp {
    private val random = SecureRandom()
    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val HEX = "0123456789ABCDEF"

    fun generateSecret(): ByteArray = ByteArray(20).also(random::nextBytes)

    fun setupUri(email: String, secret: ByteArray): String =
        "otpauth://totp/${percentEncode("Klinker:$email")}" +
            "?secret=${base32(secret)}&issuer=Klinker&algorithm=SHA1&digits=6&period=30"

    fun matchingStep(secret: ByteArray, code: String, now: Instant, lastAcceptedStep: Long): Long? {
        if (code.length != 6 || code.any { it !in '0'..'9' }) return null
        val current = Math.floorDiv(now.epochSecond, 30L)
        val provided = code.toByteArray(StandardCharsets.US_ASCII)
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
        var matched: Long? = null
        for (step in (current - 1)..(current + 1)) {
            if (step < 0) continue
            val hash = mac.doFinal(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(step).array())
            val offset = hash.last().toInt() and 0x0f
            val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff)
            val expected = (binary % 1_000_000).toString().padStart(6, '0')
                .toByteArray(StandardCharsets.US_ASCII)
            if (MessageDigest.isEqual(expected, provided) && step > lastAcceptedStep) matched = step
        }
        return matched
    }

    private fun base32(bytes: ByteArray): String {
        val result = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                result.append(BASE32[(buffer ushr bits) and 31])
            }
        }
        if (bits > 0) result.append(BASE32[(buffer shl (5 - bits)) and 31])
        return result.toString()
    }

    private fun percentEncode(value: String): String = buildString {
        for (byte in value.toByteArray(StandardCharsets.UTF_8)) {
            val b = byte.toInt() and 0xff
            if (b in 'A'.code..'Z'.code || b in 'a'.code..'z'.code ||
                b in '0'.code..'9'.code || b == '-'.code || b == '.'.code ||
                b == '_'.code || b == '~'.code
            ) {
                append(b.toChar())
            } else {
                append('%')
                append(HEX[b ushr 4])
                append(HEX[b and 15])
            }
        }
    }
}
