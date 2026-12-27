import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The signing keys stay out of the source. Updates install over the app only when signed with the same key.
val key = Properties().apply { rootProject.file("keystore/key.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val uploadKey = Properties().apply { rootProject.file("keystore/play-upload.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "app.phony"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.phony"
        minSdk = 29
        targetSdk = 36
        versionCode = 9
        versionName = "0.8"
    }
    signingConfigs {
        if (key.isNotEmpty()) create("release") {
            storeFile = rootProject.file("keystore/phony.jks")
            storePassword = key.getProperty("password")
            keyAlias = "phony"
            keyPassword = key.getProperty("password")
        }
        if (uploadKey.isNotEmpty()) create("upload") {
            storeFile = rootProject.file("keystore/play-upload.jks")
            storePassword = uploadKey.getProperty("password")
            keyAlias = "upload"
            keyPassword = uploadKey.getProperty("password")
        }
    }
    // One source, two apps. "own" is the full one, installed from its APK. "play" follows Google Play's rules for phone apps.
    flavorDimensions += "store"
    productFlavors {
        create("own") { isDefault = true; buildConfigField("boolean", "PLAY", "false"); signingConfig = signingConfigs.findByName("release") }
        create("play") { applicationId = "app.phony.dialer"; buildConfigField("boolean", "PLAY", "true"); signingConfig = signingConfigs.findByName("upload") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "3g"; it.maxParallelForks = 2; it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2"); it.systemProperty("roborazzi.test.record", "true") } } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.50.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
