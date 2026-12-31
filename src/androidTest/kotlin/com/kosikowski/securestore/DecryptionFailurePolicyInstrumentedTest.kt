package com.kosikowski.securestore

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

/**
 * What each [DecryptionFailurePolicy] does with a value that cannot be decrypted, and that none of them
 * deletes a value that decrypts but does not fit the serializer.
 */
@RunWith(AndroidJUnit4::class)
class DecryptionFailurePolicyInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val namespace = "decryption_policy_${System.nanoTime()}"
    private val values get() =
        context.createDeviceProtectedStorageContext().getSharedPreferences(
            "secure_storage_prefs_$namespace",
            Context.MODE_PRIVATE,
        )

    @After
    fun tearDown() =
        runBlocking {
            store(DecryptionFailurePolicy.RETURN_NULL).reset()
            KeyStore.getInstance(
                "AndroidKeyStore",
            ).apply { load(null) }.deleteEntry("secure_store_master_key_$namespace")
        }

    @Test
    fun objectThatDoesNotFitTheSerializer_isKeptUnderEveryPolicy() =
        runBlocking {
            val stored = OldCredentials(user = "anna")
            store(DecryptionFailurePolicy.RETURN_NULL).putObject(KEY, stored, OldCredentials.serializer())

            // What an app update does when it adds a required property to the stored class.
            assertNull(store(DecryptionFailurePolicy.RETURN_NULL).getObject(KEY, NewCredentials.serializer()))
            assertNull(
                store(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL).getObject(KEY, NewCredentials.serializer()),
            )
            try {
                store(DecryptionFailurePolicy.THROW_EXCEPTION).getObject(KEY, NewCredentials.serializer())
                fail("Expected SerializationException")
            } catch (_: SecureStoreException.SerializationException) {
            }

            assertEquals(
                stored,
                store(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL).getObject(KEY, OldCredentials.serializer()),
            )
        }

    @Test
    fun stringReadAsAnObject_isKeptUnderTheDeletePolicy() =
        runBlocking {
            val storage = store(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL)
            storage.putString(KEY, "not json")
            storage.putString(OTHER_KEY, "")

            assertNull(storage.getObject(KEY, OldCredentials.serializer()))
            assertNull(storage.getObject(OTHER_KEY, OldCredentials.serializer()))
            assertNull(storage.getObject(KEY, Int.serializer()))

            assertEquals("not json", storage.getString(KEY))
            assertEquals("", storage.getString(OTHER_KEY))
            assertEquals(setOf(KEY, OTHER_KEY), storage.getAllKeys())
        }

    @Test
    fun valueThatCannotBeDecrypted_returnNullPolicy_keepsIt() =
        runBlocking {
            val storage = store(DecryptionFailurePolicy.RETURN_NULL)
            storage.putString(KEY, VALUE)
            corruptValue(KEY)

            assertNull(storage.getString(KEY))
            assertNull(storage.getObject(KEY, OldCredentials.serializer()))

            assertTrue(storage.contains(KEY))
        }

    @Test
    fun valueThatCannotBeDecrypted_deletePolicy_removesOnlyThatValueFromDiskAtOnce() =
        runBlocking {
            val storage = store(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL)
            storage.putString(KEY, VALUE)
            storage.putString(OTHER_KEY, VALUE)
            storage.putString(THIRD_KEY, VALUE)
            corruptValue(KEY)
            corruptValue(THIRD_KEY)

            assertNull(storage.getString(KEY))
            assertNull(storage.getObject(THIRD_KEY, OldCredentials.serializer()))

            assertFalse(storage.contains(KEY))
            assertFalse(storage.contains(THIRD_KEY))
            assertEquals(VALUE, storage.getString(OTHER_KEY))
            // Committed, not queued: what is on disk already lacks the values.
            val onDisk =
                context.createDeviceProtectedStorageContext().dataDir.resolve(
                    "shared_prefs/secure_storage_prefs_$namespace.xml",
                ).readText()
            assertFalse(onDisk.contains("\"$KEY\""))
            assertFalse(onDisk.contains("\"$THIRD_KEY\""))
            assertTrue(onDisk.contains("\"$OTHER_KEY\""))
        }

    @Test
    fun valueThatCannotBeDecrypted_throwPolicy_throwsOneDecryptionException() =
        runBlocking {
            val storage = store(DecryptionFailurePolicy.THROW_EXCEPTION)
            storage.putString(KEY, VALUE)
            corruptValue(KEY)

            for (read in listOf<suspend () -> Any?>({
                storage.getString(KEY)
            }, { storage.getObject(KEY, OldCredentials.serializer()) })) {
                try {
                    read()
                    fail("Expected DecryptionException")
                } catch (e: SecureStoreException.DecryptionException) {
                    assertFalse("the failure is wrapped twice", e.cause is SecureStoreException)
                }
            }
            assertTrue(storage.contains(KEY))
        }

    @Test
    fun valueThatIsNotBase64_isADecryptionFailure() =
        runBlocking {
            val storage = store(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL)
            storage.putString(KEY, VALUE)
            values.edit().putString(KEY, "!!! not base64 !!!").commit()

            assertNull(storage.getString(KEY))
            assertFalse(storage.contains(KEY))
        }

    private fun corruptValue(key: String) {
        val ciphertext = Base64.decode(values.getString(key, null), Base64.DEFAULT)
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 1).toByte()
        assertTrue(values.edit().putString(key, Base64.encodeToString(ciphertext, Base64.DEFAULT)).commit())
    }

    private fun store(policy: DecryptionFailurePolicy) =
        SecureStorageImpl(
            context,
            SecureStoreConfig.Builder()
                .namespace(namespace)
                .decryptionFailurePolicy(policy)
                .build(),
        )

    @Serializable
    private data class OldCredentials(val user: String)

    @Serializable
    private data class NewCredentials(val user: String, val pin: Int)

    private companion object {
        const val KEY = "token"
        const val OTHER_KEY = "other"
        const val THIRD_KEY = "third"
        const val VALUE = "secret-value"
    }
}
