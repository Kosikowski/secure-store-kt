# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.2.0] - 2026-12-31

### Security

- Blob names are checked when `encryptFileNames` is off, where the name is the name of the file. `saveBlob`, `readBlob`, `deleteBlob` and `blobExists` throw `IllegalArgumentException` for an empty name, `.`, `..` and names containing `/` or a NUL character. Before, a name such as `../../shared_prefs/x.xml` read, wrote or deleted a file anywhere in the app's storage, and `deleteBlob("")` deleted the blob directory when it was empty. Names are not restricted when `encryptFileNames` is on
- Keysets are never left in cleartext. Tink stores a keyset unencrypted, with only a log message, when the Android Keystore fails while the keyset is created, and keeps using it that way. On open, a keyset the master key does not decrypt is now encrypted with it, and the store throws `InitializationException` while that is not possible

### Changed

- `secureMemory` no longer zeroes the `payload` array passed to `saveBlob`. It wipes only the store's own temporary copies; the caller's arrays are never changed
- `getObject` never deletes a value that decrypts but does not fit the serializer. Under `DecryptionFailurePolicy.DELETE_AND_RETURN_NULL` (used by `HIGH_SECURITY`) such a value was deleted, so an app update that changed a stored class erased the value. It now returns null and keeps it
- `readBlob` throws `StorageException` when the blob file exists but cannot be read. The read error was treated as a decryption failure: hidden by `RETURN_NULL` and answered by deleting the blob under `DELETE_AND_RETURN_NULL`
- Creating a store whose storage mode and namespace are already used in the process with a different `encryptKeys`, `encryptFileNames` or `useAssociatedData` throws `IllegalArgumentException`, as a different `masterKeyAlias` already did. Neither store could read what the other wrote, and with `DELETE_AND_RETURN_NULL` one deleted the other's entries. `DEFAULT` and `PERFORMANCE` therefore cannot both be used with the `default` namespace in one process
- `deleteBlob` throws `StorageException` when the file exists and cannot be deleted, as documented; it returned false
- `clearAll` throws `StorageException` when a blob cannot be deleted or the blob directory cannot be listed; it ignored both
- `rotateKeys` throws `KeystoreException` for every failure to update a keyset; a failure to save it escaped as `IOException`
- `putString` and `putObject` throw `EncryptionException` when encryption fails, as documented; they threw `StorageException`
- With `DecryptionFailurePolicy.THROW_EXCEPTION`, the `DecryptionException` for a value is no longer wrapped in a second one
- kotlinx-coroutines and kotlinx-serialization are `api` dependencies: `CoroutineDispatcher` and `KSerializer` are part of the public API. The unused `androidx.core:core-ktx` dependency is gone
- Tink is updated from 1.12.0 to 1.24.0. It depends on `androidx.annotation:annotation-jvm` 1.8.2; an app that still resolves `androidx.annotation:annotation` to an old version that holds the classes itself (such as 1.2.0) gets duplicate classes and has to raise it
- Built with Kotlin 2.0.21 (was 1.9.22), Android Gradle Plugin 8.7.3 and compileSdk 35, against kotlinx-coroutines 1.9.0 and kotlinx-serialization 1.7.3. Apps need Kotlin 1.9 or later, as before
- The consumer R8 rules no longer keep all of Tink, which stopped apps from shrinking it. Tink ships the one rule it needs. The new `r8-consumer` app and `scripts/r8-consumer-check.sh` run the library in an app shrunk by R8

### Fixed

- Recovery from a lost master key could delete the master key of another store. The Keystore probe key of namespace `N` used the alias of the master key of namespace `N_probe`
- With `DELETE_AND_RETURN_NULL`, the deletion of a value that cannot be decrypted is written at once. It was queued, and a write still queued when `reset()` deleted the file brought the file back with the old values
- With `KeyProtection.HARDWARE_REQUIRED` on a device without secure hardware, the first operation created the keysets before it threw `HardwareRequiredException`, and every later one opened them again. The master key is now created and checked before any keyset is written, so nothing but that key is left behind, and an instance remembers a failed check. A failure of the check itself throws `KeystoreException`
- `proguard-rules.pro` had its lines in reverse order and was not valid

## [1.1.0] - 2026-09-16

### Added

