package app.morphed.patches.twitch.danmaku

import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphed.patches.twitch.settings.patchSettingsPatch
import app.morphed.patches.twitch.shared.Constants.COMPATIBILITY_TWITCH
import app.morphed.patches.twitch.shared.markIncluded
import app.morphed.patches.twitch.shared.playerHttpHookPatch

/**
 * Live chat as comments flowing over the video, niconico style.
 *
 * The patch itself only marks the feature included: the work is the extension's, on hooks the
 * other patches already make. The player's HTTP hook names the watched channel (from its
 * playlist request), the settings patch follows the screens the overlay is put on, and the
 * extension reads that channel's chat over anonymous IRC and flows it over the video. Twitch's
 * own chat classes are never touched, so a Twitch update that renames them cannot break this.
 */
@Suppress("unused")
val danmakuChatPatch = bytecodePatch(
    name = "Danmaku chat",
    description = "Shows live chat as comments that flow across the video, like niconico. " +
        "Switched in the video player's Options, under Patches. The chat is read anonymously " +
        "over Twitch IRC, so it works logged out and never posts anything.",
    default = true
) {
    compatibleWith(COMPATIBILITY_TWITCH)

    dependsOn(playerHttpHookPatch, patchSettingsPatch)
    extendWith("extensions/twitch.mpe")

    execute {
        markIncluded("danmakuChat")
    }
}

/**
 * Renames the app on the launcher, so a copy installed next to the original Twitch (Morphe's
 * universal "Clone app" patch, which changes the package name) can be told from it. The name
 * inside the app is Twitch's own and stays.
 */
@Suppress("unused")
val danmakuBrandingPatch = resourcePatch(
    name = "Twitch-Next app name",
    description = "Names the app \"Twitch-Next\" on the launcher, so it can be told from the " +
        "original Twitch when both are installed (with Morphe's Clone app patch).",
    default = false
) {
    compatibleWith(COMPATIBILITY_TWITCH)

    execute {
        document("AndroidManifest.xml").use { manifest ->
            val applications = manifest.getElementsByTagName("application")
            for (i in 0 until applications.length) {
                applications.item(i).attributes
                    .getNamedItem("android:label")?.nodeValue = "Twitch-Next"
            }
            // A launcher alias can carry its own label, which wins over the application's.
            val aliases = manifest.getElementsByTagName("activity-alias")
            for (i in 0 until aliases.length) {
                val label = aliases.item(i).attributes.getNamedItem("android:label")
                if (label != null) label.nodeValue = "Twitch-Next"
            }
        }
    }
}
