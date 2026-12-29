pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Tesseract4Android is only published on JitPack.
        maven("https://jitpack.io") {
            content { includeGroupByRegex("cz\\.adaptech.*") }
        }
    }
}
rootProject.name = "RareAnswers"
include(":app")
