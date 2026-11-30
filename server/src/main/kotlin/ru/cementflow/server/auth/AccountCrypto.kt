package ru.cementflow.server.auth

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Component
internal class AccountCrypto(@Value("\${CEMENTFLOW_AUTH_KEY}") encodedKey: String) {
    private val random = SecureRandom()
    private val key = SecretKeySpec(Base64.getDecoder().decode(encodedKey).also {
        require(it.size == 32) { "CEMENTFLOW_AUTH_KEY must encode 32 bytes" }
    }, "AES")

    fun seal(accountId: Long, secret: ByteArray): String {
        val nonce = random.generateNonce()
        val cipher = cipher(Cipher.ENCRYPT_MODE, accountId, nonce)
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(secret))
    }

    fun open(accountId: Long, sealed: String): ByteArray {
        val packed = Base64.getDecoder().decode(sealed)
        require(packed.size >= 28) { "Invalid encrypted TOTP secret" }
        val nonce = packed.copyOfRange(0, 12)
        return cipher(Cipher.DECRYPT_MODE, accountId, nonce).doFinal(packed, 12, packed.size - 12)
    }

    fun randomToken(bytes: Int): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(bytes).also(random::nextBytes))

    private fun cipher(mode: Int, accountId: Long, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce))
            updateAAD("klinker:totp:v1:$accountId".toByteArray(Charsets.UTF_8))
        }

    private fun SecureRandom.generateNonce(): ByteArray = ByteArray(12).also(::nextBytes)
}

internal fun credentialHash(value: String): String = HexFormat.of().formatHex(
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
)
