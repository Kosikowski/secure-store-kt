package com.kosikowski.securestore

import com.google.crypto.tink.aead.AeadKeyTemplates
import com.google.crypto.tink.proto.KeyTemplate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Encryption algorithm options for SecureStore.
 */
enum class EncryptionAlgorithm(internal val keyTemplate: KeyTemplate) {
    /**
     * AES-256-GCM - Recommended for most use cases.
     * Provides authenticated encryption with 256-bit key.
     */
    AES_256_GCM(AeadKeyTemplates.AES256_GCM),

    /**
     * AES-128-GCM - Faster, slightly smaller ciphertext.
     * Still secure for most applications.
     */
    AES_128_GCM(AeadKeyTemplates.AES128_GCM),

    /**
     * ChaCha20-Poly1305 - Alternative to AES.
     * Better performance on devices without AES hardware acceleration.
     */
    CHACHA20_POLY1305(AeadKeyTemplates.CHACHA20_POLY1305),

    /**
     * AES-256-EAX - Alternative authenticated encryption mode.
     */
    AES_256_EAX(AeadKeyTemplates.AES256_EAX),
}

/**
 * Key protection requirements.
 */
enum class KeyProtection {
    /**
     * No requirement (default). Works on all devices. Android Keystore still keeps the key in secure
     * hardware when the device has it.
     */
    SOFTWARE,

    /**
     * No requirement, same as [SOFTWARE]: Android Keystore keeps the key in secure hardware (TEE) when
     * the device has it and in software otherwise.
     */
    HARDWARE_PREFERRED,

    /**
     * Require the master key to be kept in secure hardware (TEE or StrongBox). Operations throw
     * [SecureStoreException.HardwareRequiredException] when it is not.
     */
    HARDWARE_REQUIRED,
}

/**
 * Storage mode for the secure store.
 */
enum class StorageMode {
    /**
     * Credential-encrypted storage.
     * Data accessible only after user unlocks device.
     */
    CREDENTIAL_PROTECTED,

    /**
     * Device-encrypted storage (API 24+).
     * Data accessible before user unlock - for unattended apps.
     */
    DEVICE_PROTECTED,
}

/**
 * Behavior when a stored value or blob cannot be decrypted (e.g., corrupted data, key issues).
 *
 * The policy covers decryption only. A blob file that cannot be read fails with
 * [SecureStoreException.StorageException] under every policy, and a value that decrypts but does not fit
 * the serializer passed to [SecureStorage.getObject] is never deleted.
 */
enum class DecryptionFailurePolicy {
    /**
     * Return null on decryption failure.
     */
    RETURN_NULL,

    /**
     * Throw an exception on decryption failure.
     */
    THROW_EXCEPTION,

    /**
     * Delete the entry that cannot be decrypted and return null.
     */
    DELETE_AND_RETURN_NULL,
}

/**
 * Behavior when the keysets can no longer be opened because the Keystore master key was deleted, or a
 * keyset was corrupted. Android deletes an app's Keystore keys when its data is cleared, and, for apps
 * sharing a user ID, when the data of any of them is cleared. The stored data cannot be decrypted
 * again in either case.
 */
enum class KeysetLossPolicy {
    /**
     * Delete the keysets and all stored data, create new keysets and continue with an empty store.
     * [SecureStoreConfig.onKeysetReset] is called once with the cause.
     */
    RESET,

    /**
     * Throw [SecureStoreException.KeysetLostException] from every operation except [SecureStorage.getStoreInfo] until
     * [SecureStorage.reset] is called.
     */
    THROW,
}

/**
 * Configuration for SecureStore.
 *
 * Example usage:
 * ```kotlin
 * val config = SecureStoreConfig.Builder()
 *     .encryption(EncryptionAlgorithm.AES_256_GCM)
 *     .keyProtection(KeyProtection.HARDWARE_PREFERRED)
 *     .storageMode(StorageMode.DEVICE_PROTECTED)
 *     .encryptKeys(true)
 *     .useAssociatedData(true)
 *     .build()
 *
 * val secureStorage = SecureStorageImpl(context, config)
 * ```
 *
 * @property encryption Encryption algorithm to use
 * @property keyProtection Key protection level requirement
 * @property storageMode Storage mode (credential vs device protected)
 * @property encryptKeys Whether to encrypt SharedPreferences keys (not just values)
 * @property encryptFileNames Whether to encrypt blob file names
 * @property useAssociatedData Whether to use key/filename as associated data for AEAD
 * @property decryptionFailurePolicy Policy when decryption fails
 * @property namespace Custom namespace for key storage (allows multiple independent stores)
 * @property masterKeyAlias Master key alias in Android Keystore
 * @property ioDispatcher Coroutine dispatcher for IO operations
 * @property secureMemory Whether to wipe the store's own temporary copies of values from memory after use
 * @property enableKeyRotation Has no effect; see [SecureStorage.rotateKeys]
 * @property keysetLossPolicy Policy when the keysets can no longer be opened
 * @property onKeysetReset Called when [KeysetLossPolicy.RESET] discarded the stored data
 */
