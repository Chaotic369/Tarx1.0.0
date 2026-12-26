pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        ivy {   // sherpa-onnx ships its Android library only as a GitHub release file
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.k2fsa", "sherpa-onnx") }
        }
        maven { url = uri("https://jitpack.io"); content { includeGroupByRegex("com\\.github\\.[Tt]eam[Nn]ew[Pp]ipe.*") } }
    }
    // Fallback if tarx/gradle/ did not get uploaded
    if (!file("gradle/libs.versions.toml").exists()) {
        versionCatalogs { create("libs") { from(files("libs.versions.toml")) } }
    }
}
rootProject.name = "Tarx"
include(":app")
