@file:Suppress("UnstableApiUsage")

import net.fabricmc.loom.configuration.classpathgroups.ExternalClasspathGroup
import net.fabricmc.loom.task.RunGameTask
import net.thebrokenscript.gradle.mergeResources
import net.thebrokenscript.gradle.parchment
import org.gradle.kotlin.dsl.withType

plugins {
    id("tbs-base")
    id("tbs-properties")
    id("net.fabricmc.fabric-loom-remap")
}

repositories.parchment()

val common = project.parent!!

loom {
    mods {
        maybeRegister("mod_id"()) {
            externalGroups.add(sourceSets.main.map { ExternalClasspathGroup(project.path, it.name) })
        }
    }

    runs {
        maybeRegister("client") {
            client()
        }

        maybeRegister("clientLogin") {
            client()
            programArguments.addAll("--launch_target", "net.fabricmc.loader.impl.launch.knot.KnotClient")
            mainClass.set("net.covers1624.devlogin.DevLogin")
        }

        maybeRegister("server") {
            server()
        }
    }
}

tasks.withType<RunGameTask>().configureEach {
    javaLauncher = javaToolchains.launcherFor(::configureJava)
}

sourceSets.main {
    resources.srcDir(common.file("src/main/resources"))
    resources.srcDir(common.file("src/generated/resources"))
}

mergeResources(
    file("src/generated/resources"),
    common.file("src/generated/resources"),
    common.file("src/main/resources"),
    file("src/main/resources"),
)

fabricApi.configureDataGeneration {
    modId = "mod_id"()
    client = true
    outputDirectory = file("src/generated/resources")
}

loom.runs.named("datagen").configure {
    client()
    jvmArguments.add("-Dfabric-api.datagen.modid=${"mod_id"()}")
    jvmArguments.add("-Dfabric-api.datagen.output-dir=${file("src/generated/resources").absolutePath}")
    jvmArguments.add("-Dporting_lib.datagen.existing_resources=${common.file("src/main/resources")}")
}

configurations.named("runtimeClasspath") {
    resolutionStrategy.force("net.fabricmc:sponge-mixin:${"mixin_version"()}")
}

dependencies {
    minecraft("com.mojang:minecraft:${"minecraft_version"()}")

    mappings(loom.layered {
        officialMojangMappings()
        parchment("org.parchmentmc.data:parchment-${"minecraft_version"()}:${"parchment_version"()}@zip")
    })

    modApi("net.fabricmc:fabric-loader:${"fabric_loader_version"()}")
    modApi("net.fabricmc.fabric-api:fabric-api:${"fabric_api_version"()}+${"minecraft_version"()}")

    localRuntime("net.covers1624:DevLogin:0.1.0.5")
}

ext["mod_authors"] = "mod_authors"().split(",")
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .joinToString("\",\"")

private operator fun String.invoke() = prop(this)
