import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val releaseKeystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull

android {
    namespace = "com.orbit.voice"
    compileSdk = 35

    signingConfigs {
        create("release") {
            storeType = "pkcs12"
            storeFile = releaseKeystorePath?.takeIf { it.isNotBlank() }?.let { file(it) }
            storePassword = releaseKeystorePassword
            keyPassword = releaseKeystorePassword
            keyAlias = releaseKeyAlias
        }
    }

    defaultConfig {
        applicationId = "com.orbit.audio"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        tasks.register("verifyReleaseApplicationId") {
            group = "verification"
            description = "Verifies that the Release variant keeps the production applicationId."
            doLast {
                val actualApplicationId = variant.applicationId.get()
                check(actualApplicationId == "com.orbit.audio") {
                    "Release applicationId changed: expected com.orbit.audio, got $actualApplicationId"
                }
                println("Verified Release applicationId: $actualApplicationId")
            }
        }
    }
}

val verifyReleaseSigningConfiguration by tasks.registering {
    group = "verification"
    description = "Fails closed when the fixed Release signing configuration is missing or invalid."

    doLast {
        val missing = buildList {
            if (releaseKeystorePath.isNullOrBlank()) add("ANDROID_KEYSTORE_PATH")
            if (releaseKeystorePassword.isNullOrBlank()) add("ANDROID_KEYSTORE_PASSWORD")
            if (releaseKeyAlias.isNullOrBlank()) add("ANDROID_KEY_ALIAS")
        }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing configuration is missing required environment variable(s): ${missing.joinToString()}. " +
                    "Debug builds do not require these variables."
            )
        }

        val keystore = file(requireNotNull(releaseKeystorePath))
        if (!keystore.isFile || keystore.length() == 0L) {
            throw GradleException("Release signing Keystore path is missing, not a regular file, or empty.")
        }
        if (releaseKeyAlias != "orbit-audio-release") {
            throw GradleException("Release signing Alias does not match the configured ORBIT AUDIO release Alias.")
        }
    }
}

// Attach validation to the Release lifecycle task before packaging/signing.
// Also wire it directly to assembleRelease so the requested entry point has an
// explicit dependency; assembleDebug remains independent of Release credentials.
tasks.configureEach {
    if (name == "preReleaseBuild" || name == "assembleRelease") {
        dependsOn(verifyReleaseSigningConfiguration)
    }
}

val sherpaAar = layout.buildDirectory.file("sherpa/sherpa-onnx-static-link-onnxruntime-1.13.3.aar")
val downloadSherpaAar by tasks.registering {
    val output = sherpaAar.get().asFile
    outputs.file(output)
    doLast {
        if (!output.isFile || output.length() == 0L) {
            output.parentFile.mkdirs()
            val url = URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.3/sherpa-onnx-static-link-onnxruntime-1.13.3.aar").toURL()
            url.openStream().use { input -> output.outputStream().use { input.copyTo(it) } }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        output.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        check(actual == "9f065fe6f2cab09fd48eaa580097293e077637ad53a5e89c5c58a36509386ac7") { "sherpa-onnx AAR checksum mismatch" }
    }
}
// mergeReleaseNativeLibs and mergeDebugNativeLibs extract jni libraries from
// the downloaded sherpa-onnx AAR, so declare the dependency explicitly
// instead of relying on the broad prefix rule below.
tasks.matching { it.name == "mergeReleaseNativeLibs" || it.name == "mergeDebugNativeLibs" }
    .configureEach { dependsOn(downloadSherpaAar) }
tasks.configureEach {
    if (name.startsWith("compile") || name.startsWith("merge") || name.startsWith("process")) dependsOn(downloadSherpaAar)
}

dependencies {
    implementation(files(sherpaAar).builtBy(downloadSherpaAar))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.room:room-testing:2.7.2")

    debugImplementation("androidx.compose.ui:ui-tooling")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
