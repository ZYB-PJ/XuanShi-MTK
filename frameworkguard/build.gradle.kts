plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.xuanshi.mtk.guard"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.xuanshi.mtk.guard"
        minSdk = 31
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("official") {
            storeFile = rootProject.file("keystore/xuanshi-release.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("official")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // This module is pure Java and deliberately excludes Kotlin stdlib; lint's own Kotlin
    // analysis cannot run without it. The main app's release build still runs lintVital.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // Provided by LSPosed's LibXposed 102 runtime. Never package API classes in the APK.
    compileOnly("io.github.libxposed:api:102.0.0")
}

// AGP's built-in Kotlin adds kotlin-stdlib to every module, but this module is pure Java.
// Excluding it keeps the framework APK small enough to embed in the boot-ramdisk payload.
configurations.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}
