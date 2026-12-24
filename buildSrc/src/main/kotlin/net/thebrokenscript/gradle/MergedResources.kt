@file:Suppress("ObjectLiteralToLambda")

package net.thebrokenscript.gradle

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.Action
import org.gradle.api.Project
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.language.jvm.tasks.ProcessResources
import java.io.File

object MergedResources {
    val PATTERNS: List<String> = listOf(
        "assets/*/lang/*.json",
        "assets/*/sounds.json",
        "data/*/tags/**/*.json",
    )

    private val KEYED = Regex("""assets/[^/]+/(lang/[^/]+|sounds)\.json""")
    private val TAG = Regex("""data/[^/]+/tags/.+\.json""")

    fun merge(sources: List<File>, outputDir: File) {
        val merged = linkedMapOf<String, MutableMap<String, Any?>>()

        for (root in sources) {
            if (!root.isDirectory) continue

            root.walkTopDown()
                .filter { it.isFile && it.extension == "json" }
                .sortedBy { it.invariantSeparatorsPath }
                .forEach { file ->
                    val rel = file.relativeTo(root).invariantSeparatorsPath
                    val isTag = TAG.matches(rel)
                    if (!isTag && !KEYED.matches(rel)) return@forEach

                    @Suppress("UNCHECKED_CAST")
                    val json = JsonSlurper().parse(file) as? Map<String, Any?>
                        ?: error("$file is not a JSON object")

                    val target = merged.getOrPut(rel) { linkedMapOf() }
                    if (isTag) mergeTag(target, json) else target.putAll(json)
                }
        }

        for ((rel, content) in merged) {
            val out = outputDir.resolve(rel)
            out.parentFile.mkdirs()
            out.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(content)))
        }
    }

    private fun mergeTag(target: MutableMap<String, Any?>, json: Map<String, Any?>) {
        val replace = json["replace"] == true
        val values = LinkedHashSet<Any?>()
        if (!replace) (target["values"] as? List<*>)?.let(values::addAll)
        (json["values"] as? List<*>)?.let(values::addAll)

        val wasReplace = target["replace"] == true
        target.putAll(json)
        target["replace"] = replace || wasReplace
        target["values"] = values.toList()
    }
}

fun Project.mergeResources(vararg sources: File) {
    val sourceList = sources.toList()

    tasks.named("processResources", ProcessResources::class.java).configure(object : Action<ProcessResources> {
        override fun execute(task: ProcessResources) {
            task.duplicatesStrategy = DuplicatesStrategy.EXCLUDE
            task.exclude(MergedResources.PATTERNS)
            task.inputs.files(sourceList).withPropertyName("mergedResourceSources")

            val outputDir = task.destinationDir
            task.doLast(Action { MergedResources.merge(sourceList, outputDir) })
        }
    })
}

fun Project.excludeMergeableResources() {
    tasks.named("processResources", ProcessResources::class.java).configure(object : Action<ProcessResources> {
        override fun execute(task: ProcessResources) {
            task.exclude(MergedResources.PATTERNS)
        }
    })
}
