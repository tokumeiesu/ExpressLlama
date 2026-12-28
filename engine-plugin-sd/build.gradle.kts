plugins {
    alias(libs.plugins.android.application)
}

val sdBuildCode = (project.findProperty("sdBuild") as String?)?.toIntOrNull() ?: 1
val sdTag = (project.findProperty("sdTag") as String?) ?: "master"

android {
    namespace = "io.github.tokumeiesu.expressllama.engine.sd"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.tokumeiesu.expressllama.engine.sd"
        minSdk = 28
        targetSdk = 36
        versionCode = sdBuildCode
        versionName = sdTag

        ndk {
            abiFilters += "arm64-v8a"
        }

        manifestPlaceholders += mapOf(
            "sdTag" to sdTag,
            "sdBackends" to "vulkan,cpu",
        )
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

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}
