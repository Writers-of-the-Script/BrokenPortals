import org.gradle.api.internal.FeaturePreviews.Feature

enableFeaturePreview(Feature.TYPESAFE_PROJECT_ACCESSORS.name)
enableFeaturePreview(Feature.STABLE_CONFIGURATION_CACHE.name)

pluginManagement {
    repositories {
        maven("https://maven.sinytra.org/")
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":", ":neoforge", ":fabric")

rootProject.name = "BrokenPortals"
