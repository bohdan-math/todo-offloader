pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.9.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "todo-offloader"

include(":shared", ":backend", ":android")
project(":shared").projectDir = file("modules/shared")
project(":backend").projectDir = file("modules/backend")
project(":android").projectDir = file("modules/android")
