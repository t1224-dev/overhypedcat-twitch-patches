package app.morphed.patches.twitch.transcription

import app.morphe.patcher.patch.bytecodePatch
import app.morphed.patches.twitch.audio.audioRendererHookPatch
import app.morphed.patches.twitch.settings.patchSettingsPatch
import app.morphed.patches.twitch.shared.Constants.COMPATIBILITY_TWITCH
import app.morphed.patches.twitch.shared.markIncluded
import app.morphed.patches.twitch.shared.playerHttpHookPatch

/**
 * Local live speech-to-text subtitles over the video (Japanese, ReazonSpeech Zipformer via sherpa-onnx).
 *
 * Reuses the shared AudioTrackRenderer hook (tapping decoded PCM without microphone permission or
 * MediaProjection), the player HTTP hook (identifying the watched live stream), and Patch settings
 * (the Options switch, status line, and overlay lifecycle). Native libraries and model weights are
 * downloaded on first enable with pinned SHA-256 verification.
 */
@Suppress("unused")
val liveTranscriptionPatch = bytecodePatch(
    name = "Live transcription",
    description = "Transcribes live Japanese stream audio locally on-device (sherpa-onnx + ReazonSpeech) " +
        "and shows the latest two subtitle lines at the bottom of the video. Switched in the video " +
        "player's Options, under Patches (downloads ~210 MB on first enable).",
    default = false
) {
    compatibleWith(COMPATIBILITY_TWITCH)

    dependsOn(audioRendererHookPatch, playerHttpHookPatch, patchSettingsPatch)
    extendWith("extensions/twitch.mpe")

    execute {
        markIncluded("liveTranscription")
    }
}
