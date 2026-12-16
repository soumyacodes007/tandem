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

rootProject.name = "tandem"

// Pure-Kotlin (JVM) modules hold everything that does not need Android, so they are fast to
// test on any machine. The app module adds the Android pieces on top.
include(":core:actions")
include(":core:agent")
include(":core:llm")
include(":app")
