package dev.itedit.core.ai

enum class AddOnGroup(val label: String) { VOICE("Voice engines"), DOWNLOADER("Link downloaders"), SOUND("Music and sound libraries"), STOCK("Stock video") }

/** One outside tool or repo ITEdit can call as a service from inside any project. [repo] is the original project. */
data class AddOn(val id: String, val group: AddOnGroup, val name: String, val about: String, val repo: String, val license: String = "")

/** The add-ons and connectors listed in Settings. Built from the engines and link plugins the app already ships. */
object AddOns {
    val YTDLP = AddOn(
        "ytdlp", AddOnGroup.DOWNLOADER, "yt-dlp (on this phone)",
        "Downloads from YouTube, TikTok, Instagram and 1000+ sites straight into a project. Updates itself.",
        "https://github.com/yt-dlp/yt-dlp", "Unlicense (youtubedl-android: GPL-3.0)",
    )
    val COBALT = AddOn(
        "cobalt", AddOnGroup.DOWNLOADER, "Cobalt (your server)",
        "Same downloads through a Cobalt server you choose. Needs its instance address.",
        "https://github.com/imputnet/cobalt", "AGPL-3.0",
    )

    val OPENVERSE = AddOn(
        "openverse", AddOnGroup.SOUND, "Openverse",
        "Free music and sound effects with open licences, searched and downloaded from the Music sheet. No key needed.",
        "https://github.com/WordPress/openverse", "Mixed Creative Commons, shown per track",
    )

    val REAL_SFX = AddOn(
        "realsfx", AddOnGroup.SOUND, "Real SFX (auto sound design)",
        "Puts a short real sound on every cut, flash, fade, title and transition in a clip, on audio lanes you can edit. Bundled CC0 sounds, works offline.",
        "https://github.com/Clipwing/skills", "Skill: see repo; sounds: CC0 (uisfx)",
    )

    val EARSHOT = AddOn(
        "earshot", AddOnGroup.SOUND, "Earshot (sounds from words)",
        "922 sound designs (footsteps, doors, UI, whooshes, ambience) searched by words in the Music sheet. Rendered monthly by GitHub, downloaded one at a time, no key.",
        "https://github.com/Leonxlnx/earshot", "MIT code; sounds from CC0 recordings",
    )

    val PEXELS = AddOn(
        "pexels", AddOnGroup.STOCK, "Pexels (free stock clips)",
        "Free stock video for B-roll, searched from Stock clips. Needs your own free key (no cost).",
        "https://www.pexels.com/api/", "Pexels licence: free to use, credit not required",
    )

    val PIXABAY = AddOn(
        "pixabay", AddOnGroup.STOCK, "Pixabay (free stock clips)",
        "Free stock video for B-roll, searched from Stock clips. Needs your own free key (no cost).",
        "https://pixabay.com/api/docs/", "Pixabay Content Licence: free to use, credit not required",
    )

    val all: List<AddOn> = VoiceEngines.BUILT_IN.map {
        AddOn(it.id, AddOnGroup.VOICE, it.name, it.note, it.repo, it.license)
    } + YTDLP + COBALT + OPENVERSE + REAL_SFX + EARSHOT + PEXELS + PIXABAY

    fun inGroup(g: AddOnGroup) = all.filter { it.group == g }
}
