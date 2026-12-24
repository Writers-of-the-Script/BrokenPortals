import net.neoforged.moddevgradle.internal.RunGameTask
import net.thebrokenscript.gradle.excludeMergeableResources
import org.gradle.kotlin.dsl.withType

plugins {
    id("tbs-base")
    id("net.neoforged.moddev")
}

neoForge {
    enable {
        neoFormVersion = "minecraft_version"() + "-" + "neoform_version"()
        setDisableRecompilation(System.getenv("CI") == "true")
    }

    parchment {
        mappingsVersion = "parchment_version"()
        minecraftVersion = "minecraft_version"()
    }

    addModdingDependenciesTo(sourceSets.test.get())
}

tasks.withType<RunGameTask>().configureEach {
    javaLauncher = javaToolchains.launcherFor(::configureJava)
}

excludeMergeableResources()

dependencies {
    compileOnly("net.fabricmc:sponge-mixin:${"mixin_version"()}")
    compileOnly("io.github.llamalad7:mixinextras-common:${"mixinextras_version"()}")
    compileOnly("software.bernie.geckolib:geckolib-common-${"minecraft_version"()}:${"geckolib_version"()}")
}

private operator fun String.invoke() = prop(this)
