import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.util.*

plugins {
    idea
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(25)
    compilerOptions.languageVersion = KotlinVersion.KOTLIN_2_5
    compilerOptions.freeCompilerArgs.add("-Xcontext-parameters")
}

idea.module.isDownloadSources = true

repositories {
    mavenCentral()
    gradlePluginPortal()
    maven("https://maven.neoforged.net/releases")
    maven("https://maven.fabricmc.net")
    maven("https://maven.taumc.org/releases")
}

fun DependencyHandler.plugin(id: String, version: String) = implementation("$id:$id.gradle.plugin:$version")

val rootProperties = Properties().apply {
    rootDir.resolve("../gradle.properties")
        .inputStream()
        .use { load(it) }
}

operator fun String.invoke(): String =
    providers.gradleProperty(this).orNull
        ?: rootProperties.getProperty(this)
        ?: error("Property '$this' not found")

dependencies {
    implementation("club.minnced:discord-webhooks:${"discord_webhooks_version"()}")

    plugin("org.jetbrains.kotlin.jvm", "kotlin_version"())
    plugin("org.jetbrains.kotlin.plugin.serialization", "kotlin_version"())
    plugin("org.jetbrains.kotlin.plugin.allopen", "kotlin_version"())

    plugin("org.jetbrains.dokka", "dokka_version"())
    plugin("org.jetbrains.dokka-javadoc", "dokka_version"())

    plugin("net.neoforged.moddev", "mdg_version"())
    plugin("net.fabricmc.fabric-loom-remap", "loom_version"())

    plugin("com.gradleup.shadow", "shadow_version"())

    plugin("io.kotest", "kotest_version"())

    plugin("org.jetbrains.kotlinx.benchmark", "kotlin_bench_version"())

//    plugin("dev.rdh.autojvm", "autojvm_version"())
}