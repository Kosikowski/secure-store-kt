package com.kosikowski.securestore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Operations that cannot write their shared preferences fail with the documented [SecureStoreException],
 * not with whatever the layer below threw.
 */
@RunWith(AndroidJUnit4::class)
class WriteFailuresInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val namespace = "write_failures_${System.nanoTime()}"
    private val sharedPreferencesDirectory = File(context.createDeviceProtectedStorageContext().dataDir, "shared_prefs")
    private val config =
        SecureStoreConfig.Builder()
            .namespace(namespace)
            .decryptionFailurePolicy(DecryptionFailurePolicy.THROW_EXCEPTION)
            .build()

    @After
    fun tearDown() =
        runBlocking {
            sharedPreferencesDirectory.setWritable(true, true)
            SecureStorageImpl(context, config).reset()
            KeyStore.getInstance(
                "AndroidKeyStore",
            ).apply { load(null) }.deleteEntry("secure_store_master_key_$namespace")
        }

    @Test
    fun rotateKeys_whenAKeysetCannotBeSaved_throwsKeystoreExceptionAndTheStoreKeepsWorking() =
        runBlocking {
            val storage = SecureStorageImpl(context, config)
            storage.putString(KEY, VALUE)

            withReadOnlySharedPreferences {
                try {
                    storage.rotateKeys()
                    fail("Expected KeystoreException")
                } catch (_: SecureStoreException.KeystoreException) {
                }
            }

            assertEquals(VALUE, storage.getString(KEY))
            storage.rotateKeys()
            storage.putString(KEY, NEW_VALUE)
            assertEquals(NEW_VALUE, SecureStorageImpl(context, config).getString(KEY))
        }

    @Test
    fun writes_whenThePreferencesCannotBeSaved_throwStorageException() =
        runBlocking {
            val storage = SecureStorageImpl(context, config)
            storage.putString(KEY, VALUE)

            withReadOnlySharedPreferences {
                assertStorageFailure { storage.putString(KEY, NEW_VALUE) }
                assertStorageFailure { storage.putObject(KEY, NEW_VALUE, kotlinx.serialization.serializer<String>()) }
                assertStorageFailure { storage.removeString(KEY) }
                assertStorageFailure { storage.clearAll() }
            }

            storage.putString(KEY, NEW_VALUE)
            assertEquals(NEW_VALUE, storage.getString(KEY))
        }

    /** Replacing a preferences file needs to create files next to it, which a read-only directory refuses. */
    private inline fun withReadOnlySharedPreferences(block: () -> Unit) {
        assertTrue(sharedPreferencesDirectory.setWritable(false, false))
        try {
            // createNewFile returns false or throws for a read-only directory, depending on the Android version.
            val created =
                runCatching {
                    File(
                        sharedPreferencesDirectory,
                        "probe_$namespace",
                    ).createNewFile()
                }.getOrDefault(false)
            assertFalse("the directory must not be writable for this test", created)
            block()
        } finally {
            sharedPreferencesDirectory.setWritable(true, true)
        }
    }

    private suspend fun assertStorageFailure(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected StorageException")
        } catch (_: SecureStoreException.StorageException) {
        }
    }

    private companion object {
        const val KEY = "token"
        const val VALUE = "secret-value"
        const val NEW_VALUE = "new-secret-value"
    }
}
