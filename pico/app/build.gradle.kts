import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose.compiler)
}

val spatialBridgeEnabled = providers.gradleProperty("kazumiSpatialBridge").orNull == "true"
val webDavFixtureEnabled = spatialBridgeEnabled && providers.gradleProperty("kazumiWebDavFixture").orNull == "true"
val anime4kAssets = layout.buildDirectory.dir("generated/anime4kAssets")
val syncAnime4kAssets = tasks.register<Sync>("syncAnime4kAssets") {
    from(rootProject.file("../assets/shaders")) {
        include("Anime4K_*.glsl", "LICENSE")
        into("shaders")
    }
    into(anime4kAssets)
}

android {
    namespace = "com.example.kazumispatial.p66caffa2"
    compileSdk = if (spatialBridgeEnabled) 36 else 35

    defaultConfig {
        applicationId = "com.example.kazumispatial.p66caffa2"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
    }

    buildTypes {
        debug {
            if (webDavFixtureEnabled) applicationIdSuffix = ".webdavfixture"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        val javaVersion = if (spatialBridgeEnabled) JavaVersion.VERSION_17 else JavaVersion.VERSION_11
        sourceCompatibility = javaVersion
        targetCompatibility = javaVersion
    }
    buildFeatures {
        compose = true
    }
    androidResources {
        noCompress += "tflite"
    }
    sourceSets.named("main") { assets.srcDir(anime4kAssets) }
    if (spatialBridgeEnabled) {
        sourceSets.named("main") {
            java.srcDirs("src/spatialBridge/java", "../../spatial_bridge/generated/kotlin")
            res.srcDir("src/spatialBridge/res")
        }
        listOf("debug", "release").forEach { buildType ->
            sourceSets.named(buildType) {
                manifest.srcFile("src/spatialBridge/AndroidManifest.xml")
            }
        }
        sourceSets.named("debug") {
            res.srcDir("src/spatialBridgeDebug/res")
        }
    } else {
        sourceSets.named("main") {
            java.srcDir("src/standalone/java")
        }
    }
}

tasks.named("preBuild").configure { dependsOn(syncAnime4kAssets) }

if (webDavFixtureEnabled) {
    androidComponents {
        beforeVariants(selector().withBuildType("release")) { variant ->
            variant.enable = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(if (spatialBridgeEnabled) JvmTarget.JVM_17 else JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
    if (spatialBridgeEnabled) {
        implementation("com.example.kazumispatial.spatial_bridge:flutter_release:1.0")
    }
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
