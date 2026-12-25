plugins {
    id("tbs-publish")
    id("tbs-minecraft")
    kotlin("kapt")
}

base.archivesName = "brokenportals-common"

dependencies {
    api("net.thebrokenscript:brokencore-common:${"brokencore_version"()}")

    compileOnly("fuzs.forgeconfigapiport:forgeconfigapiport-common-neoforgeapi:21.1.4")

    compileOnly(annotationProcessor("io.github.llamalad7:mixinextras-common:0.5.3")!!)
    compileOnly(annotationProcessor("com.github.bawnorton.mixinsquared:mixinsquared-common:0.3.3")!!)

    compileOnly("dev.ryanhcode.sable-companion:sable-companion-common-${"minecraft_version"()}:${"sable_companion_version"()}")
    compileOnly("dev.ryanhcode.sable:sable-sable_rapier-${"minecraft_version"()}:${"sable_version"()}")

    compileOnlyApi("io.wispforest:owo-lib-neoforge:${"owo_version"()}")
    testRuntimeOnly("io.wispforest:owo-lib-neoforge:${"owo_version"()}")
    accessTransformers("io.wispforest:owo-lib-neoforge:${"owo_version"()}")
    interfaceInjectionData("io.wispforest:owo-lib-neoforge:${"owo_version"()}")

    // ============== COMPAT ==============

    // jade
    compileOnly("maven.modrinth:jade:${"jade_neo"()}")

    // distant horizons
    compileOnly("maven.modrinth:DistantHorizons:3.3.3-1.21.1")
    compileOnly("maven.modrinth:DistantHorizonsAPI:7.2.0")

    // rendering
    compileOnly("net.caffeinemc:sodium-neoforge-mod:0.8.13+mc1.21.1")
    compileOnly("maven.modrinth:iris:1.8.14-beta.1+1.21.1-neoforge")
    compileOnly("maven.modrinth:sodium-extras:neoforge-1.21.1-1.0.8")

    // minimap mods
    compileOnly("curse.maven:xaeros-minimap-263420:7598595")
    compileOnly("curse.maven:xaeros-world-map-317780:7598481")
    compileOnly("curse.maven:journeymap-32274:9743701")

    // recipe viewers
    // REI's API is largely loader-specific :(
    compileOnly("mezz.jei:jei-${"minecraft_version"()}-common-api:${"jei_version"()}")
    compileOnly("dev.emi:emi-xplat-mojmap:${"emi_version"()}:api")

    // voicechat
    compileOnly("de.maxhenkel.voicechat:voicechat-api:${"voicechat_api_version"()}")
    compileOnly("de.maxhenkel.voicechat:voicechat-common:${"voicechat_mod_version"()}")
    compileOnly("de.maxhenkel.voicechat:voicechat-common-client:${"voicechat_mod_version"()}")

    // waystones
    compileOnly("net.blay09.mods:waystones-common:21.1.44+1.21.1")

    // modernfix
    compileOnly("maven.modrinth:nmDcB62a:VsJnrw8k")

    // simulated
    compileOnly("dev.ryanhcode.sable:sable-neoforge-${"minecraft_version"()}:${"sable_version"()}")
    compileOnly("dev.simulated_team.simulated:simulated-neoforge-${"minecraft_version"()}:${"sim_version"()}")

    // immersive portals
    compileOnly("maven.modrinth:zf4Szzx2:HbBv6YVB")

    // create/flywheel (for portal compat)
    compileOnly("dev.engine-room.flywheel:flywheel-neoforge-api-${"minecraft_version"()}:${"flywheel_version"()}")
    compileOnly("dev.engine-room.flywheel:flywheel-neoforge-${"minecraft_version"()}:${"flywheel_version"()}")

    // Lithium (for portal compat)
    compileOnly("maven.modrinth:gvQqBUqZ:DDUrRVCA")

    // Moonlight / Amendments
    compileOnly("net.mehvahdjukaar:moonlight-common:${"moonlight_version"()}")
    compileOnly("net.mehvahdjukaar:amendments-common:${"amendments_version"()}")

    // High Speed Library
    compileOnly("curse.maven:high-speed-library-1533414:8768582")

    // Entity Culling
    compileOnly("maven.modrinth:NNAgCjsB:pp9lpd91")
    testImplementation(kotlin("test"))
}

operator fun String.invoke() = prop(this)
repositories {
    mavenCentral()
}