package net.thebrokenscript.gradle

object DiscordConstants {
    val WEBHOOK_URL: String? = System.getenv("DISCORD_WEBHOOK_URL")
    const val GIT_REPO_URL = "https://git.thebrokenscript.net/Writers-of-the-Script/TheBrokenScript"

    const val BOT_NAME = "TBS Dev Builds"
    const val BOT_ICON_URL = "https://avatars.githubusercontent.com/u/207138099"
}