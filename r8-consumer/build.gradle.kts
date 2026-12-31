import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The plugins are on the classpath through the root project, which sets their versions.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jlleitschuh.gradle.ktlint")
}

android {
    namespace = "com.kosikowski.securestore.r8consumer"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.kosikowski.securestore.r8consumer"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.compileSdk.get().toInt()
        versionCode = 1
        versionName = "1"
    }

    buildTypes {
        release {
            // The point of this module: full R8 shrinking, optimization and obfuscation, with the
            // default Android rules and whatever the library and its dependencies ship. No rules of
            // its own, so a rule the library should ship but does not shows up as a failure here.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Signed with the debug key so that the APK can be installed for the check.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Only the library: coroutines and serialization must reach the app through its api dependencies.
    implementation(project(":"))
}
