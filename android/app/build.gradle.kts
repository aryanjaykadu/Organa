import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release key lives in android/keystore/ (git-ignored). Without it, release builds fall back to debug signing.
val keyProps = Properties().apply { rootProject.file("keystore/keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

// Organa's speech model (Meta Omnilingual ASR 300M int8, ~350 MB) is built into the APK so voice works with no setup.
// It is too big for git: the build unpacks it from organa-speech-omnilingual.zip (next to the repo, or -Porgana.speechZip=...).
val speechZip = (findProperty("organa.speechZip") as String?)?.let { file(it) } ?: rootProject.file("../../Organa_AI_Model/organa-speech-omnilingual.zip")
val speechAssets = layout.buildDirectory.dir("generated/speechAssets").get().asFile
val unpackSpeech = tasks.register<Copy>("unpackSpeech") {
    if (speechZip.exists()) from(zipTree(speechZip)) { include("model.int8.onnx", "tokens.txt"); into("asr") }
    into(speechAssets)
}
tasks.named("preBuild") { dependsOn(unpackSpeech) }

android {
    sourceSets.getByName("main").assets.srcDir(speechAssets)
    // the model is read straight from the APK, so it must not be compressed
    androidResources { noCompress += listOf("onnx") }
    // the speech engine's native libraries are stored compressed: the APK is ~40 MB smaller (Android unpacks them once on install)
    packaging { jniLibs { useLegacyPackaging = true } }
    namespace = "com.organa.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.organa.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "1.0.0"
        // 64-bit phones (all since ~2019) and the 64-bit emulator; keeps the APK small
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        if (keyProps.isNotEmpty()) create("release") {
            storeFile = rootProject.file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            optimization { enable = false }
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")

    // camera + on-device text recognition (Latin and Devanagari models are bundled in the APK)
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    // optional on-device language model (the model file itself is imported by the user)
    implementation("com.google.mediapipe:tasks-genai:0.10.24")
    // Gemini Nano through Android AICore, on phones that have it (Pixel 10 and newer flagships)
    implementation("com.google.mlkit:genai-prompt:1.0.0")

    // liquid glass surfaces (Kyant0/AndroidLiquidGlass, Apache-2.0)
    implementation("io.github.kyant0:backdrop:2.0.2")
}
