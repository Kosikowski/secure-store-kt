# Testing Guide for SecureStore

## Test Configuration

SecureStore has two kinds of tests:

- **Unit tests** (`src/test`) run on the JVM and cover logic without Android dependencies, such as
  deciding whether a failure means the keysets are lost.
- **Instrumented tests** (`src/androidTest`) run on a device or emulator. Most behaviour needs them,
  because the library relies on Android Keystore, SharedPreferences and the app's storage.

## Running Tests

### Unit Tests

```bash
./gradlew test
```

### Instrumented Tests

You need either:
- A physical Android device connected via USB with Developer Mode enabled
- An Android emulator running (API 24+)

```bash
./gradlew connectedAndroidTest
```

CI runs both on every pull request, the instrumented tests on API 30 and API 34 emulators
(`.github/workflows/ci.yml`).

`connectedAndroidTest` runs on every connected device. To use one of several, name it:

```bash
ANDROID_SERIAL=emulator-5554 ./gradlew connectedAndroidTest
```

### Running Specific Tests

```bash
# One instrumented test class
./gradlew connectedAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kosikowski.securestore.KeysetLossInstrumentedTest

# One instrumented test method
./gradlew connectedAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kosikowski.securestore.SecureStorageInstrumentedTest#putAndGetString_roundTrip

# One unit test class (the aggregate `test` task does not accept --tests)
./gradlew testDebugUnitTest --tests "com.kosikowski.securestore.KeysetLossTest"
```

### Common Issues

#### "Test events were not received"
This error occurs when:
- No device/emulator is connected
- The emulator is not fully booted
- USB debugging is not enabled on the physical device

**Solution:**
1. Start an Android emulator (API 24+)
2. Wait for it to fully boot
3. Then run: `./gradlew connectedAndroidTest`

#### "No connected devices!"
**Solution:**
```bash
# Check connected devices
adb devices

# If empty, start an emulator or connect a device
```

### Creating an Emulator (if needed)

Using Android Studio:
1. Tools → Device Manager
2. Create Device → Select a device (e.g., Pixel 5)
3. Select System Image (API 29 or higher recommended)
4. Finish and start the emulator

Or via command line:
```bash
# List available system images
sdkmanager --list | grep system-images

# Create emulator
avdmanager create avd -n test_device -k "system-images;android-30;google_apis;x86_64"

# Start emulator
emulator -avd test_device
```

## Test Structure

```
src/test/kotlin/com/kosikowski/securestore/
├── KeysetLossTest.kt                     # 8 tests: which failures mean the keysets are lost
├── BlobFileNameTest.kt                   # 5 tests: which blob names are plain file names
└── ValueWriteFailureTest.kt              # 5 tests: which exception a failed putString/putObject throws

src/androidTest/kotlin/com/kosikowski/securestore/
├── SecureStorageInstrumentedTest.kt      # 38 tests: strings, objects, blobs, thread safety, edge cases, configuration
├── KeysetLossInstrumentedTest.kt         # 9 tests: lost master key or corrupt keyset, RESET/THROW, reset(), onKeysetReset
├── KeysetStorageInstrumentedTest.kt      # 5 tests: where keysets are stored, copying keysets written by 1.0.0
├── StoreInstancesInstrumentedTest.kt     # 11 tests: several instances of one store, resets during writes, blob locks, master key aliases,
│                                         #           settings a namespace must agree on, the Keystore probe alias, presets
├── BlobNamesAndFailuresInstrumentedTest.kt    # 12 tests: blob names that are not plain file names, blob files that cannot be read,
│                                              #           deleted or listed, tampered blobs under each policy, secureMemory
├── DecryptionFailurePolicyInstrumentedTest.kt # 6 tests: values that cannot be decrypted under each policy, values that do not fit the serializer
├── KeysetProtectionInstrumentedTest.kt   # 5 tests: cleartext keysets are encrypted with the master key on open
├── KeystoreFailureInstrumentedTest.kt    # 4 tests: a Keystore that fails when asked for the master key (injected through the
│                                         #          internal constructor): nothing is lost, reset or written
├── WriteFailuresInstrumentedTest.kt      # 2 tests: exceptions when shared preferences cannot be written
├── EncryptionFailureInstrumentedTest.kt  # 4 tests: a cipher that fails (injected through the internal constructor): EncryptionException
│                                         #          from putString, putObject and saveBlob, nothing stored; reads follow the policy
├── NameEncryptionInstrumentedTest.kt     # 4 tests: encrypted key and file names, removal of 1.0.0 entries
├── BlobFilesInstrumentedTest.kt          # 3 tests: atomic blob writes
├── KeyProtectionInstrumentedTest.kt      # 5 tests: HARDWARE_REQUIRED (checked before anything is written, with existing keysets,
│                                         #          after a lost master key) and isHardwareBacked
└── KeyRotationInstrumentedTest.kt        # 1 test: rotateKeys()
```

