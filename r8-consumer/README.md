# r8-consumer

An app that uses SecureStore the way a consumer does and is shrunk by R8. It exists to test the rules
the library ships to apps (`consumer-rules.pro`): the library used to keep all of Tink, which stopped
apps from shrinking it, and now ships no keep rules. This module shows that nothing more is needed.

- `build.gradle.kts`: the release build type runs R8 with shrinking, optimization and obfuscation,
  using the default Android rules only. The module has no keep rules of its own, and depends on
  nothing but the library, so it also shows that coroutines and serialization reach an app through the
  library's `api` dependencies.
- `SelfCheckActivity`: for each encryption algorithm, with and without encrypted names, stores and
  reads a string, a `@Serializable` object and a blob; reads them through a second instance, which
  parses the keysets from storage; rotates keys; and catches the library's exceptions by type. It logs
  `RESULT PASS` or `RESULT FAIL` with the tag `SecureStoreR8Check`.

Run it on a device or emulator with [`scripts/r8-consumer-check.sh`](../scripts/r8-consumer-check.sh).
`./gradlew build` builds the shrunk APK as well, so a class R8 cannot find fails CI; whether the shrunk
app works is only known from running the script.

The module is not published.
