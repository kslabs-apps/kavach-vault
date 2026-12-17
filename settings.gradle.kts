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

rootProject.name = "ks-vault"

// Generic KS-Suite helpers, from the pinned submodule (com.ks:utility).
includeBuild("ks-utility/kotlin")
// The shared app lock, an Android library with a build of its own (com.ks:utility-applock-android).
includeBuild("ks-utility/kotlin/utility-applock-android")

// Kavach Vault is a phone-only app: its one module is in mobile/android.
include(":mobile:android")