- `KeysetLossPolicy` and `SecureStoreConfig.Builder.keysetLossPolicy()`: what to do when the keysets can no longer be opened because the Keystore master key was deleted or a keyset is corrupted. `RESET` (default) discards the unreadable data and continues with new keysets; `THROW` throws the new `SecureStoreException.KeysetLostException` until `reset()` is called
- `SecureStoreConfig.Builder.onKeysetReset()`: called once, with the cause, after `RESET` discarded the stored data
- `SecureStorage.reset()`: deletes all stored data together with its keysets; works when the keysets can no longer be opened
- `SecureStorage.rotateKeys()`: adds a new primary key, created with the configured algorithm, to the keysets that encrypt values and blobs; earlier keys stay so existing data remains readable

### Changed

- `SecureStoreConfig.HIGH_SECURITY` uses its own namespace, `high_security`, instead of sharing `default` with `DEFAULT` and `PERFORMANCE`. Nothing it stored in 1.0.0 could be read (see the name encryption fix below)
- Creating a store whose storage mode and namespace are already used in the process with a different `masterKeyAlias` throws `IllegalArgumentException`. With `KeysetLossPolicy.RESET` each store would treat the other's keysets as lost and delete its data
- Entries and blobs stored under names encrypted by 1.0.0 are deleted on the first open. They could never be read, and removing them never worked, so recovering them could bring back values the app had removed
- `DEVICE_PROTECTED` stores keep their keysets in device-protected storage. Keysets written by 1.0.0 are copied on the first open after the user has unlocked, leaving the originals for a `CREDENTIAL_PROTECTED` store with the same namespace; until then a store that already holds data throws `InitializationException`
- Every operation except `getStoreInfo` throws `InitializationException` or `KeysetLostException` when the store cannot be opened. Reads no longer apply `decryptionFailurePolicy` to it (which returned null by default), `removeString` and `clearAll` no longer wrap it in `StorageException`, and `blobExists`, `deleteBlob` and `getAllBlobNames` now open the store as well
- Instances with the same storage mode and namespace share their state within a process: a reset through one of them applies to all, and operations and resets on the store wait for each other
- `SecureStorage` has new abstract methods, `reset()` and `rotateKeys()`; custom implementations must implement them

### Deprecated

- `SecureStoreConfig.enableKeyRotation` and `SecureStoreConfig.Builder.enableKeyRotation()` never had any effect. Keysets always keep earlier keys; use `SecureStorage.rotateKeys()` to rotate

### Fixed

- `saveBlob` overwrote the blob file in place, so a crash during the write left a truncated blob that could no longer be decrypted. The new content is now written and synced to a separate file and renamed over the blob
- Recovery from a lost master key no longer treats a Keystore that cannot be reached as a deleted key. Up to Android 11 Keystore lookups report a key as absent when the Keystore service cannot be reached, which `KeysetLossPolicy.RESET` would have answered by deleting the data; a missing key now counts only after the Keystore has created and found a probe key
- `KeyProtection.HARDWARE_REQUIRED` was never enforced and `getStoreInfo().isHardwareBacked` was always true on Android 6+. Both now check where Android Keystore keeps the master key: operations throw `HardwareRequiredException` when it is not in secure hardware, and `isHardwareBacked` is false until the master key exists. The constructor no longer throws `HardwareRequiredException`, because the key is created on the first operation
- Concurrent operations on the same blob could read a partially written file and fail to decrypt it: deleting a blob removed its lock while other callers still waited on it, so the next caller created a second lock for the same file
- With `encryptKeys` or `encryptFileNames`, stored values and blobs could never be found again: names were encrypted with a randomized AEAD, so every lookup produced a different name. `getString` returned null right after `putString`, `readBlob` right after `saveBlob`, and removals had no effect. Names are now encrypted deterministically with AES-SIV, in a separate keyset
- `contains` encrypted the key twice with `encryptKeys` and always returned false
- A store whose Keystore master key was deleted, for example by clearing the data of the app or of another app sharing its user ID, failed on every operation until the app was reinstalled
- `DEVICE_PROTECTED` stores kept their keysets in credential-encrypted storage, because Tink reads keysets through `Context.getApplicationContext()`, so they could not be opened before the first unlock


## [1.0.0] - 2025-11-28

### Added

