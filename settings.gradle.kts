pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SecureStore"

// An app that uses the library and is shrunk by R8 with nothing but the rules the library ships.
// See r8-consumer/README.md.
include(":r8-consumer")
