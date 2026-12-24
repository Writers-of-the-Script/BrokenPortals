package net.thebrokenscript.gradle

import club.minnced.discord.webhook.WebhookClient
import club.minnced.discord.webhook.send.WebhookEmbed
import club.minnced.discord.webhook.send.WebhookEmbedBuilder
import club.minnced.discord.webhook.send.WebhookMessageBuilder
import org.gradle.api.DefaultTask
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import javax.inject.Inject

@CacheableTask
abstract class DiscordPublish : DefaultTask() {
    @get:Input
    abstract val jarUrl: Property<String>

    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val javadocUrl: Property<String>

    @get:Input
    @get:Optional
    abstract val customName: Property<String>

    @get:Inject
    abstract val execOperations: ExecOperations

    init {
        jarUrl.finalizeValueOnRead()
        version.finalizeValueOnRead()
        javadocUrl.finalizeValueOnRead()
        customName.finalizeValueOnRead()
    }

    @TaskAction
    fun publish() {
        if (DiscordConstants.WEBHOOK_URL == null) {
            error("Discord Webhook URL not set")
        }

        val message =
            WebhookMessageBuilder().setUsername(DiscordConstants.BOT_NAME).setAvatarUrl(DiscordConstants.BOT_ICON_URL)
                .addEmbeds(
                    WebhookEmbedBuilder().setTitle(
                        WebhookEmbed.EmbedTitle(
                            if (customName.isPresent) "New ${customName.get()} Build Available" else "New Build Available",
                            jarUrl.get()
                        )
                    ).setDescription(run {
                            val gitLog = try {
                                val stdout = ByteArrayOutputStream()
                                execOperations.exec {
                                    commandLine("git", "log", "-1", "--pretty=format:%h: %B")
                                    standardOutput = stdout
                                }.assertNormalExitValue().rethrowFailure()
                                stdout.toString().lines().first().trim()
                            } catch (e: Throwable) {
                                logger.error("Failed to get git log", e)
                                "[failed to get git data]"
                            }

                            val fullCommitHash = try {
                                val stdout = ByteArrayOutputStream()
                                execOperations.exec {
                                    commandLine("git", "rev-parse", "HEAD")
                                    standardOutput = stdout
                                }.assertNormalExitValue().rethrowFailure()
                                stdout.toString().trim()
                            } catch (e: Throwable) {
                                logger.error("Failed to get full commit hash", e)
                                null
                            }

                            val commitData = if (fullCommitHash != null) {
                                "[`$gitLog`](${DiscordConstants.GIT_REPO_URL}/commit/$fullCommitHash)"
                            } else {
                                "`$gitLog`"
                            }

                            """
                        Based on commit: $commitData
                        Version: `${version.get()}`
                        
                        [Download the JAR](${jarUrl.get()}?force_auth=1)
                        [Javadocs](${javadocUrl.get()})
                    """.trimIndent()
                        }).build()
                ).build()

        WebhookClient.withUrl(DiscordConstants.WEBHOOK_URL).use {
            it.send(message)
        }
    }
}