import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.20"
    kotlin("plugin.serialization") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
    id("org.jetbrains.compose") version "1.8.0"
}

group = "dev.akkord"
version = "6.8.0"

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.animation)
    implementation(compose.foundation)
    implementation(compose.runtime)
    implementation(compose.ui)

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("org.jsoup:jsoup:1.18.3")

    // Декодеры пользовательской локальной музыки.
    runtimeOnly("com.googlecode.soundlibs:mp3spi:1.9.5.4")
    runtimeOnly("com.googlecode.soundlibs:vorbisspi:1.0.3.3")

    testImplementation(kotlin("test-junit5"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(compose.desktop.uiTestJUnit4)
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped") }
}

compose.desktop {
    application {
        mainClass = "dev.akkord.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Akkord"
            packageVersion = "6.8.0"
            description = "Аккорд — читалка манги и книг с музыкой по частям главы"
            vendor = "Akkord"
            modules(
                "java.net.http",
                "jdk.httpserver",
                "java.management",
                "java.naming",
                "java.sql",
                "jdk.charsets",
                "jdk.localedata",
                "jdk.unsupported",
            )
            windows {
                iconFile.set(project.file("src/main/resources/akkord.ico"))
                menuGroup = "Akkord"
                shortcut = true
                menu = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f7c4d2a-6f3e-4d80-9a25-3c7f1c8e5b41"
            }
        }
    }
}









