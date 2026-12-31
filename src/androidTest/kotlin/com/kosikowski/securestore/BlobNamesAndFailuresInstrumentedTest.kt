package com.kosikowski.securestore

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

/**
 * Blob names that are not plain file names, and blob files that cannot be read, deleted or listed.
 */
@RunWith(AndroidJUnit4::class)
class BlobNamesAndFailuresInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Context>().applicationContext
    private val deviceProtectedContext: Context = context.createDeviceProtectedStorageContext()
    private val namespace = "blob_names_${System.nanoTime()}"
    private val encryptedNamespace = "${namespace}_encrypted"
    private val blobDirectory = File(deviceProtectedContext.filesDir, "secure_blobs_$namespace")
    private val encryptedBlobDirectory = File(deviceProtectedContext.filesDir, "secure_blobs_$encryptedNamespace")
    private val victim = File(deviceProtectedContext.filesDir, "victim_$namespace.bin")

    @After
    fun tearDown() =
        runBlocking {
            victim.delete()
            blobDirectory.setReadable(true, false)
            blobDirectory.listFiles()?.forEach { it.deleteRecursively() }
            SecureStorageImpl(context, config()).reset()
            SecureStorageImpl(context, encryptedNamesConfig()).reset()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.run {
                deleteEntry("secure_store_master_key_$namespace")
                deleteEntry("secure_store_master_key_$encryptedNamespace")
            }
        }

    @Test
    fun namesThatAreNotPlainFileNames_areRejectedByEveryBlobOperation() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            storage.saveBlob(BLOB, CONTENT)
            victim.writeBytes(VICTIM_CONTENT)
            val filesBefore = filesOutsideTheBlobDirectory()

            for (name in listOf(
                "",
                ".",
                "..",
                "../${victim.name}",
                "sub/blob",
                victim.absolutePath,
                "blob/",
                "a\u0000b",
            )) {
                assertRejected(name) { storage.saveBlob(name, OTHER_CONTENT) }
                assertRejected(name) { storage.readBlob(name) }
                assertRejected(name) { storage.deleteBlob(name) }
                assertRejected(name) { storage.blobExists(name) }
            }

            assertArrayEquals("a file outside the blob directory was changed", VICTIM_CONTENT, victim.readBytes())
            assertEquals(
                "a file was created or deleted outside the blob directory",
                filesBefore,
                filesOutsideTheBlobDirectory(),
            )
            assertTrue(blobDirectory.isDirectory)
            assertEquals(setOf(BLOB), storage.getAllBlobNames())
            assertArrayEquals(CONTENT, storage.readBlob(BLOB))
        }

    @Test
    fun emptyName_doesNotDeleteAnEmptyBlobDirectory() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            assertFalse(storage.blobExists(BLOB))
            assertTrue(blobDirectory.list().isNullOrEmpty())

            assertRejected("") { storage.deleteBlob("") }
            assertRejected(".") { storage.deleteBlob(".") }

            assertTrue(blobDirectory.isDirectory)
            storage.saveBlob(BLOB, CONTENT)
            assertArrayEquals(CONTENT, storage.readBlob(BLOB))
        }

    @Test
    fun namesThatOnlyLookLikePaths_areStored() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            val names = listOf("...", "a..b", ".hidden", "back\\slash", "with space", "zażółć.bin")

            names.forEach { storage.saveBlob(it, it.toByteArray()) }

            assertEquals(names.toSet(), storage.getAllBlobNames())
            names.forEach { assertArrayEquals(it.toByteArray(), storage.readBlob(it)) }
            names.forEach { assertTrue(storage.deleteBlob(it)) }
            assertEquals(emptySet<String>(), storage.getAllBlobNames())
        }

    @Test
    fun withEncryptedFileNames_anyNameIsStoredInsideTheBlobDirectory() =
        runBlocking {
            val storage = SecureStorageImpl(context, encryptedNamesConfig())
            // The first operation creates the keysets, which are files outside the blob directory.
            assertFalse(storage.blobExists(BLOB))
            victim.writeBytes(VICTIM_CONTENT)
            val filesBefore = filesOutsideTheBlobDirectory()
            val names = listOf("", ".", "..", "../${victim.name}", "sub/blob", victim.absolutePath)

            names.forEach { storage.saveBlob(it, it.toByteArray()) }

            assertEquals(names.toSet(), storage.getAllBlobNames())
            names.forEach { assertArrayEquals(it.toByteArray(), storage.readBlob(it)) }
            assertEquals(names.size, encryptedBlobDirectory.listFiles()!!.count { it.isFile })
            assertArrayEquals(VICTIM_CONTENT, victim.readBytes())
            assertEquals(filesBefore, filesOutsideTheBlobDirectory())
            names.forEach { assertTrue(storage.deleteBlob(it)) }
            assertTrue(encryptedBlobDirectory.isDirectory)
        }

    @Test
    fun nameLongerThanTheFileSystemAllows_failsToSaveAndReadsAsMissing() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            val name = "x".repeat(300)

            assertStorageFailure { storage.saveBlob(name, CONTENT) }

            assertNull(storage.readBlob(name))
            assertFalse(storage.blobExists(name))
            assertFalse(storage.deleteBlob(name))
        }

    @Test
    fun saveBlob_leavesThePayloadUntouched_withSecureMemory() =
        runBlocking {
            val storage = SecureStorageImpl(context, config().toBuilder().secureMemory(true).build())
            val payload = CONTENT.copyOf()

            storage.saveBlob(BLOB, payload)

            assertArrayEquals("the caller's array was wiped", CONTENT, payload)
            assertArrayEquals(CONTENT, storage.readBlob(BLOB))
            val empty = ByteArray(0)
            storage.saveBlob(BLOB, empty)
            assertArrayEquals(empty, storage.readBlob(BLOB))
        }

    @Test
    fun blobFileThatCannotBeRead_failsUnderEveryPolicyAndIsNotDeleted() =
        runBlocking {
            SecureStorageImpl(context, config()).saveBlob(BLOB, CONTENT)
            // A directory where a blob file is expected exists, but cannot be read as a file.
            val unreadable = File(blobDirectory, UNREADABLE).apply { assertTrue(mkdir()) }

            for (policy in DecryptionFailurePolicy.values()) {
                val storage = SecureStorageImpl(context, config(policy))

                assertStorageFailure { storage.readBlob(UNREADABLE) }

                assertTrue("deleted under $policy", unreadable.isDirectory)
                assertArrayEquals(CONTENT, storage.readBlob(BLOB))
            }
        }

    @Test
    fun blobThatCannotBeDeleted_throwsInsteadOfReportingItMissing() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            assertFalse(storage.blobExists(UNREADABLE))
            // A directory that is not empty cannot be deleted with File.delete().
            val undeletable = File(blobDirectory, UNREADABLE).apply { assertTrue(mkdir()) }
            File(undeletable, "child").writeBytes(CONTENT)

            assertStorageFailure { storage.deleteBlob(UNREADABLE) }

            assertTrue(undeletable.exists())
            assertFalse("a blob that does not exist is still reported as not deleted", storage.deleteBlob(BLOB))
        }

    @Test
    fun clearAll_whenABlobCannotBeDeleted_throws() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            storage.saveBlob(BLOB, CONTENT)
            val undeletable = File(blobDirectory, UNREADABLE).apply { assertTrue(mkdir()) }
            File(undeletable, "child").writeBytes(CONTENT)

            assertStorageFailure { storage.clearAll() }

            undeletable.deleteRecursively()
            storage.clearAll()
            assertEquals(emptySet<String>(), storage.getAllBlobNames())
        }

    @Test
    fun clearAll_whenTheBlobDirectoryCannotBeListed_throwsAndKeepsTheBlobs() =
        runBlocking {
            val storage = SecureStorageImpl(context, config())
            storage.saveBlob(BLOB, CONTENT)
            assertTrue(blobDirectory.setReadable(false, false))
            try {
                assertNull("the blob directory must not be listable for this test", blobDirectory.listFiles())

                assertStorageFailure { storage.clearAll() }
            } finally {
                blobDirectory.setReadable(true, false)
            }

            assertArrayEquals(CONTENT, storage.readBlob(BLOB))
            storage.clearAll()
            assertFalse(storage.blobExists(BLOB))
        }

    @Test
    fun tamperedBlob_isHandledAccordingToThePolicy() =
        runBlocking {
            val blob = File(blobDirectory, BLOB)

            SecureStorageImpl(context, config()).saveBlob(BLOB, CONTENT)
            blob.tamper()
            try {
                SecureStorageImpl(context, config(DecryptionFailurePolicy.THROW_EXCEPTION)).readBlob(BLOB)
                fail("Expected DecryptionException")
            } catch (_: SecureStoreException.DecryptionException) {
            }
            assertTrue(blob.exists())

            assertNull(SecureStorageImpl(context, config(DecryptionFailurePolicy.RETURN_NULL)).readBlob(BLOB))
            assertTrue("RETURN_NULL must keep the blob", blob.exists())

            assertNull(
                SecureStorageImpl(context, config(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL)).readBlob(BLOB),
            )
            assertFalse("DELETE_AND_RETURN_NULL must delete the blob", blob.exists())
        }

    @Test
    fun emptyBlobFile_isADecryptionFailureNotAStorageFailure() =
        runBlocking {
            val storage = SecureStorageImpl(context, config(DecryptionFailurePolicy.RETURN_NULL))
            storage.saveBlob(BLOB, CONTENT)
            File(blobDirectory, BLOB).writeBytes(ByteArray(0))

            assertNull(storage.readBlob(BLOB))
            assertTrue(storage.blobExists(BLOB))
        }

    private fun File.tamper() {
        val bytes = readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        writeBytes(bytes)
    }

    /** Every file of the app's device-protected storage that is not a blob of one of this test's stores. */
    private fun filesOutsideTheBlobDirectory(): Set<String> =
        deviceProtectedContext.dataDir.walkTopDown()
            .onEnter { it != blobDirectory && it != encryptedBlobDirectory }
            .filter { it.isFile }
            .map { it.path }
            .toSet()

    private suspend fun assertRejected(
        name: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
            fail("Expected '$name' to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    private suspend fun assertStorageFailure(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected StorageException")
        } catch (_: SecureStoreException.StorageException) {
        }
    }

    private fun config(policy: DecryptionFailurePolicy = DecryptionFailurePolicy.THROW_EXCEPTION) =
        SecureStoreConfig.Builder()
            .namespace(namespace)
            .decryptionFailurePolicy(policy)
            .build()

    private fun encryptedNamesConfig() =
        SecureStoreConfig.Builder()
            .namespace(encryptedNamespace)
            .encryptFileNames(true)
            .decryptionFailurePolicy(DecryptionFailurePolicy.THROW_EXCEPTION)
            .build()

    private companion object {
        const val BLOB = "certificate.bin"
        const val UNREADABLE = "unreadable.bin"
        val CONTENT = byteArrayOf(1, 2, 3, 4, 5)
        val OTHER_CONTENT = byteArrayOf(9, 9, 9)
        val VICTIM_CONTENT = byteArrayOf(42, 42)
    }
}
