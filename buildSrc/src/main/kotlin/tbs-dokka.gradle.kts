import org.jetbrains.dokka.gradle.engine.parameters.VisibilityModifier
import org.jetbrains.dokka.gradle.tasks.DokkaGeneratePublicationTask

plugins {
    id("org.jetbrains.dokka")
    id("org.jetbrains.dokka-javadoc")
}

dokka {
    dokkaSourceSets.configureEach {
        documentedVisibilities = VisibilityModifier.entries.toSet()

        externalDocumentationLinks.register("kotlinx-serialization") {
            url("https://kotlinlang.org/api/kotlinx.serialization/")
        }

        externalDocumentationLinks.register("kotlinx-coroutines") {
            url("https://kotlinlang.org/api/kotlinx.coroutines/")
        }
    }

    dokkaGeneratorIsolation = ProcessIsolation {
        maxHeapSize = "8g"
    }
}

tasks.register<Jar>("dokkaHtmlJar") {
    dependsOn(tasks.named("dokkaGeneratePublicationHtml"))
    from(tasks.named<DokkaGeneratePublicationTask>("dokkaGeneratePublicationHtml").get().outputDirectory)
    archiveClassifier.set("dokka")
}

tasks.register<Jar>("dokkaJavadocJar") {
    dependsOn(tasks.named("dokkaGeneratePublicationJavadoc"))
    from(tasks.named<DokkaGeneratePublicationTask>("dokkaGeneratePublicationJavadoc").get().outputDirectory)
    archiveClassifier.set("javadoc")
}