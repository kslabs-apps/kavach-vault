import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Plain Kotlin shared by the Android and desktop apps: no Android SDK, no Compose, no third-party code.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// ks-utility's small JSON reader and writer, internal to that repository's modules: compiled from the
// pinned submodule, never copied into this one. Renamed to this module's package, because the Android app
// already carries the original inside other ks-utility modules.
val sharedJson by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("generated/ksUtilitySources"))
    from(rootProject.file("ks-utility/kotlin/utility-json/src/main/kotlin"))
    // Gradle does not see inside the filter, so its target is named as an input.
    inputs.property("package", "com.ks.vault.core.json")
    filter { it.replace("package com.ks.utility.json", "package com.ks.vault.core.json") }
}
sourceSets.main { kotlin.srcDir(sharedJson) }

dependencies {
    testImplementation(libs.junit)
}

// The migration test builds the old database from the exported Room schemas with /usr/bin/sqlite3.
tasks.test {
    val schemas = rootProject.file("mobile/android/schemas")
    inputs.dir(schemas)
    systemProperty("vault.schemas", schemas.path)
}