**Total: 18 unit tests and 109 instrumented tests.**

The key protection tests check where Android Keystore actually keeps the master key, so they pass both
on devices with secure hardware and on emulators that keep keys in software.

## Test Scripts

| Script | What it checks | Needs | Result |
|--------|----------------|-------|--------|
| [`scripts/r8-consumer-check.sh`](../scripts/r8-consumer-check.sh) | The library works in an app shrunk by R8 with only the rules the library ships. Builds the [`r8-consumer`](../r8-consumer/README.md) app, installs it, starts its self-check and removes it again | `adb`, one device or emulator (API 24+), `ANDROID_SERIAL` when several are connected | `RESULT PASS` or `RESULT FAIL` with the stack trace on standard output; exit status 0, 1, or 2 when no result appeared |

```bash
ANDROID_SERIAL=emulator-5554 ./scripts/r8-consumer-check.sh
```

`./gradlew build` builds the shrunk APK too, which catches a class R8 cannot find, but only the script
shows that the shrunk app works. CI runs it after the instrumented tests. Run it after changing
`consumer-rules.pro` or the Tink version.

## Test Reports

After running tests, view the HTML reports:
```
build/reports/tests/testDebugUnitTest/index.html
build/reports/androidTests/connected/debug/index.html
```

## Troubleshooting

### Tests fail with SecurityException
- Some devices/emulators have issues with Keystore
- Try a different API level (29 or 30 work well)
- Ensure device is not in restricted mode

### Tests timeout
- Close other apps on the emulator to free resources
- Use an x86_64 emulator for better performance

### Import errors in IDE
- The IDE may show "unresolved reference" errors for Android APIs
- This is normal - the code compiles successfully with Gradle
- Run `./gradlew compileReleaseSources` to verify compilation

## Test Execution Time

The 109 instrumented tests take about a minute on a physical device (an Android 12 terminal); emulators
are slower. The unit tests take a few seconds.

## Adding New Tests

When adding instrumented tests:
1. Place them in `src/androidTest/kotlin/com/kosikowski/securestore/`
2. Annotate the class with `@RunWith(AndroidJUnit4::class)`
3. Use `runBlocking` for suspend functions
4. Use a namespace unique to the test class instance, so tests don't share keysets or data
5. In `@After`, call `reset()` and delete the namespace's master key from Android Keystore

Example:
```kotlin
@RunWith(AndroidJUnit4::class)
class MyFeatureInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val namespace = "my_feature_${System.nanoTime()}"
    private val storage = SecureStorageImpl(context, SecureStoreConfig.Builder().namespace(namespace).build())

    @After
    fun tearDown() =
        runBlocking {
            storage.reset()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("secure_store_master_key_$namespace")
        }

    @Test
    fun myFeature_worksCorrectly() =
        runBlocking {
            storage.putString("key", "value")

            assertEquals("value", storage.getString("key"))
        }
}
```
