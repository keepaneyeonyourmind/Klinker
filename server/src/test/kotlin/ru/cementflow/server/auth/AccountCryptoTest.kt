package ru.cementflow.server.auth

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.security.GeneralSecurityException
import java.util.Base64

class AccountCryptoTest {
    private val key = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    private val crypto = AccountCrypto(key)

    @Test
    fun `secrets use fresh nonces and cannot move across accounts`() {
        val secret = ByteArray(20) { (it + 42).toByte() }
        val sealed = crypto.seal(42, secret)
        assertNotEquals(sealed, crypto.seal(42, secret))
        assertArrayEquals(secret, crypto.open(42, sealed))
        assertThrows(GeneralSecurityException::class.java) { crypto.open(43, sealed) }
    }

    @Test
    fun `a modified ciphertext fails authentication`() {
        val sealed = Base64.getDecoder().decode(crypto.seal(42, ByteArray(20)))
        sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) {
            crypto.open(42, Base64.getEncoder().encodeToString(sealed))
        }
    }

    @Test
    fun `a missing or short deployment key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { AccountCrypto("") }
        assertThrows(IllegalArgumentException::class.java) { AccountCrypto("AQID") }
    }
}
