import net.thebrokenscript.gradle.DiscordPublish

plugins {
    id("tbs-publish")
    id("tbs-neoforge")
    id("shadow-parent")

    id("org.sinytra.adapter.userdev") version "1.2.1-SNAPSHOT"
}

base.archivesName = "brokenportals-neoforge"

neoForge.runs.configureEach {
    ideName = "Portals NeoForge - $name"
}

// Portals Compat finalized for Sable 2.0.7
val testingSableCompat = false

// Portals Compat finalized for DH 3.5.0
val testingDHCompat = false

val disableSodium = false

dependencies {
    api(rootProject)

    jarJar(implementation("net.thebrokenscript:brokencore-neoforge:${"brokencore_version"()}")!!)

    annotationProcessor("io.github.llamalad7:mixinextras-neoforge:0.5.3")
    annotationProcessor("com.github.bawnorton.mixinsquared:mixinsquared-neoforge:0.3.3")

    runtimeOnly("maven.modrinth:jade:${"jade_neo"()}")

    compileOnly("dev.ryanhcode.sable-companion:sable-companion-common-${"minecraft_version"()}:${"sable_companion_version"()}")

    // zume
    runtimeOnly("maven.modrinth:zume:1.2.0")

    if (!testingSableCompat) {
        // needed for axiom
        clientAdditionalRuntimeClasspath("org.sinytra:connector:2.0.0-beta.17+1.21.1")
        runtimeOnly("org.sinytra.forgified-fabric-api:forgified-fabric-api:0.116.15+2.3.6+1.21.1")
        runtimeOnly("maven.modrinth:N6n5dqoA:vHcXJQqi")
    }

    if (!disableSodium) {
        clientAdditionalRuntimeClasspath("net.caffeinemc:sodium-neoforge:${"sodium_version"()}+mc1.21.1") { isTransitive = false }
    }
//    runtimeOnly("maven.modrinth:iris:1.8.14-beta.1+1.21.1-neoforge")

    // minimap mods
//    runtimeOnly("curse.maven:xaeros-minimap-263420:7598595")
//    runtimeOnly("curse.maven:xaeros-world-map-317780:7598481")
//    runtimeOnly("curse.maven:journeymap-32274:7585641")

    // recipe viewers
//    runtimeOnly("mezz.jei:jei-${"minecraft_version"()}-neoforge:${"jei_version"()}")
//    runtimeOnly("me.shedaniel:RoughlyEnoughItems-neoforge:${"rei_version"()}")
//    runtimeOnly("dev.emi:emi-neoforge:${"emi_version"()}")

    if (testingDHCompat) {
        runtimeOnly("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    }

    compileOnly("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    compileOnly("maven.modrinth:DistantHorizonsAPI:7.4.0")

    // REI's API is largely loader-specific :(
    compileOnly("me.shedaniel:RoughlyEnoughItems-api-neoforge:${"rei_version"()}")
    compileOnly("me.shedaniel:RoughlyEnoughItems-default-plugin-neoforge:${"rei_version"()}")

    if (testingSableCompat) {
        runtimeOnly("foundry.veil:veil-neoforge-${"minecraft_version"()}:${"veil_version"()}")
        runtimeOnly("dev.ryanhcode.sable:sable-neoforge-${"minecraft_version"()}:${"sable_version"()}")
        runtimeOnly("dev.simulated_team.simulated:simulated-neoforge-${"minecraft_version"()}:${"sim_version"()}")
        runtimeOnly("dev.eriksonn.aeronautics:aeronautics-neoforge-${"minecraft_version"()}:${"aero_version"()}")
    }

    // voicechat
    compileOnly("de.maxhenkel.voicechat:voicechat-api:${"voicechat_api_version"()}")
    //runtimeOnly("de.maxhenkel.voicechat:voicechat-neoforge:${"voicechat_mod_version"()}")

    // NML
    compileOnly("maven.modrinth:kjZCvAn6:bcszfrVc")

    // Scannable Unofficial
    compileOnly("maven.modrinth:zOhPHOSZ:Gn6M8rKs")

    // Scannable
    compileOnly("maven.modrinth:YqFnwJHf:7MQ9BaZJ")

    // SecurityCraft
    compileOnly("maven.modrinth:v8jzRtAt:X9nq0PvS")
}

tasks.register<DiscordPublish>("publishDiscord") {
    description = "Portals (Neoforge) - Publishing"
    group = "publishing"
    customName = "Portals (NeoForge)"

    val publishTask =
        tasks.getByName<PublishToMavenRepository>("publishMavenJavaPublicationToTheBrokenScriptRepository")
    val repoUrl = publishTask.repository.url

    val group = project.group.toString().replace(".", "/")
    val artifact = project.base.archivesName.get()
    val projVersion = project.version.toString()

    jarUrl = "$repoUrl$group/$artifact/$projVersion/${artifact}-${project.version}.jar"
    version = projVersion
    javadocUrl =
        "${repoUrl.let { "${it.scheme}://${it.host}/docs/javadoc${it.path}$group/$artifact/$projVersion/" }}raw/index.html"

    dependsOn(publishTask)
}

operator fun String.invoke() = prop(this)
