package com.example.cementflow.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreSessionStoreTest {
    @Test fun ciphertextSurvivesStoreRecreationAndCanBeCleared() {
        // Instrumentation runs in the target process: use a separate file and key alias.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageName = "account-session-instrumentation.v1"
        val store = KeystoreSessionStore(context, storageName)
        val token = "test-only-full-session-token"
        try {
            store.write(token)
            val file = File(context.noBackupFilesDir, storageName)
            assertFalse(file.readBytes().toString(Charsets.UTF_8).contains(token))
            assertEquals(token, KeystoreSessionStore(context, storageName).read())
            KeystoreSessionStore(context, storageName).clear()
            assertNull(store.read())
        } finally {
            store.clear()
        }
    }
}
