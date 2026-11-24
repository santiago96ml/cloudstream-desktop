pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "cloudstream-desktop"

include(":library-jvm")
include(":android-stubs")
include(":storage")
include(":plugin-runtime")
include(":player")
include(":desktop-app")
