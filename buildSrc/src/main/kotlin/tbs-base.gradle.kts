import net.thebrokenscript.gradle.exclusiveMaven
import net.thebrokenscript.gradle.maven
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("java")
    id("idea")
    id("tbs-opt")
    id("io.kotest")

    kotlin("jvm")
    kotlin("plugin.serialization")
    kotlin("plugin.allopen")

    id("org.jetbrains.kotlinx.benchmark")
}

idea.module {
    isDownloadSources = true
    isDownloadJavadoc = true
}

version = build.version
group = "mod_group_id"()

repositories {
    flatDir {
        dirs("$rootDir/libs")
    }
    exclusiveMaven(
        name = "RyanHCode Maven",
        url = "https://maven.ryanhcode.dev/releases"
    ) {
        includeGroupAndSubgroups("dev.ryanhcode")
        includeGroupAndSubgroups("dev.eriksonn")
        includeGroupAndSubgroups("dev.simulated_team")
        includeGroupAndSubgroups("foundry.imguimc")
    }

    // Sable depends on Create apparently
    exclusiveMaven(
        name = "Create Maven",
        url = "https://maven.createmod.net/"
    ) {
        includeGroupAndSubgroups("net.createmod")
        includeGroupAndSubgroups("com.simibubi.create")
        includeGroupAndSubgroups("dev.engine-room")
    }

    // Aeronautics depends on Curios
    exclusiveMaven(
        name = "theillusivec4 Maven",
        url = "https://maven.theillusivec4.top/"
    ) {
        includeGroupAndSubgroups("top.theillusivec4")
    }

    // Aeronautics depends on CC
    exclusiveMaven(
        name = "squiddev maven",
        url = "https://maven.squiddev.cc"
    ) {
        includeGroupAndSubgroups("cc.tweaked")
    }

    exclusiveMaven(
        name = "tom5454's Maven",
        url = "https://raw.githubusercontent.com/tom5454/maven/main",
    ) {
        includeGroupAndSubgroups("com.tom5454")
    }

    exclusiveMaven(
        name = "WorldEdit Maven",
        url = "https://maven.enginehub.org/repo/"
    ) {
        includeGroupAndSubgroups("com.sk89q")
    }

    exclusiveMaven(
        name = "Figura Maven",
        url = "https://maven.figuramc.org/releases"
    ) {
        includeGroupAndSubgroups("org.figuramc")
    }

    exclusiveMaven(
        name = "WispForest - Releases",
        url = "https://maven.wispforest.io/releases"
    ) {
        includeGroupAndSubgroups("io.wispforest")
    }

    exclusiveMaven(name = "su5ed's Maven", url = "https://maven.su5ed.dev/releases/") {
        includeGroupAndSubgroups("org.sinytra")
    }

    exclusiveMaven(
        name = "GeckoLib",
        url = "https://dl.cloudsmith.io/public/geckolib3/geckolib/maven"
    ) {
        includeGroupAndSubgroups("software.bernie.geckolib")
    }

    exclusiveMaven(
        name = "TerraformersMC - Releases",
        url = "https://maven.terraformersmc.com/releases"
    ) {
        includeGroupAndSubgroups("com.terraformersmc")
    }

    exclusiveMaven(
        name = "Sleeping Town - EMI",
        url = "https://repo.sleeping.town/"
    ) {
        includeGroupAndSubgroups("dev.emi")
    }

    exclusiveMaven(
        name = "devOS - Snapshots",
        url = "https://mvn.devos.one/snapshots"
    ) {
        includeGroupAndSubgroups("io.github.fabricators_of_create")
        includeGroup("com.tterrag.registrate")
    }

    exclusiveMaven(
        name = "Modrinth",
        url = "https://api.modrinth.com/maven"
    ) {
        includeGroup("maven.modrinth")
    }

    exclusiveMaven(
        name = "Curse Maven",
        url = "https://cursemaven.com"
    ) {
        includeGroupAndSubgroups("curse.maven")
    }

    exclusiveMaven(
        name = "Fuzs",
        url = "https://raw.githubusercontent.com/Fuzss/modresources/main/maven"
    ) {
        includeGroupAndSubgroups("fuzs")
    }

    exclusiveMaven(
        name = "Bawnorton",
        url = "https://maven.bawnorton.com/releases"
    ) {
        includeGroupAndSubgroups("com.github.bawnorton")
    }

    exclusiveMaven(
        name = "Jitpack",
        url = "https://jitpack.io"
    ) {
        includeGroup("com.github.Chocohead")
        includeGroupAndSubgroups("com.github.Elenterius")
    }

    exclusiveMaven(
        name = "Shedaniel",
        url = "https://maven.shedaniel.me"
    ) {
        includeGroupAndSubgroups("me.shedaniel")
    }

    exclusiveMaven(
        name = "Architectury",
        url = "https://maven.architectury.dev"
    ) {
        includeGroupAndSubgroups("dev.architectury")
    }

    exclusiveMaven(
        name = "RedlanceMinecraft",
        url = "https://repo.redlance.org/public"
    ) {
        includeGroupAndSubgroups("com.zigythebird")
    }

    maven("https://maven.thebrokenscript.net/hidden-snapshots")
    maven("https://maven.thebrokenscript.net/releases")

    maven(
        name = "BlameJared",
        url = "https://maven.blamejared.com"
    )

    maven(
        name = "caffeinemcRepositoryReleases",
        url = "https://maven.caffeinemc.net/releases"
    )

    maven(
        name = "twelveiterations",
        url = "https://maven.twelveiterations.com/repository/maven-public/"
    ) {
        includeGroup("net.blay09.mods")
    }

    maven(
        name = "org.confluenceReleases",
        url = "https://maven.confluence.ink/releases"
    )

    maven(
        name = "org.confluenceSnapshots",
        url = "https://maven.confluence.ink/snapshots"
    )

    maven("https://maven.covers1624.net/")

    maven("https://registry.somethingcatchy.net/repository/maven-public/") {
        content { includeGroup("net.mehvahdjukaar") }
    }

    exclusiveMaven(
        name = "TBS Snapshots",
        url = "https://maven.thebrokenscript.net/snapshots"
    ) {
        includeGroupAndSubgroups("net.thebrokenscript")
    }

    mavenCentral()
    mavenLocal()
}

kotlin {
    jvmToolchain(::configureJava)
    compilerOptions.languageVersion = KotlinVersion.KOTLIN_2_5
    compilerOptions.freeCompilerArgs.addAll(
        listOf("-Xcompanion-blocks-and-extensions", "-Xfull-value-classes")
    )
    // unneeded in kotlin 2.5
    //compilerOptions.freeCompilerArgs.add("-Xcontext-parameters")
}

java {
    withSourcesJar()
    toolchain(::configureJava)
}

dependencies {
    testImplementation("io.kotest:kotest-framework-engine:${"kotest_version"()}")
    testImplementation("io.kotest:kotest-runner-junit5:${"kotest_version"()}")
    testImplementation("org.jetbrains.kotlinx:kotlinx-benchmark-runtime:${"kotlin_bench_version"()}")
}

benchmark {
    targets {
        register("test")
    }
}

allOpen {
    annotation("org.openjdk.jmh.annotations.State")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    includeEmptyDirs = false
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.test {
    environment("TEST_ENV", "true")
}

tasks.jar {
    from(rootProject.file("LICENSE")) {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
}

tasks.named<Jar>("sourcesJar") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

private operator fun String.invoke() = prop(this)