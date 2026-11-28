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
        maven("https://maven.universablockchain.com/") {
            content {
                includeGroup("net.sergeych")
            }
        }
    }
}
rootProject.name = "GasTag"
include(":app", ":shared")
