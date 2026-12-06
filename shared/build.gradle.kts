plugins {
    id("com.android.library")
}

android {
    namespace = "com.solutions5060.aria.shared"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
    // HTTP client for the PBX API
    api("com.squareup.okhttp3:okhttp:5.5.1")
    // Number formatting (the JVM artifact: formatting logic is unit-tested on the JVM)
    api(libs.libphonenumber)
    api(libs.kotlinx.coroutines.core)
    // Background retries of removing a device from the PBX (one Worker, used by the phone and the watch)
    implementation(libs.work.runtime.ktx)

    implementation("org.json:json:20260814")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("androidx.core:core-ktx:1.15.0")

    testImplementation("junit:junit:4.13.2")
    // The android.jar stubs throw for org.json; tests need the real thing.
    testImplementation("org.json:json:20260814")
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
