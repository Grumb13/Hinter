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
        applicationId = "dev.grumb13.hinter"
        minSdk = 29
        targetSdk = 36
        versionCode = 72
        versionName = "1.6.0"

        resValue("string", "app_name", "Hinter")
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
            resValue("string", "app_name", "Hinter Debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
}

dependencies {
    constraints {
        implementation("com.google.errorprone:error_prone_annotations:2.50.0") {
            because("Align transitive error_prone_annotations to cached 2.50.0 after removing unused gson")
        }
    }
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
