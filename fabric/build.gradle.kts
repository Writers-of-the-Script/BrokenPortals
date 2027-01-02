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

val testingDHCompat = false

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

    devMods("maven.modrinth:N6n5dqoA:vHcXJQqi") // Axiom

    // zume (crashes datagen for some reason)
//    modLocalRuntime("maven.modrinth:zume:1.2.0")

    // ============== COMPAT ==============
    // Comment recipe viewers & map mods out for commits! They add unnecessary noise to dev environments!
    // Runtime-only test mods: use modLocalRuntime (remapped, never passed on to consumers).

    // rendering
    // TODO: Make sure these are correct for fabric
//    modLocalRuntime("maven.modrinth:sodium:mc1.21.1-0.8.13-beta.2-fabric")
//    modLocalRuntime("maven.modrinth:iris:1.8.14-beta.1+1.21.1-fabric")
//    modLocalRuntime("maven.modrinth:sodium-extra:mc1.21.1-0.9.3+fabric")

    // minimap mods
    // TODO: Find fabric versions

    // recipe viewers
//    modLocalRuntime("mezz.jei:jei-${"minecraft_version"()}-fabric:${"jei_version"()}")
//    modLocalRuntime("me.shedaniel:RoughlyEnoughItems-fabric:${"rei_version"()}")
//    modLocalRuntime("dev.emi:emi-fabric:${"emi_version"()}")
    // needed for REI
//    modLocalRuntime("me.shedaniel.cloth:cloth-config-fabric:${"cloth_config_version"()}")
//    modLocalRuntime("dev.architectury:architectury-fabric:${"arch_api_version"()}")

    if (testingDHCompat) {
        modLocalRuntime("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    }

    compileOnly("maven.modrinth:DistantHorizons:3.5.0-1.21.1")
    compileOnly("maven.modrinth:DistantHorizonsAPI:7.4.0")

    // REI's API is largely loader-specific :(
    // compile only: the API artifacts contain a placeholder "rei-fake" mod that must not run
    modCompileOnly("me.shedaniel:RoughlyEnoughItems-api-fabric:${"rei_version"()}")
    modCompileOnly("me.shedaniel:RoughlyEnoughItems-default-plugin-fabric:${"rei_version"()}")

    // voicechat (plain API library, provided by the voicechat mod at runtime)
    compileOnly("de.maxhenkel.voicechat:voicechat-api:${"voicechat_api_version"()}")
    //modLocalRuntime("de.maxhenkel.voicechat:voicechat-fabric:${"voicechat_mod_version"()}")

    // Scannable
    modCompileOnly("maven.modrinth:YqFnwJHf:vL0mtBTf")
    //modLocalRuntime("maven.modrinth:YqFnwJHf:vL0mtBTf")

    // flowcraft, maybe for compat later
    modCompileOnly("curse.maven:flowcraft-1801202:9964090")
}

loom.runs.named("client") {
    systemProperties.put("fabric.addMods", devMods.files.joinToString(File.pathSeparator) { it.absolutePath })
}

tasks.register<DiscordPublish>("publishDiscord") {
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
