package net.thebrokenscript.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File

abstract class CompressAudioTask : DefaultTask() {
    @get:InputDirectory
    abstract val resFolder: DirectoryProperty

    @get:Input
    abstract val providers: Property<ProviderFactory>

    init {
        resFolder.finalizeValueOnRead()

        providers.set(project.providers)
        providers.finalizeValueOnRead()
    }

    @TaskAction
    fun run() {
        val providers = providers.get()
        val assets = resFolder.dir("assets").get().asFileTree.files

        for (asset in assets) {
            if (asset.extension == "ogg") {
                val conv = File(asset.absolutePath + "-reenc.ogg")

                val cmd = listOf(
                    "optivorbis",
                    asset.absolutePath,
                    conv.absolutePath,
                )

                providers.exec {
                    commandLine(cmd)
                }.result.get().rethrowFailure()

                asset.delete()
                conv.renameTo(asset)
            }
        }
    }
}
