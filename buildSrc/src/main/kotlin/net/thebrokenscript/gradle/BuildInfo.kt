package net.thebrokenscript.gradle

import invoke
import org.gradle.api.Project

class BuildInfo private constructor(
    val buildNumber: String?,
    val buildStr: String,
    val version: String,
    val publishToPublic: Boolean
) {
    companion object {
        val Project.buildInfo: BuildInfo
            get() {
                val buildNumber = System.getenv("GITHUB_RUN_NUMBER")
                val buildStr = buildNumber?.let { "-build.${it.toInt() + 1118}" } ?: ""
                val version = "${"mod_version"()}+mc${"minecraft_version"()}$buildStr"
                val publishToPublic = System.getenv("PUBLISH_TO_PUBLIC_REPO") != null && System.getenv("PUBLISH_TO_PUBLIC_REPO") != ""

                return BuildInfo(buildNumber, buildStr, version, publishToPublic)
            }
    }
}
