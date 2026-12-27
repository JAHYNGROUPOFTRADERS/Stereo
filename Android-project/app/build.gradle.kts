plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Release signing is sourced only from environment variables (GitHub Secrets in CI).
// When any value is absent the release build stays unsigned so CI/local
// assembleRelease still works; see docs/RELEASE_SIGNING.md. Never commit a
// keystore or password to this repository.
val stereoKeystorePath = System.getenv("STEREO_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val stereoKeystorePassword = System.getenv("STEREO_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val stereoKeyAlias = System.getenv("STEREO_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val stereoKeyPassword = System.getenv("STEREO_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = listOf(
    stereoKeystorePath, stereoKeystorePassword, stereoKeyAlias, stereoKeyPassword
).all { it != null }

android {
    namespace = "com.gungun.music"
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "com.gungun.music"
        minSdk = 26
        targetSdk = 37
        versionCode = 21
        versionName = "2.7.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(stereoKeystorePath!!)
                storePassword = stereoKeystorePassword
                keyAlias = stereoKeyAlias
                keyPassword = stereoKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:2.3.20",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.3.20",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.3.20",
            "org.jetbrains.kotlin:kotlin-stdlib-common:2.3.20"
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Core & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // AndroidX Media3
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Navigation Compose
    implementation(libs.androidx.navigation.compose)

    // Kotlin Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // Gson (used directly by SecureCredentialStore; previously only transitive via Retrofit)
    implementation(libs.gson)

    // Coil 3
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Echo common extension API (lets Stereo load Echo-style .eapk extensions)
    implementation("dev.brahmkshatriya.echo:common-android:1.0.0")

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Unit Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
