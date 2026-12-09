pluginManagement {
    // The Compose plugin marker is POM-only. Resolve its published implementation
    // directly at the requested version; avoid probing a nonexistent marker JAR
    // (repeated Maven Central 429s in screenshot and instrumentation runtime).
    resolutionStrategy {
        eachPlugin {
            val version = requested.version
            if (requested.id.id == "org.jetbrains.kotlin.plugin.compose" && version != null) {
                useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:$version")
            }
        }
    }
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
        exclusiveContent {
            forRepository {
                maven { url = uri("https://jitpack.io") }
            }
            filter {
                includeModule("cz.adaptech.tesseract4android", "tesseract4android")
            }
        }
    }
}

rootProject.name = "MyFinHub-Android"
include(":app")
include(":benchmark")
