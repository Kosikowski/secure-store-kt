package com.kosikowski.securestore.r8consumer

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.kosikowski.securestore.DecryptionFailurePolicy
import com.kosikowski.securestore.EncryptionAlgorithm
import com.kosikowski.securestore.SecureStorage
import com.kosikowski.securestore.SecureStorageImpl
import com.kosikowski.securestore.SecureStoreConfig
import com.kosikowski.securestore.SecureStoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Uses the library the way an app does, from an APK shrunk by R8, and logs one line with the tag
 * [TAG]: "RESULT PASS", or "RESULT FAIL" followed by the failure. scripts/r8-consumer-check.sh
 * starts this activity and reads that line.
 *
 * Every path that could depend on a class or member R8 removed or renamed is used: Tink's keyset
 * (de)serialization, which reads Protobuf fields by reflection, for all encryption algorithms and the
 * deterministic name cipher; keysets read back from storage by a second instance; kotlinx.serialization
 * of an app class; and the library's exception and configuration types.
 */
class SelfCheckActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Once per process: Android may create the activity again (a configuration change is enough), and
        // two checks running at once would reset the stores under each other.
        if (!started.compareAndSet(false, true)) return
        val context = applicationContext
        thread(name = "securestore-r8-check") {
            val result =
                try {
                    runBlocking { check(context) }
                    "RESULT PASS"
                } catch (e: Throwable) {
                    "RESULT FAIL\n${Log.getStackTraceString(e)}"
                }
            Log.i(TAG, result)
        }
    }

    private suspend fun check(context: Context) {
        for (algorithm in EncryptionAlgorithm.values()) {
            val plain = config("r8_${algorithm.ordinal}", algorithm, encryptNames = false)
            val encryptedNames = config("r8_names_${algorithm.ordinal}", algorithm, encryptNames = true)
            for (config in listOf(plain, encryptedNames)) {
                val storage = SecureStorageImpl(context, config)
                storage.reset()
                try {
                    checkStore(context, storage, config)
                } catch (e: Throwable) {
                    throw IllegalStateException(
                        "Failed with ${algorithm.name}, encrypted names: ${config.encryptKeys}",
                        e,
                    )
                } finally {
                    storage.reset()
                }
            }
        }
    }

    private suspend fun checkStore(
        context: Context,
        storage: SecureStorage,
        config: SecureStoreConfig,
    ) {
        val credentials = Credentials(user = "anna", pin = 1234, roles = listOf("admin", "user"))
        val blob = ByteArray(4096) { it.toByte() }

        storage.putString(KEY, VALUE)
        storage.putObject(OBJECT_KEY, credentials, Credentials.serializer())
        storage.saveBlob(BLOB, blob)

        // A second instance reads the keysets back from storage instead of using the ones just created.
        val reopened = SecureStorageImpl(context, config)
        expect(reopened.getString(KEY) == VALUE) { "string" }
        expect(reopened.getObject(OBJECT_KEY, Credentials.serializer()) == credentials) { "object" }
        expect(reopened.readBlob(BLOB).contentEquals(blob)) { "blob: ${describe(reopened.readBlob(BLOB))}" }
        expect(reopened.getAllKeys() == setOf(KEY, OBJECT_KEY)) { "keys: ${reopened.getAllKeys()}" }
        expect(reopened.getAllBlobNames() == setOf(BLOB)) { "blob names: ${reopened.getAllBlobNames()}" }
        expect(reopened.contains(KEY) && reopened.blobExists(BLOB)) { "contains" }

        reopened.rotateKeys()
        reopened.putString(OTHER_KEY, VALUE)
        val afterRotation = SecureStorageImpl(context, config)
        expect(afterRotation.getString(KEY) == VALUE) { "value written before the rotation" }
        expect(afterRotation.getString(OTHER_KEY) == VALUE) { "value written after the rotation" }
        expect(afterRotation.readBlob(BLOB).contentEquals(blob)) {
            "blob after the rotation: ${describe(
                afterRotation.readBlob(BLOB),
            )}, blobs: ${afterRotation.getAllBlobNames()}"
        }

        // The library's own types, by name: exceptions thrown and caught across the shrunk boundary.
        try {
            afterRotation.getObject(KEY, Credentials.serializer())
            error("a string was read as an object")
        } catch (_: SecureStoreException.SerializationException) {
        }
        if (!config.encryptFileNames) {
            try {
                afterRotation.readBlob("../escape")
                error("a path was accepted as a blob name")
            } catch (_: IllegalArgumentException) {
            }
        }
        expect(afterRotation.getStoreInfo().namespace == config.namespace) { "store info" }

        afterRotation.removeObject(OBJECT_KEY)
        expect(afterRotation.deleteBlob(BLOB)) { "deleteBlob" }
        afterRotation.clearAll()
        expect(afterRotation.getAllKeys().isEmpty() && afterRotation.getAllBlobNames().isEmpty()) { "clearAll" }
    }

    private fun config(
        namespace: String,
        algorithm: EncryptionAlgorithm,
        encryptNames: Boolean,
    ) = SecureStoreConfig.Builder()
        .namespace(namespace)
        .encryption(algorithm)
        .encryptKeys(encryptNames)
        .encryptFileNames(encryptNames)
        .secureMemory(encryptNames)
        .ioDispatcher(Dispatchers.IO)
        .decryptionFailurePolicy(DecryptionFailurePolicy.THROW_EXCEPTION)
        .build()

    private fun describe(bytes: ByteArray?): String =
        bytes?.let { "${it.size} bytes, starting ${it.take(8)}" } ?: "null"

    private inline fun expect(
        condition: Boolean,
        what: () -> String,
    ) {
        if (!condition) error("Unexpected result: ${what()}")
    }

    @Serializable
    data class Credentials(val user: String, val pin: Int, val roles: List<String>)

    private companion object {
        val started = AtomicBoolean()
        const val TAG = "SecureStoreR8Check"
        const val KEY = "token"
        const val OTHER_KEY = "other"
        const val OBJECT_KEY = "credentials"
        const val VALUE = "secret-value"
        const val BLOB = "certificate.bin"
    }
}
