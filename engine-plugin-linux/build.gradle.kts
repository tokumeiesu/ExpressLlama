plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val pluginVersionCode = (project.findProperty("linuxPluginBuild") as String?)?.toIntOrNull() ?: 1
val pluginVersionName = (project.findProperty("linuxPluginTag") as String?) ?: "0.1.0"

android {
    namespace = "io.github.tokumeiesu.expressllama.engine.linux"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.tokumeiesu.expressllama.engine.linux"
        minSdk = 28
        targetSdk = 36
        versionCode = pluginVersionCode
        versionName = pluginVersionName

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val ksPath = System.getenv("KEYSTORE_PATH")
            signingConfig = if (!ksPath.isNullOrBlank()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}
