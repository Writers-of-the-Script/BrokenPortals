tasks.named<ProcessResources>("processResources").configure {
    val replaceProperties = mapOf(
        // Game Info
        "minecraft_version" to "minecraft_version"(),
        "neoforge_version" to "neoforge_version"(),
        "fabric_loader_version" to "fabric_loader_version"(),

        // Dependencies
        "fabric_api_version" to "fabric_api_version"(),
        "geckolib_version" to "geckolib_version"(),

        // Mod Info
        "mod_id" to "mod_id"(),
        "mod_name" to "mod_name"(),
        "mod_license" to "mod_license"(),
        "mod_version" to "mod_version"(),
        "mod_authors" to "mod_authors"(),
        "mod_credits" to "mod_credits"(),
        "mod_description" to "mod_description"(),
    )

    inputs.properties(replaceProperties)
    filesMatching(listOf("META-INF/neoforge.mods.toml", "fabric.mod.json")) {
        expand(replaceProperties)
    }
}

private operator fun String.invoke() = prop(this)