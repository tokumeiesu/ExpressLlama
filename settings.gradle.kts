pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ExpressLlama"

include(
    ":core-model",
    ":core-hf",
    ":core-agent",
    ":core-updater",
    ":core-runtime",
    ":engine-plugin-snapdragon",
    ":engine-plugin-vulkan",
    ":engine-plugin-linux",
    ":engine-plugin-sd",
    ":app",
)
