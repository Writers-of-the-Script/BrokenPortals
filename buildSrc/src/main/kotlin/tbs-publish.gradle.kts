plugins {
    id("tbs-base")
    id("tbs-dokka")
    id("maven-publish")
}

publishing {
    publications {
        afterEvaluate {
            register<MavenPublication>("mavenJava") {
                groupId = project.group.toString()
                version = project.version.toString()
                artifactId = project.base.archivesName.get()
                pom.packaging = "jar"

                if (tasks.findByName("remapJar") != null) {
                    artifact(tasks.findByName("remapJar"))
                } else {
                    artifact(tasks.jar)
                }

                artifact(
                    tasks.findByName("remapSourcesJar")
                        ?: tasks.findByName("sourcesJar")
                        ?: tasks.kotlinSourcesJar.get()
                )

                artifact(tasks.named<AbstractArchiveTask>("dokkaHtmlJar"))
                artifact(tasks.named<AbstractArchiveTask>("dokkaJavadocJar"))
            }
        }
    }

    repositories {
        mavenLocal()

        maven {
            name = "TheBrokenScript"
            url = if (build.publishToPublic) uri("https://maven.thebrokenscript.net/releases/")
            else uri("https://maven.thebrokenscript.net/snapshots/")

            val user = System.getenv("MAVEN_USER")
            val token = System.getenv("MAVEN_TOKEN")

            if (user != null && token != null) {
                credentials {
                    username = user
                    password = token
                }
            }
        }
    }
}