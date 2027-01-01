pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Diisi scripts/patch_youtubedl_aar.py (job release): runtime Python yang dirampingkan.
        maven { url = uri("build/local-maven") }
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "STREAMHUB"
include(":app")
