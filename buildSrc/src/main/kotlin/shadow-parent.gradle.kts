tasks.named<Jar>("jar") {
    val parentJar = project.parent!!.tasks.named<Jar>("jar")

    dependsOn(parentJar)
    from(parentJar.map { zipTree(it.archiveFile) })

    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.named<Jar>("sourcesJar") {
    val parentSources = project.parent!!.tasks.named<Jar>("sourcesJar")

    dependsOn(parentSources)
    from(parentSources.map { zipTree(it.archiveFile) })

    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}