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
        // sherpa-onnx Android AAR is published via JitPack.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "roadhouse-overlay-groq"
include(":app")
