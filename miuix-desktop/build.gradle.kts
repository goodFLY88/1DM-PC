import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0-rc01"
}

group = "top.dmini"
version = "1.2.0"

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.5-rc02")
    implementation("top.yukonga.miuix.kmp:miuix-window:0.9.5-rc02")
}

compose.desktop {
    application {
        mainClass = "MainKt"
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "DMini"
            packageVersion = "1.2.0"
        }
    }
}

tasks.register<JavaExec>("selfTest") {
    group = "verification"
    description = "运行下载引擎自测（本地 HTTP / Range / HLS 服务器）"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("SelfTestKt")
}
