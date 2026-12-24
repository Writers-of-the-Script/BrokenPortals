import net.neoforged.moddevgradle.internal.RunGameTask
import net.thebrokenscript.gradle.mergeResources
import org.slf4j.event.Level

plugins {
    id("tbs-base")
    id("tbs-properties")
    id("net.neoforged.moddev")
}

val toolchain = javaToolchains.launcherFor(::configureJava)
val isJbr = toolchain.orNull?.metadata?.vendor == "JetBrains s.r.o."
val debugLogging = "tbs.debugLogging".propOr("true") == "true"
val mixinExport = "tbs.mixinExport".propOr("true") == "true"
val enhancedHotswap = "tbs.hotswap".propOr("true") == "true"
val isLoaderProject = "neoforge" in project.name

if (isJbr && enhancedHotswap) println("[Build] JBR detected! Enabling enhanced class redefinition...")

neoForge {
    enable {
        version = "minecraft_version"().removePrefix("1.") + "." + "neoforge_version"()
        isDisableRecompilation = System.getenv("CI") == "true"
    }

    parchment {
        mappingsVersion = "parchment_version"()
        minecraftVersion = "minecraft_version"()
    }

    runs {
        maybeRegister("client") {
            client()
            systemProperty("neoforge.enabledGameTestNamespaces", "mod_id"())
            systemProperty("neoforge.enableGameTest", "true")
            if (mixinExport) systemProperty("mixin.debug.export", "true")

            jvmArgument("-Xmx8G")

            if ("tbs.devLogin".propOr("") == "true") {
                devLogin = true
            }

            if ("renderdoc".propOr("") == "true") {
                environment("LD_PRELOAD", "/usr/lib/librenderdoc.so")
            }
        }

        maybeRegister("server") {
            server()
            programArgument("--nogui")
            systemProperty("neoforge.enabledGameTestNamespaces", "mod_id"())
        }

        maybeRegister("gameTestServer") {
            type = "gameTestServer"
            systemProperty("neoforge.enabledGameTestNamespaces", "mod_id"())
        }

        maybeRegister("data") {
            data()
            gameDirectory = file("run-data")

            programArguments.addAll(
                "--mod", "mod_id"(),
                "--all",
                "--output", parent!!.file("src/generated/resources/").absolutePath,
                "--existing", parent!!.file("src/main/resources/").absolutePath
            )
        }

        configureEach {
            systemProperty("forge.logging.markers", "REGISTRIES")
            logLevel = if (debugLogging) Level.DEBUG else Level.INFO

            if (enhancedHotswap) {
                jvmArgument("-XX:+AllowEnhancedClassRedefinition")
            }
        }
    }

    mods {
        maybeRegister("mod_id"()) {
            modSourceSets.add(sourceSets.main)

            if (isLoaderProject) {
                modSourceSets.add(project.parent!!.sourceSets.main)
            }
        }
    }
}

if (isLoaderProject) {
    val common = project.parent!!

    sourceSets.main {
        resources.srcDir("src/generated/resources")
        resources.srcDir(common.file("src/generated/resources"))
    }

    mergeResources(
        file("src/generated/resources"),
        common.file("src/generated/resources"),
        common.file("src/main/resources"),
        file("src/main/resources"),
    )
}

tasks.withType<RunGameTask>().configureEach {
    javaLauncher = toolchain
}

private operator fun String.invoke() = prop(this)
fun String.propOr(default: String) = propOr(this, default)
