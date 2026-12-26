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
    }
}

rootProject.name = "OpenWaterballoonDrop3"
include(":core", ":desktop")
// Explicit SDK-free builds also work on machines with a stale local.properties.
if (!providers.gradleProperty("desktopOnly").isPresent) include(":app")
