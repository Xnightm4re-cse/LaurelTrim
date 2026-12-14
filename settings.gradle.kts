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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Laurel & Trim"
include(":app", ":LaurelTrimCustomer", ":LaurelTrimManagement", ":core")
project(":app").projectDir = file("app")
project(":LaurelTrimCustomer").projectDir = file("app")
project(":LaurelTrimManagement").projectDir = file("apps/management")
 
