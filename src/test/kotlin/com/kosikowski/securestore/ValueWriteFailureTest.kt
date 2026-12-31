package com.kosikowski.securestore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import javax.crypto.AEADBadTagException

class ValueWriteFailureTest {
    @Test
    fun failureOfTheEncryption_isAnEncryptionException() {
        val cause = GeneralSecurityException("encryption failed")

        val failure = valueWriteFailure("string", "token", cause)

        assertTrue(failure is SecureStoreException.EncryptionException)
        assertSame(cause, failure.cause)
        assertEquals("Failed to encrypt string for key: token", failure.message)
    }

    @Test
    fun subclassesOfGeneralSecurityException_areEncryptionExceptions() {
        listOf(InvalidKeyException("key"), AEADBadTagException("tag")).forEach {
            assertTrue("$it", valueWriteFailure("object", "token", it) is SecureStoreException.EncryptionException)
        }
    }

    @Test
    fun failureToWrite_isAStorageException() {
        listOf(IOException("disk full"), IllegalStateException("closed"), RuntimeException()).forEach { cause ->
            val failure = valueWriteFailure("object", "credentials", cause)

            assertTrue("$cause", failure is SecureStoreException.StorageException)
            assertSame(cause, failure.cause)
            assertEquals("Failed to store object for key: credentials", failure.message)
        }
    }

    @Test
    fun secureStoreException_isKeptAsItIs() {
        val failures =
            listOf(
                SecureStoreException.StorageException("Failed to commit preferences"),
                SecureStoreException.EncryptionException("already mapped", GeneralSecurityException()),
                SecureStoreException.KeysetLostException("lost"),
            )

        failures.forEach { assertSame(it, valueWriteFailure("string", "token", it)) }
    }

    @Test
    fun encryptionFailureWrappedInAnotherException_isNotMistakenForOne() {
        val failure = valueWriteFailure("string", "token", IllegalStateException(GeneralSecurityException()))

        assertTrue(failure is SecureStoreException.StorageException)
    }
}