class SecureStoreConfig private constructor(
    val encryption: EncryptionAlgorithm,
    val keyProtection: KeyProtection,
    val storageMode: StorageMode,
    val encryptKeys: Boolean,
    val encryptFileNames: Boolean,
    val useAssociatedData: Boolean,
    val decryptionFailurePolicy: DecryptionFailurePolicy,
    val namespace: String,
    val masterKeyAlias: String,
    val ioDispatcher: CoroutineDispatcher,
    val secureMemory: Boolean,
    @Deprecated(KEY_ROTATION_DEPRECATION, ReplaceWith("false"))
    val enableKeyRotation: Boolean,
    val keysetLossPolicy: KeysetLossPolicy,
    val onKeysetReset: (cause: Throwable) -> Unit,
) {
    /**
     * Builder for [SecureStoreConfig].
     */
    class Builder {
        private var encryption: EncryptionAlgorithm = EncryptionAlgorithm.AES_256_GCM
        private var keyProtection: KeyProtection = KeyProtection.SOFTWARE
        private var storageMode: StorageMode = StorageMode.DEVICE_PROTECTED
        private var encryptKeys: Boolean = false
        private var encryptFileNames: Boolean = false
        private var useAssociatedData: Boolean = true
        private var decryptionFailurePolicy: DecryptionFailurePolicy = DecryptionFailurePolicy.RETURN_NULL
        private var namespace: String = "default"
        private var masterKeyAlias: String = "secure_store_master_key"
        private var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        private var secureMemory: Boolean = false
        private var enableKeyRotation: Boolean = false
        private var keysetLossPolicy: KeysetLossPolicy = KeysetLossPolicy.RESET
        private var onKeysetReset: (cause: Throwable) -> Unit = {}

        /**
         * Set the encryption algorithm.
         * Default: AES_256_GCM
         */
        fun encryption(algorithm: EncryptionAlgorithm) = apply { this.encryption = algorithm }

        /**
         * Set the key protection level.
         * Default: SOFTWARE
         */
        fun keyProtection(protection: KeyProtection) = apply { this.keyProtection = protection }

        /**
         * Set the storage mode.
         * Default: DEVICE_PROTECTED
         */
        fun storageMode(mode: StorageMode) = apply { this.storageMode = mode }

        /**
         * Whether to encrypt SharedPreferences keys.
         * Default: false
         */
        fun encryptKeys(encrypt: Boolean) = apply { this.encryptKeys = encrypt }

        /**
         * Whether to encrypt blob file names.
         * Default: false
         */
        fun encryptFileNames(encrypt: Boolean) = apply { this.encryptFileNames = encrypt }

        /**
         * Whether to use key/filename as associated data.
         * Prevents ciphertext relocation attacks.
         * Default: true
         */
        fun useAssociatedData(use: Boolean) = apply { this.useAssociatedData = use }

        /**
         * Set policy for decryption failures.
         * Default: RETURN_NULL
         */
        fun decryptionFailurePolicy(policy: DecryptionFailurePolicy) =
            apply {
                this.decryptionFailurePolicy = policy
            }

        /**
         * Set namespace for isolated storage instances.
         * Allows multiple independent SecureStore instances. Stores that share a namespace share its
         * entries and must use the same [masterKeyAlias], [encryptKeys], [encryptFileNames] and
         * [useAssociatedData]; [SecureStorageImpl] rejects a store that does not.
         * Default: "default"
         */
        fun namespace(ns: String) =
            apply {
                require(ns.matches(Regex("^[a-zA-Z0-9_-]+$"))) {
                    "Namespace must contain only alphanumeric characters, underscores, and hyphens"
                }
                this.namespace = ns
            }

        /**
         * Set custom master key alias.
         * Default: "secure_store_master_key"
         */
        fun masterKeyAlias(alias: String) =
            apply {
                require(alias.isNotBlank()) { "Master key alias cannot be blank" }
                this.masterKeyAlias = alias
            }

        /**
         * Set coroutine dispatcher for IO operations.
         * Default: Dispatchers.IO
         */
        fun ioDispatcher(dispatcher: CoroutineDispatcher) = apply { this.ioDispatcher = dispatcher }

        /**
         * Enable secure memory wiping.
         * When enabled, the byte arrays the store creates while encrypting and decrypting values are
         * zeroed after use. Arrays and strings that belong to the caller are never changed: the payload
         * passed to [SecureStorage.saveBlob] and whatever a read returns are the caller's to wipe.
         * May have slight performance impact.
         * Default: false
         */
        fun secureMemory(enabled: Boolean) = apply { this.secureMemory = enabled }

        /**
         * Has no effect. Keysets always keep earlier keys, and keys are rotated by calling
         * [SecureStorage.rotateKeys].
         */
        @Deprecated(KEY_ROTATION_DEPRECATION)
        fun enableKeyRotation(enabled: Boolean) = apply { this.enableKeyRotation = enabled }

        /**
         * Set policy for keysets that can no longer be opened.
         * Default: RESET
         */
        fun keysetLossPolicy(policy: KeysetLossPolicy) = apply { this.keysetLossPolicy = policy }

        /**
         * Called once, with the cause, after [KeysetLossPolicy.RESET] discarded the stored data. Use it
         * to report the reset and to restore what the app needs, such as signing in again. The instance
         * that discarded the data calls it on the thread of the operation that triggered the reset,
         * outside the store's locks. If it throws, that operation fails with the exception, whatever the
         * [DecryptionFailurePolicy], and the listener is called again on the instance's next operation.
         * Default: no-op
         */
        fun onKeysetReset(listener: (cause: Throwable) -> Unit) = apply { this.onKeysetReset = listener }

        /**
         * Build the configuration.
         */
        @Suppress("DEPRECATION")
        fun build(): SecureStoreConfig =
            SecureStoreConfig(
                encryption = encryption,
                keyProtection = keyProtection,
                storageMode = storageMode,
                encryptKeys = encryptKeys,
                encryptFileNames = encryptFileNames,
                useAssociatedData = useAssociatedData,
                decryptionFailurePolicy = decryptionFailurePolicy,
                namespace = namespace,
                masterKeyAlias = masterKeyAlias,
                ioDispatcher = ioDispatcher,
                secureMemory = secureMemory,
                enableKeyRotation = enableKeyRotation,
                keysetLossPolicy = keysetLossPolicy,
                onKeysetReset = onKeysetReset,
            )
    }

    /**
     * Create a new builder pre-populated with this config's values.
     */
    @Suppress("DEPRECATION")
    fun toBuilder(): Builder =
        Builder()
            .encryption(encryption)
            .keyProtection(keyProtection)
            .storageMode(storageMode)
            .encryptKeys(encryptKeys)
            .encryptFileNames(encryptFileNames)
            .useAssociatedData(useAssociatedData)
            .decryptionFailurePolicy(decryptionFailurePolicy)
            .namespace(namespace)
            .masterKeyAlias(masterKeyAlias)
            .ioDispatcher(ioDispatcher)
            .secureMemory(secureMemory)
            .enableKeyRotation(enableKeyRotation)
            .keysetLossPolicy(keysetLossPolicy)
            .onKeysetReset(onKeysetReset)

    companion object {
        private const val KEY_ROTATION_DEPRECATION =
            "Has no effect: keysets always keep earlier keys, and keys are rotated with SecureStorage.rotateKeys()."

        /**
         * Default configuration.
         * - AES-256-GCM encryption
         * - No hardware requirement
         * - Device-protected storage
         * - Associated data enabled
         */
        val DEFAULT: SecureStoreConfig = Builder().build()

        /**
         * High-security configuration with hardware-backed keys and encrypted metadata.
         * - Namespace "high_security", so it does not share data with [DEFAULT]
         * - AES-256-GCM encryption
         * - Master key required to be in secure hardware
         * - Encrypted keys and file names
         * - Secure memory wiping
         * - Entries that cannot be decrypted are deleted
         */
        val HIGH_SECURITY: SecureStoreConfig =
            Builder()
                .namespace("high_security")
                .encryption(EncryptionAlgorithm.AES_256_GCM)
                .keyProtection(KeyProtection.HARDWARE_REQUIRED)
                .encryptKeys(true)
                .encryptFileNames(true)
                .useAssociatedData(true)
                .secureMemory(true)
                .decryptionFailurePolicy(DecryptionFailurePolicy.DELETE_AND_RETURN_NULL)
                .build()

        /**
         * Performance-optimized configuration.
         * - Namespace "default", like [DEFAULT]. The two store values differently (see
         *   [useAssociatedData]), so they cannot both be used as they are in one process: give one of
         *   them its own namespace with [toBuilder]
         * - ChaCha20-Poly1305 (faster on devices without AES-NI)
         * - No hardware requirement
         * - No metadata encryption
         * - No secure memory wiping
         */
        val PERFORMANCE: SecureStoreConfig =
            Builder()
                .encryption(EncryptionAlgorithm.CHACHA20_POLY1305)
                .keyProtection(KeyProtection.SOFTWARE)
                .encryptKeys(false)
                .encryptFileNames(false)
                .useAssociatedData(false)
                .secureMemory(false)
                .build()
    }
}
