pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Google's copy of Maven Central, used when Central refuses a CI runner (rate limits).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Google's copy of Maven Central, used when Central refuses a CI runner (rate limits).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "ks-vault"

// Generic KS-Suite helpers, from the pinned submodule (com.ks:utility).
includeBuild("ks-utility/kotlin")
// The shared app lock, an Android library with a build of its own (com.ks:utility-applock-android).
includeBuild("ks-utility/kotlin/utility-applock-android")
// The shared "Updates" section of Settings, in its form for an app that never goes online (com.ks:utility-app-update-ui).
includeBuild("ks-utility/kotlin/utility-app-update-ui")

// The phone app, and the desktop apps (D73): shared/core is plain Kotlin used by all three, shared/desktop
// the interface and lock both desktop apps use, and desktop/mac and desktop/windows their entry points.
include(":mobile:android")
include(":shared:core", ":shared:desktop")
include(":desktop:mac", ":desktop:windows")
