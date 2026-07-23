pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
        maven("https://jitpack.io") {
            name = "JitPackSherpaOnnx"
            content {
                includeModule("com.github.k2-fsa", "sherpa-onnx")
            }
        }
    }
}

rootProject.name = "ai-water-bar-android"

include(
    ":app",
    ":core:domain",
    ":core:contracts",
    ":core:storage",
    ":core:gateway",
    ":feature:stage",
    ":feature:conversation",
    ":hardware:dock",
    ":benchmark",
    ":test:backup-probe",
)
