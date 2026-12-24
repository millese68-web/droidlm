pluginManagement {
    repositories {
        google()
        // Use Google's Maven Central mirror first to reduce transient Central rate-limit failures.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Use Google's Maven Central mirror first to reduce transient Central rate-limit failures.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}

rootProject.name = "DroidLM"
include(":app")
include(":sherpaParakeetPack")
include(":driveStub")
include(":docsStub")
include(":sheetsStub")
