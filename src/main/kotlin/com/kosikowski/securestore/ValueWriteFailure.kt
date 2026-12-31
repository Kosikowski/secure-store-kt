package com.kosikowski.securestore

import java.security.GeneralSecurityException

/**
 * The exception [SecureStorage.putString] and [SecureStorage.putObject] throw for a failure to store a
 * value: a failure of the encryption is an [SecureStoreException.EncryptionException], anything else,
 * such as preferences that cannot be written, a [SecureStoreException.StorageException]. An exception
 * that already is a [SecureStoreException] is kept.
 *
 * @param kind what was stored, "string" or "object", for the message
 */
internal fun valueWriteFailure(
    kind: String,
    key: String,
    failure: Exception,
): SecureStoreException =
    when (failure) {
        is SecureStoreException -> failure
        is GeneralSecurityException ->
            SecureStoreException.EncryptionException(
                "Failed to encrypt $kind for key: $key",
                failure,
            )
        else -> SecureStoreException.StorageException("Failed to store $kind for key: $key", failure)
    }
