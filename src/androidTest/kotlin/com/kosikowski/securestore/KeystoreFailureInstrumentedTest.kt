package com.kosikowski.securestore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AeadKeyTemplates
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException

/**
 * A Keystore that fails when the store asks it for the master key. The store must refuse to work
 * rather than use keysets it cannot protect, and must never take the failure for a lost keyset: it
 * keeps the keysets and the data, and works again once the Keystore does.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreFailureInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val deviceProtectedContext: Context = context.createDeviceProtectedStorageContext()
    private val namespace = "keystore_failure_${System.nanoTime()}"
    private val masterKeyAlias = "secure_store_master_key_$namespace"
    private val resets = mutableListOf<Throwable>()
    private val keysetFiles = listOf("secure_storage_tink_key_$namespace", "secure_storage_prefs_key_$namespace")

    @After
    fun tearDown() =
        runBlocking {
            SecureStorageImpl(context, config()).reset()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(masterKeyAlias)
        }

    @Test
    fun keystoreFailingForCleartextKeysets_everyOperationFailsAndNothingIsLost() =
        runBlocking {
            // What Tink leaves behind when the Keystore failed while the keysets were created.
            val fileAead = createCleartextKeyset("secure_storage_tink_keyset_pref_$namespace", keysetFiles[0])
            createCleartextKeyset("secure_storage_prefs_keyset_pref_$namespace", keysetFiles[1])
            val blob = File(deviceProtectedContext.filesDir, "secure_blobs_$namespace").apply { mkdirs() }.resolve(BLOB)
            blob.writeBytes(fileAead.encrypt(CONTENT, BLOB.toByteArray()))
            val keysetsBefore = storedKeysets()

            for (failure in listOf(
                GeneralSecurityException("Keystore unavailable"),
                ProviderException("Keystore crashed"),
            )) {
                val storage = SecureStorageImpl(context, config(), masterKeyProvider = { throw failure })

                for (operation in operationsOf(storage)) {
                    try {
                        operation()
                        fail("Expected InitializationException")
                    } catch (e: SecureStoreException.InitializationException) {
                        assertEquals(failure, e.cause)
                    }
                }
            }

            assertEquals("the keysets were changed", keysetsBefore, storedKeysets())
            assertTrue("the data was deleted", blob.exists())
            assertTrue("a Keystore failure was taken for a lost keyset", resets.isEmpty())

            // Once the Keystore works, the keysets get protected and the data is still there.
            val recovered = SecureStorageImpl(context, config())
            assertArrayEquals(CONTENT, recovered.readBlob(BLOB))
            assertNotEquals(keysetsBefore, storedKeysets())
            assertTrue(resets.isEmpty())
        }

    @Test
    fun keystoreFailingAfterTheKeysetsWereCreated_theSameInstanceWorksOnceItRecovers() =
        runBlocking {
            var keystoreWorks = false
            val real = SecureStorageImpl(context, config())
            val storage =
                SecureStorageImpl(
                    context,
                    config(),
                    masterKeyProvider = { uri ->
                        if (!keystoreWorks) throw GeneralSecurityException("Keystore unavailable")
                        AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(uri)
                    },
                )

            repeat(2) {
                try {
                    storage.putString(KEY, VALUE)
                    fail("Expected InitializationException")
                } catch (_: SecureStoreException.InitializationException) {
                }
            }
            assertFalse(
                "a value was stored without the keysets being checked",
                valuesFile().exists() && valuesFile().readText().contains(KEY),
            )

            keystoreWorks = true
            storage.putString(KEY, VALUE)

            assertEquals(VALUE, storage.getString(KEY))
            assertEquals(VALUE, real.getString(KEY))
            assertTrue(resets.isEmpty())
        }

    @Test
    fun masterKeyThatDoesNotDecryptTheKeysets_failsWithoutReplacingThem() =
        runBlocking {
            SecureStorageImpl(context, config()).apply {
                putString(KEY, VALUE)
                saveBlob(BLOB, CONTENT)
            }
            val keysetsBefore = storedKeysets()
            AeadConfig.register()
            val anotherKey =
                KeysetHandle.generateNew(
                    PredefinedAeadParameters.AES256_GCM,
                    RegistryConfiguration.get(),
                ).getPrimitive(RegistryConfiguration.get(), Aead::class.java)

            // An encrypted keyset the master key fails to decrypt is not a cleartext keyset: it must not be rewritten.
            val storage = SecureStorageImpl(context, config(), masterKeyProvider = { anotherKey })
            for (operation in operationsOf(storage)) {
                try {
                    operation()
                    fail("Expected InitializationException")
                } catch (_: SecureStoreException.InitializationException) {
                }
            }

            assertEquals("a keyset was replaced", keysetsBefore, storedKeysets())
            assertTrue(resets.isEmpty())
            val working = SecureStorageImpl(context, config())
            assertEquals(VALUE, working.getString(KEY))
            assertArrayEquals(CONTENT, working.readBlob(BLOB))
        }

    @Test
    fun keystoreFailingWhileTheMasterKeyIsCheckedForHardware_throwsKeystoreExceptionAndWritesNothing() =
        runBlocking {
            val failure = GeneralSecurityException("Keystore unavailable")
            val hardwareRequired = config().toBuilder().keyProtection(KeyProtection.HARDWARE_REQUIRED).build()
            val storage = SecureStorageImpl(context, hardwareRequired, masterKeyProvider = { throw failure })

            repeat(2) {
                try {
                    storage.putString(KEY, VALUE)
                    fail("Expected KeystoreException")
                } catch (e: SecureStoreException.KeystoreException) {
                    assertEquals(failure, e.cause)
                }
            }

            keysetFiles.forEach { assertFalse("$it was created", keysetFile(it).exists()) }
            assertFalse(valuesFile().exists())
            assertTrue(resets.isEmpty())
        }

    private fun operationsOf(storage: SecureStorage): List<suspend () -> Any?> =
        listOf(
            { storage.getString(KEY) },
            { storage.putString(KEY, VALUE) },
            { storage.contains(KEY) },
            { storage.removeString(KEY) },
            { storage.getAllKeys() },
            { storage.readBlob(BLOB) },
            { storage.saveBlob(BLOB, CONTENT) },
            { storage.blobExists(BLOB) },
            { storage.deleteBlob(BLOB) },
            { storage.getAllBlobNames() },
            { storage.clearAll() },
            { storage.rotateKeys() },
        )

    /** Without a master key URI Tink writes the keyset in cleartext, as it does when the Keystore fails. */
    private fun createCleartextKeyset(
        keysetKey: String,
        keysetFile: String,
    ): Aead {
        AeadConfig.register()
        return AndroidKeysetManager.Builder()
            .withSharedPref(KeysetStorageContext(deviceProtectedContext), keysetKey, keysetFile)
            .withKeyTemplate(AeadKeyTemplates.AES256_GCM)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private fun storedKeysets(): List<Map<String, *>> =
        keysetFiles.map { deviceProtectedContext.getSharedPreferences(it, Context.MODE_PRIVATE).all.toMap() }

    private fun keysetFile(name: String) = File(deviceProtectedContext.dataDir, "shared_prefs/$name.xml")

    private fun valuesFile() = File(deviceProtectedContext.dataDir, "shared_prefs/secure_storage_prefs_$namespace.xml")

    private fun config() =
        SecureStoreConfig.Builder()
            .namespace(namespace)
            .decryptionFailurePolicy(DecryptionFailurePolicy.THROW_EXCEPTION)
            .onKeysetReset { resets += it }
            .build()

    private companion object {
        const val KEY = "token"
        const val VALUE = "secret-value"
        const val BLOB = "certificate.bin"
        val CONTENT = byteArrayOf(1, 2, 3, 4, 5)
    }
}
