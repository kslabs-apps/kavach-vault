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

dependencies {
    implementation(libs.ks.utility.json)
    testImplementation(libs.junit)
}

// The migration test builds the old database from the exported Room schemas with /usr/bin/sqlite3.
tasks.test {
    val schemas = rootProject.file("mobile/android/schemas")
    inputs.dir(schemas)
    systemProperty("vault.schemas", schemas.path)
}
