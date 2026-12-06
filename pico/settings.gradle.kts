pluginManagement {
    if (providers.gradleProperty("kazumiSpatialBridge").orNull == "true") {
        resolutionStrategy {
            eachPlugin {
                if (requested.version != null) {
                    when (requested.id.id) {
                        "org.jetbrains.kotlin.android", "org.jetbrains.kotlin.plugin.compose" ->
                            useVersion("2.4.20")
                    }
                }
            }
        }
    }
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
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (providers.gradleProperty("kazumiSpatialBridge").orNull == "true") {
            val aarBuild = if (providers.gradleProperty("kazumiWebDavFixture").orNull == "true") {
                "webdav-fixture/host"
            } else {
                "host"
            }
            maven {
                name = "KazumiSpatialBridge"
                url = uri(file("../spatial_bridge/build/$aarBuild/outputs/repo"))
            }
            val flutterStorage = providers.environmentVariable("FLUTTER_STORAGE_BASE_URL")
                .getOrElse("https://storage.googleapis.com")
            maven {
                name = "FlutterEngine"
                url = uri("${flutterStorage.trimEnd('/')}/download.flutter.io")
                content { includeGroup("io.flutter") }
            }
        }
        google()
        mavenCentral()
        maven {
            url = uri("https://artifact.bytedance.com/repository/Volcengine")
            name = ""
        }
    }
}

rootProject.name = "KazumiSpatial"

include(":app")
