import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release key lives outside the repository. Without it, release builds use the local debug key.
val signingDir = file(System.getenv("HERTZDECK_SIGNING") ?: "$rootDir/../HertzDeck-signing")
val signingProps = Properties().apply {
    signingDir.resolve("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.hertzdeck"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.hertzdeck"
        // Android only lets apps targeting API 22 or lower write vendor keys such as
        // peak_refresh_rate to Settings.System. Raising this breaks refresh rate control.
        minSdk = 22
        targetSdk = 22
        versionCode = 1
        versionName = "1.0.0"
    }
    signingConfigs {
        if (!signingProps.isEmpty) create("release") {
            storeFile = signingDir.resolve(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
            enableV3Signing = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { 
        unitTests.isIncludeAndroidResources = true
        unitTests.all { t -> System.getenv("SHOTS")?.let { t.systemProperty("shots", it) } }
    }
    lint {
        // ExpiredTargetSdkVersion: see targetSdk above; this app cannot ship on Google Play.
        // ProduceStateDoesNotAssignValue: false positive on "value = withContext(...)".
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi", "ProduceStateDoesNotAssignValue")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    compileOnly(project(":xposed-stubs"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
