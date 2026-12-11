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

rootProject.name = "android-app-studio"

// One module per app. Add a line here when you add an app under apps/.
include(":apps:hello")
include(":apps:swappuzzle")
include(":apps:eightball")
include(":apps:irontide")
include(":apps:emberonyx")
include(":apps:tessera")
include(":apps:wordhoard")
