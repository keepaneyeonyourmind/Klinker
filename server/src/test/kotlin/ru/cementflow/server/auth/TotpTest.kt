package ru.cementflow.server.auth

import java.time.Instant
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TotpTest {
    private val secret = "12345678901234567890".toByteArray(Charsets.US_ASCII)

    @Test
    fun `generates independent 20-byte secrets`() {
        val first = Totp.generateSecret()
        val second = Totp.generateSecret()
        assertEquals(20, first.size)
        assertEquals(20, second.size)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `matches RFC 6238 SHA1 vectors truncated to six digits`() {
        val vectors = listOf(
            59L to "287082",
            1111111109L to "081804",
            1111111111L to "050471",
            1234567890L to "005924",
            2000000000L to "279037",
            20000000000L to "353130",
        )
        for ((seconds, code) in vectors) {
            assertEquals(seconds / 30, Totp.matchingStep(secret, code, Instant.ofEpochSecond(seconds), -1), "time=$seconds")
        }
    }

    @Test
    fun `accepts adjacent steps but not steps beyond clock window`() {
        val now = Instant.ofEpochSecond(60) // step 2
        assertEquals(1L, Totp.matchingStep(secret, "287082", now, -1))
        assertEquals(2L, Totp.matchingStep(secret, "359152", now, -1))
        assertEquals(3L, Totp.matchingStep(secret, "969429", now, -1))
        assertNull(Totp.matchingStep(secret, "755224", now, -1))
        assertNull(Totp.matchingStep(secret, "287082", Instant.ofEpochSecond(90), -1))
    }

    @Test
    fun `rejects replay and steps older than last accepted`() {
        val now = Instant.ofEpochSecond(60)
        assertNull(Totp.matchingStep(secret, "359152", now, 2))
        assertNull(Totp.matchingStep(secret, "287082", now, 2))
        assertEquals(3L, Totp.matchingStep(secret, "969429", now, 2))
    }

    @Test
    fun `rejects malformed and non ASCII codes`() {
        for (code in listOf("", "28708", "0287082", " 287082", "287082\n", "２８７０８２", "٢٨٧٠٨٢", "28708a")) {
            assertNull(Totp.matchingStep(secret, code, Instant.ofEpochSecond(59), -1), code)
        }
    }

    @Test
    fun `encodes URI label and unpadded base32 secret`() {
        assertEquals(
            "otpauth://totp/Klinker%3A%D1%8F%2Btest%40example.com?secret=MZXW6&issuer=Klinker&algorithm=SHA1&digits=6&period=30",
            Totp.setupUri("я+test@example.com", "foo".toByteArray(Charsets.US_ASCII)),
        )
        assertTrue(Totp.setupUri("a b@example.com", secret).contains("a%20b%40example.com"))
    }

    @Test
    fun `does not accept negative time steps`() {
        assertNull(Totp.matchingStep(secret, "755224", Instant.ofEpochSecond(-31), -2))
        assertEquals(0L, Totp.matchingStep(secret, "755224", Instant.EPOCH, -1))
    }
}
