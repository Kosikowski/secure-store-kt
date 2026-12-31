package com.kosikowski.securestore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore

/**
 * A cipher that fails. Writes must throw [SecureStoreException.EncryptionException] and leave what was
 * stored before as it was; reads apply the [DecryptionFailurePolicy].
 */
@RunWith(AndroidJUnit4::class)
class EncryptionFailureInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val deviceProtectedContext: Context = context.createDeviceProtectedStorageContext()
    private val namespace = "encryption_failure_${System.nanoTime()}"
    private val encryptedNamesNamespace = "${namespace}_names"
    private val failure = GeneralSecurityException("cipher failed")

    @After
    fun tearDown() =
        runBlocking {
            SecureStorageImpl(context, config()).reset()
            SecureStorageImpl(context, encryptedNamesConfig()).reset()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.run {
                deleteEntry("secure_store_master_key_$namespace")
                deleteEntry("secure_store_master_key_$encryptedNamesNamespace")
            }
        }

    @Test
    fun putStringAndPutObject_whenEncryptionFails_throwEncryptionExceptionAndKeepTheStoredValue() =
        runBlocking {
            for (config in listOf(config(), encryptedNamesConfig())) {
                val working = SecureStorageImpl(context, config)
                working.putString(KEY, VALUE)
                val storage = storeWithFailingEncryption(config)

                assertEncryptionFailure { storage.putString(KEY, NEW_VALUE) }
                assertEncryptionFailure { storage.putString(OTHER_KEY, NEW_VALUE) }
                assertEncryptionFailure { storage.putString(OTHER_KEY, "") }
                assertEncryptionFailure { storage.putObject(OTHER_KEY, 42, Int.serializer()) }

                assertEquals(VALUE, storage.getString(KEY))
                assertFalse(storage.contains(OTHER_KEY))
                assertEquals(setOf(KEY), working.getAllKeys())
                assertEquals(VALUE, SecureStorageImpl(context, config).getString(KEY))
            }
        }

    @Test
    fun saveBlob_whenEncryptionFails_throwsEncryptionExceptionAndKeepsTheStoredBlob() =
        runBlocking {
            for (config in listOf(config(), encryptedNamesConfig())) {
                val working = SecureStorageImpl(context, config)
                working.saveBlob(BLOB, CONTENT)
                val storage = storeWithFailingEncryption(config)
                val payload = NEW_CONTENT.copyOf()

                assertEncryptionFailure { storage.saveBlob(BLOB, payload) }
                assertEncryptionFailure { storage.saveBlob(OTHER_BLOB, payload) }
                assertEncryptionFailure { storage.saveBlob(OTHER_BLOB, ByteArray(0)) }

                assertArrayEquals(NEW_CONTENT, payload)
                assertArrayEquals(CONTENT, storage.readBlob(BLOB))
                assertFalse(storage.blobExists(OTHER_BLOB))
                assertEquals(setOf(BLOB), working.getAllBlobNames())
                val partialFiles =
                    File(
                        deviceProtectedContext.filesDir,
                        "secure_blobs_${config.namespace}.partial",
                    ).list()
                assertTrue("a partial file was left behind", partialFiles.isNullOrEmpty())
            }
        }

    @Test
    fun putObject_whenSerializationFails_throwsSerializationExceptionBeforeEncrypting() =
        runBlocking {
            var encryptions = 0
            val storage =
                SecureStorageImpl(
                    context,
                    config(),
                    { AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(it) },
                    { cipher ->
                        object : Aead by cipher {
                            override fun encrypt(
                                plaintext: ByteArray?,
                                associatedData: ByteArray?,
                            ): ByteArray {
                                encryptions++
                                return cipher.encrypt(plaintext, associatedData)
                            }
                        }
                    },
                )

            try {
                storage.putObject(KEY, "value", FailingSerializer)
                fail("Expected SerializationException")
            } catch (_: SecureStoreException.SerializationException) {
            }

            assertEquals(0, encryptions)
            assertFalse(storage.contains(KEY))
            storage.putString(KEY, VALUE)
            assertEquals(1, encryptions)
        }

    @Test
    fun reads_whenDecryptionFails_followThePolicy() =
        runBlocking {
            SecureStorageImpl(context, config()).apply {
                putString(KEY, VALUE)
                saveBlob(BLOB, CONTENT)
            }
            val failingDecryption: (Aead) -> Aead = { cipher ->
                object : Aead by cipher {
                    override fun decrypt(
                        ciphertext: ByteArray?,
                        associatedData: ByteArray?,
                    ): ByteArray = throw failure
                }
            }
            val keystore: (String) -> Aead = { AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(it) }

            val throwing =
                SecureStorageImpl(context, config(DecryptionFailurePolicy.THROW_EXCEPTION), keystore, failingDecryption)
            for (read in listOf<suspend () -> Any?>({ throwing.getString(KEY) }, { throwing.readBlob(BLOB) })) {
                try {
                    read()
                    fail("Expected DecryptionException")
                } catch (e: SecureStoreException.DecryptionException) {
                    assertSame(failure, e.cause)
                }
            }

            val returningNull =
                SecureStorageImpl(context, config(DecryptionFailurePolicy.RETURN_NULL), keystore, failingDecryption)
            assertNull(returningNull.getString(KEY))
            assertNull(returningNull.readBlob(BLOB))
            assertTrue(returningNull.contains(KEY))
            assertTrue(returningNull.blobExists(BLOB))

            // Writes still work with a cipher that only fails to decrypt.
            returningNull.putString(OTHER_KEY, NEW_VALUE)
            assertEquals(NEW_VALUE, SecureStorageImpl(context, config()).getString(OTHER_KEY))
            assertEquals(VALUE, SecureStorageImpl(context, config()).getString(KEY))
        }

    private fun storeWithFailingEncryption(config: SecureStoreConfig) =
        SecureStorageImpl(
            context,
            config,
            { AndroidKeystoreKmsClient.getOrGenerateNewAeadKey(it) },
            { cipher ->
                object : Aead by cipher {
                    override fun encrypt(
                        plaintext: ByteArray?,
                        associatedData: ByteArray?,
                    ): ByteArray = throw failure
                }
            },
        )

    private suspend fun assertEncryptionFailure(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected EncryptionException")
        } catch (e: SecureStoreException.EncryptionException) {
            assertSame(failure, e.cause)
        }
    }

    private fun config(policy: DecryptionFailurePolicy = DecryptionFailurePolicy.THROW_EXCEPTION) =
        SecureStoreConfig.Builder()
            .namespace(namespace)
            .decryptionFailurePolicy(policy)
            .build()

    private fun encryptedNamesConfig() =
        SecureStoreConfig.Builder()
            .namespace(encryptedNamesNamespace)
            .encryptKeys(true)
            .encryptFileNames(true)
            .secureMemory(true)
            .decryptionFailurePolicy(DecryptionFailurePolicy.THROW_EXCEPTION)
            .build()

    private object FailingSerializer : KSerializer<String> {
        override val descriptor: SerialDescriptor = String.serializer().descriptor

        override fun serialize(
            encoder: Encoder,
            value: String,
        ): Unit = throw IllegalStateException("cannot serialize")

        override fun deserialize(decoder: Decoder): String = throw IllegalStateException("cannot deserialize")
    }

    private companion object {
        const val KEY = "token"
        const val OTHER_KEY = "other"
        const val VALUE = "secret-value"
        const val NEW_VALUE = "new-secret-value"
        const val BLOB = "certificate.bin"
        const val OTHER_BLOB = "other.bin"
        val CONTENT = byteArrayOf(1, 2, 3, 4, 5)
        val NEW_CONTENT = byteArrayOf(6, 7, 8)
    }
}