- **Configuration System**: New `SecureStoreConfig` builder for comprehensive customization
  - Configurable encryption algorithms: AES-256-GCM, AES-128-GCM, ChaCha20-Poly1305, AES-256-EAX
  - Key protection levels: SOFTWARE, HARDWARE_PREFERRED, HARDWARE_REQUIRED
  - Storage modes: CREDENTIAL_PROTECTED, DEVICE_PROTECTED
  - Optional key and filename encryption for enhanced metadata protection
  - Associated data support to prevent ciphertext relocation attacks
  - Configurable decryption failure policies
  - Namespace support for isolated storage instances
  - Secure memory wiping option

- **Preset Configurations**:
  - `SecureStoreConfig.DEFAULT` - Standard configuration
  - `SecureStoreConfig.HIGH_SECURITY` - Maximum security with hardware keys and encrypted metadata
  - `SecureStoreConfig.PERFORMANCE` - Optimized for speed with ChaCha20-Poly1305

- **Custom Exception Hierarchy**: New `SecureStoreException` sealed class with specific exception types:
  - `InitializationException` - Tink or Keystore initialization failures
  - `EncryptionException` - Encryption operation failures
  - `DecryptionException` - Decryption operation failures
  - `KeystoreException` - Android Keystore operation failures
  - `StorageException` - File or SharedPreferences I/O failures
  - `HardwareRequiredException` - Hardware-backed keys required but unavailable
  - `SerializationException` - Object serialization/deserialization failures

- **New API Methods**:
  - `contains(key: String): Boolean` - Check if a key exists
  - `removeObject(key: String)` - Remove a stored object
  - `blobExists(fileName: String): Boolean` - Check if a blob file exists
  - `getAllKeys(): Set<String>` - List all stored keys
  - `getAllBlobNames(): Set<String>` - List all stored blob filenames
  - `getStoreInfo(): SecureStoreInfo` - Get store metadata and configuration info

- **SecureStoreInfo Data Class**: Returns information about the store configuration:
  - `encryptionAlgorithm` - Current encryption algorithm
  - `isHardwareBacked` - Whether keys are hardware-backed
  - `namespace` - Current namespace
  - `keyEncryptionEnabled` - Whether key encryption is enabled
  - `fileNameEncryptionEnabled` - Whether filename encryption is enabled

### Changed

- Improved error handling with proper exception throwing instead of silent failures
- Associated data now used by default for AEAD operations (prevents ciphertext relocation)
- Better thread safety documentation and implementation

### Fixed

- Silent encryption failures in `TinkEditor.putString()` now throw proper exceptions
- Decryption failures now follow configurable policy instead of always returning null

### Security

- Added optional key encryption for SharedPreferences (hides what data is stored)
- Added optional filename encryption for blobs (hides file metadata)
- Added associated data binding to prevent ciphertext relocation attacks
- Added secure memory wiping option to clear sensitive data after use
- Added hardware key requirement option for high-security applications

## [0.1.0] - 2025-11-25

### Added

- Initial release of SecureStore library
- `SecureStorage` interface for secure data storage
- `SecureStorageImpl` implementation using Google Tink encryption
- Android Keystore integration for hardware-backed encryption
- Support for storing strings, serializable objects, and binary blobs
- Thread-safe operations with concurrent access support
- Comprehensive test suite with 200+ test cases
- Full KDoc documentation
- Maven Central publishing support

### Security

- AES-256-GCM encryption for all stored data
- Hardware-backed key storage via Android Keystore
- Separate encryption keys for preferences and files (defense in depth)
- Authenticated encryption to prevent tampering
- Device-protected storage support (API 24+)

### Dependencies

- Google Tink 1.12.0
- Kotlin 1.9.22
- kotlinx.coroutines 1.7.3
- kotlinx.serialization 1.6.2
- AndroidX Core KTX 1.12.0

[Unreleased]: https://github.com/Kosikowski/secure-store-kt/compare/v1.2.0...HEAD
[1.2.0]: https://github.com/Kosikowski/secure-store-kt/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/Kosikowski/secure-store-kt/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/Kosikowski/secure-store-kt/compare/v0.1.0...v1.0.0
[0.1.0]: https://github.com/Kosikowski/secure-store-kt/releases/tag/v0.1.0
