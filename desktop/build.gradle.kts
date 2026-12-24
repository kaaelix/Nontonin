import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.json:json:20240303")
}

compose.desktop {
    application {
        mainClass = "com.nontonin.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Nontonin"
            packageVersion = "2.1.0"
            description = "Nontonin Desktop"
            vendor = "Kaaelix"
            includeAllModules = true
            windows {
                menu = true
                shortcut = true
                upgradeUuid = "9a7f4e21-8c3b-4d1f-b2a6-5f8e1c4d7a01"
            }
            linux {
                shortcut = true
                menuGroup = "AudioVideo"
            }
            macOS {
                bundleID = "com.nontonin.desktop"
            }
        }
    }
}

tasks.register<JavaExec>("renderPreview") {
    group = "verification"
    description = "Render headless Skia screenshots of Nontonin Desktop UI"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.nontonin.desktop.PreviewRendererKt")
}

tasks.register<JavaExec>("renderNobarPreview") {
    group = "verification"
    description = "Render headless Skia screenshots of Nontonin Desktop Nobar UI"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.nontonin.desktop.NobarPreviewRendererKt")
}

tasks.register<JavaExec>("renderUpdatePreview") {
    group = "verification"
    description = "Render headless Skia screenshots of Nontonin Desktop Update UI"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.nontonin.desktop.UpdatePreviewRendererKt")
}
