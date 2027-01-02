import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.xuanshi.mtk"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mtkclient.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 56
        versionName = "1.40.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        val releaseKeystore = rootProject.file("keystore/xuanshi-release.p12")
        if (releaseKeystore.isFile) {
            val override = Properties()
            val localProperties = rootProject.file("keystore.properties")
            if (localProperties.isFile) {
                localProperties.inputStream().use { override.load(it) }
            }
            create("official") {
                // Local release signing key (never committed). Overrides can be supplied
                // in keystore.properties or the XUANSHI_* environment variables below.
                storeFile = releaseKeystore
                storePassword = override.getProperty("storePassword")
                    ?: System.getenv("XUANSHI_STORE_PASSWORD") ?: "android"
                keyAlias = override.getProperty("keyAlias")
                    ?: System.getenv("XUANSHI_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = override.getProperty("keyPassword")
                    ?: System.getenv("XUANSHI_KEY_PASSWORD") ?: "android"
                storeType = override.getProperty("storeType") ?: "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            // A clean checkout has no private keystore (keystore/ is ignored). In that
            // case fall back to the Android debug key so assembleRelease still produces
            // an installable APK. Release with the real key whenever keystore/ exists.
            signingConfig = if (signingConfigs.findByName("official") != null) {
                signingConfigs.getByName("official")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // MagiskBoot/Magisk helpers must be extracted to nativeLibraryDir to be executable.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/DEPENDENCIES",
            "/META-INF/LICENSE.md",
            "/META-INF/LICENSE.txt",
            "/META-INF/NOTICE.md",
            "/META-INF/NOTICE.txt",
        )
    }

    androidResources {
        noCompress += listOf("bin", "img")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.addAll("-Xjvm-default=all")
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Direct adbd client with Android 11+ TLS/SPAKE2 pairing, sync push and streaming install.
    implementation("com.flyfishxu:kadb:2.1.5")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
