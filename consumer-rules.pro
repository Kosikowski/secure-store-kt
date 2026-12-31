# Consumer ProGuard/R8 rules for apps that use SecureStore.
#
# Nothing in the library is reached by reflection, so its own classes need no rules. Tink ships the
# rule its shaded Protobuf classes need (META-INF/proguard/protobuf.pro), and kotlinx.serialization
# ships its own, so neither is repeated here: keeping all of Tink would stop apps from shrinking it.

# Tink refers to optional classes (such as the Google API client and joda-time) that are not on an
# Android app's classpath.
-dontwarn com.google.crypto.tink.**
