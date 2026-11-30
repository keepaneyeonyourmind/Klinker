package com.example.cementflow.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.example.cementflow.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface SessionStore {
    fun read(): String?
    fun write(token: String)
    fun clear()
}

internal class KeystoreSessionStore(context: Context, storageName: String = "account-session.v1") : SessionStore {
    // noBackupFilesDir is excluded from both cloud backup and device transfer.
    private val file = AtomicFile(File(context.noBackupFilesDir, storageName))
    private val keyAlias = "klinker.$storageName"
    private val origin = BuildConfig.DEMO_API_URL.toByteArray(Charsets.UTF_8)

    @Synchronized
    override fun read(): String? {
        val envelope = try {
            file.readFully()
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists()) throw e
            return null
        }
        return try {
            if (envelope.size <= IV_BYTES + TAG_BYTES) return discard()
            val key = keyStore().getKey(keyAlias, null) as? SecretKey ?: return discard()
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, envelope.copyOf(IV_BYTES)))
            cipher.updateAAD(origin)
            cipher.doFinal(envelope, IV_BYTES, envelope.size - IV_BYTES).toString(Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            discard() // Corrupt ciphertext or a different server origin after an update.
        } catch (_: KeyPermanentlyInvalidatedException) {
            keyStore().deleteEntry(keyAlias)
            discard()
        }
    }

    @Synchronized
    override fun write(token: String) {
        val key = keyStore().getKey(keyAlias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
                generateKey()
            }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == IV_BYTES)
        cipher.updateAAD(origin)
        val envelope = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try {
            output.write(envelope)
            output.fd.sync()
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
        // AtomicFile can log rather than throw on a failed rename.
        if (!file.readFully().contentEquals(envelope)) throw IOException("Could not commit session")
    }

    @Synchronized
    override fun clear() {
        file.delete()
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
            // If deletion fails, make any remaining ciphertext unusable.
            keyStore().deleteEntry(keyAlias)
        }
    }

    private fun discard(): String? {
        clear()
        return null
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
    }
}
