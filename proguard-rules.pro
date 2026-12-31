# Rules for building this library. They apply only if minification is enabled for the library itself;
# apps that use it get consumer-rules.pro.

# Public API
-keep interface com.kosikowski.securestore.SecureStorage { *; }
-keep class com.kosikowski.securestore.SecureStorageImpl { public *; }
-keep class com.kosikowski.securestore.SecureStoreConfig { public *; }
-keep class com.kosikowski.securestore.SecureStoreConfig$Builder { public *; }
-keep class com.kosikowski.securestore.SecureStoreInfo { public *; }
-keep class com.kosikowski.securestore.SecureStoreException { public *; }
-keep class com.kosikowski.securestore.SecureStoreException$* { public *; }
-keep enum com.kosikowski.securestore.* { *; }

-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
