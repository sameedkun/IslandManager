import java.util.Properties

plugins {
    id("com.android.application")
}

// Signing: local builds read keystore.properties (git-ignored); CI reads environment
// variables filled from GitHub secrets. Both use the same key, so any APK can update
// any other. Without either, builds fall back to the default debug key.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(prop: String, env: String): String? =
    keystoreProps.getProperty(prop) ?: System.getenv(env)

val releaseStoreFile = signingValue("storeFile", "SIGNING_STORE_FILE")

android {
    namespace = "dev.islandmanager"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.islandmanager"
        minSdk = 34
        targetSdk = 36
        versionCode = 5
        versionName = "2.0"
    }

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = signingValue("storePassword", "SIGNING_STORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "SIGNING_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        val signing = signingConfigs.findByName("release")
        getByName("debug") {
            if (signing != null) signingConfig = signing
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signing ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
