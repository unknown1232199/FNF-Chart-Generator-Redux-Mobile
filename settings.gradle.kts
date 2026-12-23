pluginManagement {
    repositories {
        google()
        // Alternate Maven Central endpoint helps avoid transient throttling on repo.maven.apache.org.
        maven { url = uri("https://repo1.maven.org/maven2") }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Keep a second Central endpoint available before the default endpoint.
        maven { url = uri("https://repo1.maven.org/maven2") }
        mavenCentral()
    }
}

rootProject.name = "FNFChartGenerator"
include(":app")
