plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.gungun.music"
    // Dependencies (navigation-compose 2.10.2, material3 1.5.0) require
    // compileSdk 37; target stays 36 until device QA on Android 37.
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.gungun.music"
        minSdk = 26
        targetSdk = 36
        versionCode = 22
        versionName = "2.8.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
        val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        val keyAliasEnv = System.getenv("ANDROID_KEY_ALIAS")
        val keyPasswordEnv = System.getenv("ANDROID_KEY_PASSWORD")
        val hasReleaseSigning = !keystorePath.isNullOrBlank() &&
            !keystorePassword.isNullOrBlank() &&
            !keyAliasEnv.isNullOrBlank() &&
            !keyPasswordEnv.isNullOrBlank() &&
            file(keystorePath).isFile

        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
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
    // Shared platform-independent core (Phase 1 module split)
    implementation(project(":core"))

    // Core & Lifecycle
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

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

    // JSON serialization
    implementation(libs.gson)

    // Coil 3
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Echo common extension API (lets Stereo load Echo-style .eapk extensions)
    implementation(libs.echo.common)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Unit Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Phase 1: CI runs testDebugUnitTest; make it also run the :core tests.
tasks.matching { it.name == "testDebugUnitTest" }.configureEach {
    dependsOn(project(":core").tasks.named("test"))
}


tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
    addTestListener(object : org.gradle.api.tasks.testing.TestListener {
        override fun beforeSuite(desc: org.gradle.api.tasks.testing.TestDescriptor) {}
        override fun beforeTest(desc: org.gradle.api.tasks.testing.TestDescriptor) {}
        override fun afterTest(
            desc: org.gradle.api.tasks.testing.TestDescriptor,
            result: org.gradle.api.tasks.testing.TestResult
        ) {
            if (result.resultType == org.gradle.api.tasks.testing.TestResult.ResultType.FAILURE) {
                val msg = generateSequence(result.exception as Throwable?) { it.cause }
                    .mapNotNull { it.message }
                    .joinToString(" | ")
                    .take(1200)
                    .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
                println("::error::TEST_FAILED ${desc.className}.${desc.name} $msg")
            }
        }
        override fun afterSuite(
            desc: org.gradle.api.tasks.testing.TestDescriptor,
            result: org.gradle.api.tasks.testing.TestResult
        ) {
            if (desc.parent == null && result.failedTestCount > 0) {
                println("::error::TEST_FAILURES failed=${result.failedTestCount} total=${result.testCount}")
            }
        }
    })
}

val diagnoseKotlin = tasks.register("diagnoseKotlin") {
    doLast {
        val roots = listOf(layout.buildDirectory.get().asFile, File(System.getProperty("user.home"), ".kotlin"))
        var printed = 0
        roots.forEach { root ->
            if (!root.exists()) return@forEach
            root.walkTopDown()
                .filter { it.isFile && it.length() in 1..2_000_000 && (it.extension in setOf("log", "txt", "json")) }
                .forEach { file ->
                    runCatching {
                        file.readLines().forEach { line ->
                            if (printed < 40 && (line.startsWith("e:") || line.contains(": error:") || line.contains("error: "))) {
                                val clean = line.take(1500).replace("%", "%25")
                                println("::error::DIAG ${file.name} $clean")
                                printed++
                            }
                        }
                    }
                }
        }
        println("::error::DIAG_DONE printed=$printed")
    }
}
tasks.named("compileDebugKotlin") { finalizedBy(diagnoseKotlin) }
