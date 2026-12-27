plugins {
    alias(libs.plugins.android.application)
}

val llamaBuildCode = (project.findProperty("llamaBuild") as String?)?.toIntOrNull() ?: 1
val llamaTag = (project.findProperty("llamaTag") as String?) ?: "b0"

android {
    namespace = "io.github.tokumeiesu.expressllama.engine.snapdragon"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.tokumeiesu.expressllama.engine.snapdragon"
        minSdk = 28
        targetSdk = 36
        versionCode = llamaBuildCode
        versionName = llamaTag

        ndk {
            abiFilters += "arm64-v8a"
        }

        manifestPlaceholders += mapOf(
            "engineVariant" to "snapdragon",
            "llamaTag" to llamaTag,
            "llamaBuild" to llamaBuildCode.toString(),
            "engineBackends" to "hexagon,opencl,cpu",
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
            // Mandatory so libllama_server.so and libggml-htp-v*.so are extracted
            // to read-only /data/app/.../lib/arm64/ for W^X-compliant execve() and ADSP_LIBRARY_PATH.
            useLegacyPackaging = true
            // Keep all upstream shared libraries intact (including HTP skeletons).
            keepDebugSymbols += "**/*.so"
        }
    }
}
