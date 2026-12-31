package com.kosikowski.securestore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.crypto.tink.Aead
import com.google.crypto.tink.DeterministicAead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.AeadKeyTemplates
import com.google.crypto.tink.daead.DeterministicAeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.integration.android.AndroidKeystoreKmsClient
import com.google.crypto.tink.subtle.Hex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Tink stores a keyset in cleartext when the Keystore fails while the keyset is created. The store
 * must not keep working with such a keyset: it encrypts it with the master key when it opens.
 */
@RunWith(AndroidJUnit4::class)
class KeysetProtectionInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val namespace = "keyset_protection_${System.nanoTime()}"
    private val masterKeyAlias = "secure_store_master_key_$namespace"
    private val resets = mutableListOf<Throwable>()

    @After
    fun tearDown() =
        runBlocking {
            for (mode in StorageMode.values()) {
                SecureStorageImpl(context, config(mode)).reset()
            }
            keyStore().deleteEntry(masterKeyAlias)
        }

    @Test
    fun cleartextKeysetsWithoutAMasterKey_areEncryptedOnOpenAndTheirDataStaysReadable() =
        runBlocking {
            for (mode in StorageMode.values()) {
                keyStore().deleteEntry(masterKeyAlias)
                val fileAead = createCleartextKeyset(mode, FILE_KEYSET)
                createCleartextKeyset(mode, PREFS_KEYSET)
                assertTrue(isCleartext(mode, FILE_KEYSET))
                assertTrue(isCleartext(mode, PREFS_KEYSET))
                // A blob as the store wrote it while its keysets were in cleartext.
                File(mode.storage().filesDir, "secure_blobs_$namespace").apply { mkdirs() }
                    .resolve(BLOB).writeBytes(fileAead.encrypt(CONTENT, BLOB.toByteArray()))

                val storage = SecureStorageImpl(context, config(mode))
                assertArrayEquals("$mode", CONTENT, storage.readBlob(BLOB))
                storage.putString(KEY, VALUE)

                assertTrue("$mode: no master key was created", keyStore().containsAlias(masterKeyAlias))
                for (keyset in listOf(FILE_KEYSET, PREFS_KEYSET)) {
                    assertFalse("$mode: $keyset is still in cleartext", isCleartext(mode, keyset))
                    assertTrue(
                        "$mode: $keyset is not encrypted with the master key",
                        isEncryptedWithMasterKey(mode, keyset),
                    )
                }
                val reopened = SecureStorageImpl(context, config(mode))
                assertArrayEquals("$mode", CONTENT, reopened.readBlob(BLOB))
                assertEquals("$mode", VALUE, reopened.getString(KEY))
                assertTrue("protecting a keyset must not count as losing it", resets.isEmpty())
            }
        }

    @Test
    fun oneCleartextKeysetNextToAMasterKey_isEncryptedOnOpen() =
        runBlocking {
            // What a Keystore failure between the creation of the two keysets leaves behind.
            SecureStorageImpl(context, config()).apply {
                putString(KEY, VALUE)
                saveBlob(BLOB, CONTENT)
            }
            val fileKeysetBefore = storedKeyset(StorageMode.DEVICE_PROTECTED, FILE_KEYSET)
            storeInCleartext(PREFS_KEYSET)
            assertTrue(isCleartext(StorageMode.DEVICE_PROTECTED, PREFS_KEYSET))

            val storage = SecureStorageImpl(context, config())

            assertEquals(VALUE, storage.getString(KEY))
            assertArrayEquals(CONTENT, storage.readBlob(BLOB))
            assertFalse(isCleartext(StorageMode.DEVICE_PROTECTED, PREFS_KEYSET))
            assertTrue(isEncryptedWithMasterKey(StorageMode.DEVICE_PROTECTED, PREFS_KEYSET))
            assertEquals(
                "a keyset that was encrypted is not rewritten",
                fileKeysetBefore,
                storedKeyset(StorageMode.DEVICE_PROTECTED, FILE_KEYSET),
            )
            assertTrue(resets.isEmpty())
        }

    @Test
    fun cleartextNameKeyset_isEncryptedOnOpenAndNamesStayFindable() =
        runBlocking {
            val encryptedNames =
                config().toBuilder().namespace(
                    "${namespace}_names",
                ).encryptKeys(true).encryptFileNames(true).build()
            try {
                SecureStorageImpl(context, encryptedNames).apply {
                    putString(KEY, VALUE)
                    saveBlob(BLOB, CONTENT)
                }
                val names =
                    Keyset(
                        "secure_storage_names_key_${namespace}_names",
                        "secure_storage_names_keyset_pref_${namespace}_names",
                    )
                storeInCleartext(names, "${masterKeyAlias}_names")
                assertTrue(isCleartext(StorageMode.DEVICE_PROTECTED, names))

                val storage = SecureStorageImpl(context, encryptedNames)

                assertEquals(VALUE, storage.getString(KEY))
                assertArrayEquals(CONTENT, storage.readBlob(BLOB))
                assertEquals(setOf(KEY), storage.getAllKeys())
                assertEquals(setOf(BLOB), storage.getAllBlobNames())
                assertFalse(isCleartext(StorageMode.DEVICE_PROTECTED, names))
            } finally {
                SecureStorageImpl(context, encryptedNames).reset()
                keyStore().deleteEntry("${masterKeyAlias}_names")
            }
        }

    @Test
    fun keysetsCreatedByTheStore_areEncryptedAndNotRewrittenOnLaterOpens() =
        runBlocking {
            SecureStorageImpl(context, config()).putString(KEY, VALUE)
            val keysets = listOf(FILE_KEYSET, PREFS_KEYSET)
            val stored = keysets.map { storedKeyset(StorageMode.DEVICE_PROTECTED, it) }
            keysets.forEach {
                assertFalse(isCleartext(StorageMode.DEVICE_PROTECTED, it))
                assertTrue(isEncryptedWithMasterKey(StorageMode.DEVICE_PROTECTED, it))
            }

            assertEquals(VALUE, SecureStorageImpl(context, config()).getString(KEY))

            assertEquals(stored, keysets.map { storedKeyset(StorageMode.DEVICE_PROTECTED, it) })
        }

    @Test
    fun rotatedKeysets_stayEncrypted() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            storage.putString(KEY, VALUE)

            storage.rotateKeys()
            storage.putString(KEY, VALUE)

            for (keyset in listOf(FILE_KEYSET, PREFS_KEYSET)) {
                assertFalse(isCleartext(StorageMode.DEVICE_PROTECTED, keyset))
                assertTrue(isEncryptedWithMasterKey(StorageMode.DEVICE_PROTECTED, keyset))
            }
        }

    private class Keyset(val file: String, val key: String)

    private val FILE_KEYSET get() =
        Keyset(
            "secure_storage_tink_key_$namespace",
            "secure_storage_tink_keyset_pref_$namespace",
        )
    private val PREFS_KEYSET get() =
        Keyset(
            "secure_storage_prefs_key_$namespace",
            "secure_storage_prefs_keyset_pref_$namespace",
        )

    private fun StorageMode.storage(): Context =
        when (this) {
            StorageMode.DEVICE_PROTECTED -> context.createDeviceProtectedStorageContext()
            StorageMode.CREDENTIAL_PROTECTED -> context
        }

    /** Without a master key URI Tink writes the keyset in cleartext, as it does when the Keystore fails. */
    private fun createCleartextKeyset(
        mode: StorageMode,
        keyset: Keyset,
    ): Aead {
        AeadConfig.register()
        return AndroidKeysetManager.Builder()
            .withSharedPref(KeysetStorageContext(mode.storage()), keyset.key, keyset.file)
            .withKeyTemplate(AeadKeyTemplates.AES256_GCM)
            .build()
            .keysetHandle
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    /** Replaces a keyset the store encrypted with the same keyset in cleartext. */
    private fun storeInCleartext(
        keyset: Keyset,
        alias: String = masterKeyAlias,
    ) {
        val handle: KeysetHandle =
            TinkProtoKeysetFormat.parseEncryptedKeyset(
                Hex.decode(storedKeyset(StorageMode.DEVICE_PROTECTED, keyset)),
                masterKey(alias),
                ByteArray(0),
                RegistryConfiguration.get(),
            )
        val cleartext =
            TinkProtoKeysetFormat.serializeKeyset(
                handle,
                InsecureSecretKeyAccess.get(),
                RegistryConfiguration.get(),
            )
        assertTrue(
            StorageMode.DEVICE_PROTECTED.storage().getSharedPreferences(keyset.file, Context.MODE_PRIVATE)
                .edit().putString(keyset.key, Hex.encode(cleartext)).commit(),
        )
    }

    private fun storedKeyset(
        mode: StorageMode,
        keyset: Keyset,
    ): String = mode.storage().getSharedPreferences(keyset.file, Context.MODE_PRIVATE).getString(keyset.key, null)!!

    /**
     * Whether the stored keyset can be used without the master key. Parsing alone does not tell: the
     * bytes of an encrypted keyset now and then parse as a keyset, whose "keys" are then unusable.
     */
    private fun isCleartext(
        mode: StorageMode,
        keyset: Keyset,
    ): Boolean {
        AeadConfig.register()
        DeterministicAeadConfig.register()
        val handle =
            runCatching {
                TinkProtoKeysetFormat.parseKeyset(
                    Hex.decode(storedKeyset(mode, keyset)),
                    InsecureSecretKeyAccess.get(),
                    RegistryConfiguration.get(),
                )
            }
                .getOrNull() ?: return false
        return listOf(Aead::class.java, DeterministicAead::class.java).any {
            runCatching { handle.getPrimitive(RegistryConfiguration.get(), it) }.isSuccess
        }
    }

    private fun isEncryptedWithMasterKey(
        mode: StorageMode,
        keyset: Keyset,
    ): Boolean =
        runCatching {
            TinkProtoKeysetFormat.parseEncryptedKeyset(
                Hex.decode(storedKeyset(mode, keyset)),
                masterKey(),
                ByteArray(0),
                RegistryConfiguration.get(),
            )
        }.isSuccess

    private fun masterKey(alias: String = masterKeyAlias): Aead =
        AndroidKeystoreKmsClient().getAead(
            "android-keystore://$alias",
        )

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun config(mode: StorageMode = StorageMode.DEVICE_PROTECTED) =
        SecureStoreConfig.Builder()
            .storageMode(mode)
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
