pluginManagement {
    // Both Kotlin plugin markers are POM-only. Resolve their published implementations
    // directly at the requested version; avoid probing nonexistent marker JARs
    // (repeated Maven Central 429s in screenshot and instrumentation runtime).
    resolutionStrategy {
        eachPlugin {
            val version = requested.version
            if (version != null) {
                when (requested.id.id) {
                    "org.jetbrains.kotlin.plugin.compose" ->
                        useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:$version")
                    "org.jetbrains.kotlin.plugin.serialization" ->
                        useModule("org.jetbrains.kotlin:kotlin-serialization:$version")
                }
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
