plugins {
    alias(libs.plugins.android.application)
}

val customDebugKeystore = System.getenv("HINTER_DEBUG_KEYSTORE")
    ?.takeIf { it.isNotBlank() }
    ?.let(::file)

val releaseKeystorePath = System.getenv("HINTER_RELEASE_KEYSTORE")?.takeIf { it.isNotBlank() }
val releaseStorePassword = System.getenv("HINTER_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("HINTER_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("HINTER_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = releaseKeystorePath != null &&
    file(releaseKeystorePath).isFile &&
    !releaseStorePassword.isNullOrEmpty() &&
    !releaseKeyAlias.isNullOrEmpty() &&
    !releaseKeyPassword.isNullOrEmpty()
val signReleaseWithDebug = providers.gradleProperty("signReleaseWithDebug").orNull == "true"

android {
    namespace = "dev.grumb13.hinter"
    compileSdk = 37

    buildFeatures {
        aidl = true
        resValues = true
    }

    lint {
        // Offline builds do not cache com.android.tools.lint:lint-gradle; keep release lint active online.
        checkReleaseBuilds = !gradle.startParameter.isOffline
    }

    defaultConfig {
        applicationId = "dev.grumb13.elsewhere"
        minSdk = 29
        targetSdk = 37
        versionCode = 103
        versionName = "2.0.0"

        resValue("string", "app_name", "Elsewhere")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            if (customDebugKeystore != null && customDebugKeystore.isFile) {
                storeFile = customDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "app_name", "Elsewhere Debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // CI snapshots (manual release-workflow runs) mark their versionName so
            // they cannot be mistaken for the tagged release with the same versionCode.
            providers.gradleProperty("hinterVersionSuffix").orNull
                ?.takeIf { it.isNotBlank() }
                ?.let { versionNameSuffix = it }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else if (signReleaseWithDebug) {
                signingConfig = signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    sourceSets {
        getByName("main") {
            aidl.directories.add("aidl")
        }
    }

    // No Google-encrypted dependency block in the APK: it serves only Play, and
    // F-Droid/IzzyOnDroid and reproducibility checks flag it.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.shizuku)
    implementation(libs.shizukuProvider)
    implementation(libs.hiddenApi)
    implementation(libs.dynamicanimation)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
