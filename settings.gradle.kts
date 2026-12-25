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
        // InnerTubeX and NewPipeExtractor are published via JitPack.
        maven("https://jitpack.io")
    }
}

rootProject.name = "BitChordMinimal"
include(":shared")
include(":app")
