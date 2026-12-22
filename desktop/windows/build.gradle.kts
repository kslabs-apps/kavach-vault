import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared:desktop"))
    implementation(compose.desktop.currentOs)
}

// jpackage needs a major version of at least 1; untagged builds package as 1.0.0.
val versionName = providers.gradleProperty("versionName").orNull?.substringBefore('-')
val installerVersion = versionName?.takeIf { (it.substringBefore('.').toIntOrNull() ?: 0) >= 1 } ?: "1.0.0"
// A DEV build (-PksVariant=dev) installs next to the released app and has its own data.
val dev = providers.gradleProperty("ksVariant").orNull == "dev"
val appName = if (dev) "Kavach Vault DEV" else "Kavach Vault"

compose.desktop {
    application {
        mainClass = "com.ks.vault.desktop.MainKt"
        if (dev) jvmArgs += "-Dvault.variant=dev"
        jvmArgs += listOf(
            "-XX:+UseG1GC",
            "-Xms64m",
            "-Xmx512m",
            "-XX:MinHeapFreeRatio=20",
            "-XX:MaxHeapFreeRatio=40",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = appName
            packageVersion = installerVersion
            vendor = "KS Labs"
            modules("java.desktop", "java.sql", "jdk.unsupported")
            windows {
                iconFile.set(project.file("packaging/icon.ico"))
                menu = true
                perUserInstall = true
                upgradeUuid = if (dev) "A436A25D-6875-4E79-A592-4247F3EC1E9C" else "04886211-E51A-4AA5-B061-EC0D51062687"
            }
        }
    }
}
