import net.thebrokenscript.gradle.DiscordPublish

plugins {
    id("tbs-publish")
    id("tbs-fabric")
    id("shadow-parent")
}

base.archivesName = "brokenportals-fabric"

loom.accessWidenerPath.set(file("src/main/resources/META-INF/${"mod_id"()}.accesswidener"))

loom.runs.configureEach {
    generateRunConfig.set(true)
    displayName.set("Portals Fabric - $name")
}

// Portals Compat finalized for Sable 2.0.7
val testingSableCompat = false

// Portals Compat finalized for DH 3.5.0
val testingDHCompat = false

val disableSodium = false

val devMods = configurations.create("devMods") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    api(rootProject)
    modImplementation(include("net.thebrokenscript:brokencore-fabric:${"brokencore_version"()}")!!)

    modCompileOnly("com.terraformersmc:modmenu:${"modmenu_version"()}")
    modLocalRuntime("com.terraformersmc:modmenu:${"modmenu_version"()}")

    modLocalRuntime("maven.modrinth:jade:${"jade_fabric"()}")

    modCompileOnly("dev.ryanhcode.sable:sable-fabric-${"minecraft_version"()}:${"sable_version"()}") { isTransitive = false }
    modCompileOnly("net.caffeinemc:sodium-fabric:${"sodium_version"()}+mc1.21.1") { isTransitive = false }
    modCompileOnly("maven.modrinth:iris:1.8.14-beta.1+1.21.1-fabric") { isTransitive = false }

    devMods("maven.modrinth:N6n5dqoA:vHcXJQqi") // Axiom
    devMods("maven.modrinth:ok-zoomer:10.0.0-beta.13+fabric")

    if (!disableSodium) {
        devMods("net.caffeinemc:sodium-fabric:${"sodium_version"()}+mc1.21.1")
    }

    if (testingDHCompat) {
        devMods("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    }

    if (testingSableCompat) {
        devMods("dev.ryanhcode.sable:sable-fabric-${"minecraft_version"()}:${"sable_version"()}")
    }

    compileOnly("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    compileOnly("maven.modrinth:DistantHorizonsAPI:7.4.0")

    modCompileOnly("me.shedaniel:RoughlyEnoughItems-api-fabric:${"rei_version"()}")
    modCompileOnly("me.shedaniel:RoughlyEnoughItems-default-plugin-fabric:${"rei_version"()}")

    // voicechat
    compileOnly("de.maxhenkel.voicechat:voicechat-api:${"voicechat_api_version"()}")

    // Scannable
    modCompileOnly("maven.modrinth:YqFnwJHf:vL0mtBTf")

    // flowcraft, maybe for compat later
    modCompileOnly("curse.maven:flowcraft-1801202:9964090")
}

loom.runs.configureEach {
    if (name.startsWith("client") || name.startsWith("server")) {
        systemProperties.put("fabric.addMods", devMods.files.joinToString(File.pathSeparator) { it.absolutePath })
    }
}

tasks.register<DiscordPublish>("publishDiscord") {
    description = "Portals (Fabric) - Publishing"
    group = "publishing"
    customName = "Portals (Fabric)"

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