import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// ── Version: single source of truth ─────────────────────────────────────────
// gradle.properties holds ariaVersionName / ariaVersionCode. A release build
// can override either with -PariaVersionCode=… without editing a file.
val ariaVersionName = providers.gradleProperty("ariaVersionName").get()
val ariaVersionCode = providers.gradleProperty("ariaVersionCode").get().toInt()

// ── Release signing (optional) ──────────────────────────────────────────────
// Read from a gitignored keystore.properties at the repo root, or from the
// ARIA_KEYSTORE_* environment variables (env wins). With neither present the
// release build stays unsigned, which is what Play App Signing uploads expect
// to be signed later with the upload key. See README "Release signing".
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(prop)?.takeIf { it.isNotBlank() }
val releaseStoreFile = signingValue("ARIA_KEYSTORE_FILE", "storeFile")
val releaseStorePassword = signingValue("ARIA_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("ARIA_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("ARIA_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it != null }

android {
    namespace = "com.solutions5060.aria.wear"
    compileSdk = 37

    defaultConfig {
        // Same package as the phone app: the watch app installs alongside it and
        // is signed with the same key.
        applicationId = "com.solutions5060.aria"
        minSdk = 33
        targetSdk = 36
        versionCode = ariaVersionCode
        versionName = ariaVersionName

        // The Rust core is built for these ABIs only; watches are ARM.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Ship the Rust core's symbol tables in the bundle so Play can
            // symbolicate native crashes (the .so in the APK stays stripped).
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // The UniFFI bindings, native libraries and audio bridge; exposes :shared via api
    implementation(project(":engine"))

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    debugImplementation(libs.wear.compose.ui.tooling)

    implementation(libs.activity.compose)
    // Firebase and Play services bring in Fragment 1.1 transitively; permission requests through
    // registerForActivityResult need 1.3 or later (the phone resolves 1.5.4 through AppCompat).
    implementation("androidx.fragment:fragment:1.5.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Firebase Cloud Messaging
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")

    // Data Layer (phone pairing), telecom, voice input, ongoing activity
    implementation(libs.play.services.wearable)
    implementation(libs.core.telecom)
    implementation(libs.wear.input)
    implementation(libs.wear.ongoing)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout.material3)
    implementation(libs.wear.complications.data.source.ktx)
    implementation(libs.concurrent.futures.ktx)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.json:json:20260814")

    testImplementation("junit:junit:4.13.2")
    // The android.jar stubs throw for org.json; tests need the real thing.
    testImplementation("org.json:json:20260814")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
