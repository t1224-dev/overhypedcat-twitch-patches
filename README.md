# Overhypedcat Twitch Patches

Patches for the Twitch Android app, applied with [Morphe](https://morphe.software). They block ads, take the
music a streamer plays out of the sound, unlock qualities Twitch offers only in some countries, and add a screen
lock and a few player options.

## Features

- **Ad blocker.** Live streams play without the ads Twitch stitches into them, and the main page shows no banner
  or feed ads. While an ad is being skipped, a small label on the video says so ("Blocking ads (480p)" while the
  stream comes from an ad-free source, "Ad blocked" when an ad the app plays itself is stopped). When no ad-free
  source exists, the ad plays under a black cover with "Ad ends in 1:23" counting down and a line saying why, its
  sound muted, until the picture is past the ad; the cover takes every touch on the player (chat and the rest of the
  app keep working). The Options count the ad breaks blocked since install (a break whose ad played is not counted).
- **Song removal.** Switched on per channel, it takes recorded songs out of the stream's sound while the
  streamer's voice and the game stay. A pill beside the viewer count shows what it is doing ("Listening",
  "Removing song", "Retrying 6 s") or what went wrong. Songs heard before are recognised again without a new
  download.
- **Ear condom.** Turns the stream's sound down wherever it gets louder than a limit you set (-20 dB by default),
  and back up once it is quieter. It works with song removal or on its own, on every stream. While it is on, a
  graph above its limit slider shows the last 8 seconds of the stream's loudness, the limit across it and, in purple,
  what went over it.
- **Quality unlock.** Plays streams in the higher qualities (such as 1440p) that Twitch offers only in some
  countries, through your own WireGuard VPN server. Only the streams that gain a quality go through it, and an
  unlocked stream keeps its quality through player reloads and ad breaks.
- **Highest quality.** Every stream starts at its highest quality instead of Auto; a quality picked by hand
  afterwards stays.
- **Danmaku chat.** Live chat flows across the video as comments, niconico style, switched in the
  video player's Options or directly via an on-screen icon-only circular toggle button that appears
  with the player controls (above the mute/fullscreen buttons) and hides automatically when the
  controls or Options sheet hide/open. Both switches stay in sync. The chat is read anonymously over
  Twitch IRC (no account, nothing is posted), so it works logged out. Live streams only; VOD chat
  replay is not shown. Deleted messages and timed-out users' comments are removed.
  - **7TV / BTTV / FFZ emotes.** On by default (switchable under **Patches**), resolves channel and
    global emotes from the public 7TV, BetterTTV, and FrankerFaceZ APIs using the channel's IRC
    `room-id` (priority: channel over global, 7TV > BTTV > FFZ). Renders static and animated
    (WEBP/GIF) emotes inline alongside text, including 7TV zero-width emote stacking, with bounded
    memory/disk caching and instant plain-text fallback while images download in the background.
  - **Display settings.** Under **Patches** (shown while Danmaku chat is on), sliders adjust
    **Text size** (60%–160%, default 100%; emote height tracks text size), **Scroll speed**
    (0.5x–2.0x, default 1.0x = 7 s crossing), **Opacity** (20%–100%, default 100%), **Max lines**
    (1–20, default 12), and **Display area** (top 25%–100% of video height, default 75%). Changes
    persist across launches and take effect immediately.
  To keep the original Twitch installed next to the patched copy, also apply Morphe's universal
  **Clone app** patch (it changes the package name, by default to `tv.twitch.android.app.morphe`;
  turn on its *Update permissions* and *Update providers* options) and this bundle's
  **Twitch-Next app name** patch, which names the copy "Twitch-Next" on the launcher. The clone
  has its own data and login; push notifications, App Links and Play billing may not work in it.
- **Live transcription.** Local on-device Japanese speech-to-text subtitles for live streams (prototype),
  switched in the video player's Options under **Patches** or directly via an on-screen icon-only
  circular toggle button that appears with the player controls (also showing download percentage ring,
  loading, and error state) and stays synced with the Options switch. Taps the player's decoded audio directly (no
  microphone permission or screen capture needed) and shows the latest two finalized subtitle lines at the
  bottom of the visible video area (hidden while the Options sheet is open). Off by default; switching it
  on for the first time downloads ~210 MB of SHA-256-verified files (sherpa-onnx v2.0.4 native runtime,
  ReazonSpeech Japanese Zipformer int8 model, and Silero VAD) with progress and error status shown under
  the switch. Japanese live streams only (VODs, translation, and transcript export are not included); any
  download, native load, or recognition failure disables transcription cleanly without crashing the app.
- **Screen lock.** In full screen, a padlock in the player's controls hides them at once and ignores touches until
  the screen is tapped three times. The screen stays horizontal while locked.
- **Switches and settings.** Each feature is switched in the video player's Options, under **Patches**, in every
  layout; a line under each switch says what it is doing right now, or what went wrong. The app's Settings get a **Patch settings** group with
  the VPN servers and Debug mode.
- **Debug mode.** Shows what the patches do in a movable, foldable window and writes everything, including the
  video player's connections, the video's state and the phone's load, to
  `Downloads/TwitchMorphed-log-<date>.txt` for problem reports. Access tokens are removed from the log. It stays on
  while the app runs, in the background too, and is off again once the app has been closed or stopped by Android,
  which the app says when it next starts.

<!-- PATCHES_START EXPANDED -->
> **[v1.2.0](https://github.com/t1224-dev/overhypedcat-twitch-patches/releases/tag/v1.2.0)**&nbsp;&nbsp;•&nbsp;&nbsp;`main`&nbsp;&nbsp;•&nbsp;&nbsp;11 patches total
<details open>
<summary>Twitch&nbsp;&nbsp;•&nbsp;&nbsp;11 patches</summary>
<br>

**Package name:** `tv.twitch.android.app`

**Supported versions:**

| 31.8.0 | 32.4.0 |
| :---: | :---: |

| Patch | Description | Options |
|----------|----------------|-----------|
| [Block ad servers](#block-ad-servers) | Blocks Twitch's banner, display and feed ads (edge.ads.twitch.tv) and its tracking servers inside the app. |  |
| [Block client-side ads](#block-client-side-ads) | Makes the app treat every ad eligibility check like a Turbo viewer, so it never starts the ads it plays itself (a black screen while their ad server is blocked). |  |
| [Block stream ads](#block-stream-ads) | Replaces ad-laden live playlists with ad-free ones from other player types, and strips ad segments when no clean playlist exists. |  |
| [Danmaku chat](#danmaku-chat) | Shows live chat as comments that flow across the video, like niconico. Switched in the video player's Options, under Patches. The chat is read anonymously over Twitch IRC, so it works logged out and never posts anything. |  |
| [Highest quality](#highest-quality) | Adds a Highest quality switch to the video player's Options: with it on, every stream starts at its highest quality instead of Auto. A quality chosen afterwards stays as chosen. |  |
| [Live transcription](#live-transcription) | Transcribes live Japanese stream audio locally on-device (sherpa-onnx + ReazonSpeech) and shows the latest two subtitle lines at the bottom of the video. Switched in the video player's Options, under Patches (downloads ~210 MB on first enable). |  |
| [Patch settings](#patch-settings) | Adds a Patch settings group to the app's Settings (VPN servers for the quality unlock, and Debug mode: a live log window and a log file in Downloads), and the patches' switches to the video player's Options. |  |
| [Patch switches in the vertical view](#patch-switches-in-the-vertical-view) | Adds a Patches row to the video player's Options in the vertical view, which opens the patches' switches (the vertical view's Options can't hold them itself). |  |
| [Quality unlock](#quality-unlock) | Unlocks the higher qualities (1440p) Twitch offers only in some countries: a stream's playlist is also asked for through your WireGuard VPN server, and when it offers more, that stream plays through the VPN. Nothing else in the app uses it. Servers are added in Settings, Patch settings. |  |
| [Song removal](#song-removal) | Takes the songs a streamer plays out of the stream's sound (Shazam names the song, its clean copy comes from YouTube, and it is subtracted live), and adds the Ear condom, a limit on how loud the stream's sound gets. Both are switched in the video player's Options. |  |
| [Twitch-Next app name](#twitch-next-app-name) | Names the app "Twitch-Next" on the launcher, so it can be told from the original Twitch when both are installed (with Morphe's Clone app patch). |  |

</details>

<!-- PATCHES_END -->

## How it works

The patches are Morphe bytecode patches written in Kotlin (`patches/`). They insert calls into Twitch's own code;
the work those calls do is a Java extension (`extensions/twitch/`) that is bundled into the patched app. Twitch's
video player is Amazon IVS, whose classes the extension compiles against through stubs (`extensions/twitch/stub/`).

- **Ad blocker.** The IVS player's HTTP client is wrapped, so every HLS playlist passes through the extension.
  Playlists with stitched ads are replaced with the same stream requested as another player type that has no ad,
  stitched together with continuous segment numbering. While a search (at most 8 s) still runs, the ad is held back
  and the player waits on what it has; once a search finds every player type with the ad, the ad goes to the player
  as Twitch sent it, under the black cover with the sound off, while the search goes on every 4 s (a copy found later
  takes over after the ad already played; once an ad of a break played, no quality holds one back). A player paused
  under the cover is played, but a pause from outside the app (a headset button) is kept. The player is never
  restarted at a break's end. The black cover's countdown is read from the break's
  DATERANGE duration and its POD-FILLED-DURATION; a new count less than 3 s shorter or 1 s longer than the running
  one is ignored, so the number doesn't jump. Among equal backup qualities, one in the player's own codec (H.264,
  HEVC, AV1) is preferred. The other player types are asked as Twitch's Android app
  with the viewer's login (asked again logged out when Twitch refuses the login), as its iOS app, as the website, and three Android types logged out as a device of their
  own; their playlist lists are asked for 4 s after a stream starts playing and after each break, ahead of its breaks (a token asked
  inside a break brings a pre-roll of its own). Debug mode logs what Twitch made of each token ask (logged in, its
  ad flags), never the login itself.
  Playlists without ads are handed on as Twitch sent them. Ad and tracking servers are refused in the app's DNS
  lookup, and the app's own ad eligibility check is made to answer as for a Turbo viewer.
- **Song removal.** The audio renderer is hooked. Shazam identifies the song, a clean copy is downloaded from
  YouTube and decoded (Opus in the app with Concentus, a Java port of libopus, in up to four parts at once; AAC
  with Android's decoder), aligned with the stream by cross-correlation of reduced spectra, and subtracted live by an
  adaptive per-frequency filter (2048-point FFT frames). The copy follows the stream's speed (a windowed-sinc
  resampler steered by the measured gap), and an ear that stops cancelling is reset. The sound is delayed a
  fraction of a second for the filter, and the picture is kept in step.
- **Ear condom.** A limiter at the end of the same audio hook: the RMS of a 10 ms window (with the player's volume
  counted in) against the limit, 5 ms look-ahead, 1.5 ms attack, 0.1 s hold, 0.2 s release. It reports the loudest
  level 20 times a second, only for the stream being heard; the graph draws them and shows a pause as silence.
- **Quality unlock.** A user-space WireGuard client (Curve25519, ChaCha20-Poly1305, BLAKE2s) with its own TCP/IP
  and TLS stack runs inside the app, so no Android VPN permission is used. A stream's master playlist (its list of
  qualities) is also asked for through the tunnel; when it offers more, that stream's requests go through it, and
  the ad blocker asks for that stream's ad-free copies through it too. A stream that gained nothing is asked again
  after 5 minutes (1 minute after a failure).
- **Player UI.** The screen lock, song pill, on-screen quick-toggle icon buttons (for Danmaku chat
  and Live transcription; each shown only when its patch is included, hidden while the Options
  sheet is open, and consuming touches only inside the button bounds) and Options switches are added
  into Twitch's React Native and native player controls, found by their test ids and resource ids. They
  follow the controls on every frame.
- **Live transcription.** Shares the IVS `AudioTrackRenderer` hook with Song removal (zero audio delay when
  Song removal is not installed), mixes audible live-stream PCM to mono, resamples 48 kHz to 16 kHz into a
  non-blocking ring buffer, segments utterances with Silero VAD (falling back to an energy VAD if needed),
  and runs `sherpa-onnx` offline Zipformer decoding through pure-Java JNI bindings (no Kotlin stdlib
  dependency). Subtitles are rendered in a window overlay clipped to the visible video rectangle.
  JNI signatures are pinned against official `sherpa-onnx-static-link-onnxruntime-2.0.4.aar`
  (`0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087`): `javap -p -s` on `classes.jar`
  confirms `SpeechSegment(long, float[])` (`(J[F)V`), and `strings` on `jni/arm64-v8a/libsherpa-onnx-jni.so`
  matches `(J[F)V` once (legacy `(I[F)V`: 0 matches) along with `OfflineRecognizerResult` and all 33 mirrored classes.

## Requirements

To use:

1. Morphe 2.6.0 or newer, from [morphe.software](https://morphe.software).
2. This patch source: https://morphe.software/add-source?github=Overhypedcat/overhypedcat-twitch-patches
3. Twitch 32.4.0 (31.8.0 also works). Uninstall the Play Store version, patch Twitch in Morphe and install the result.
4. For the quality unlock: a WireGuard config (`.conf`) from a VPN provider in a country that gets the higher
   qualities, added under Settings, Patch settings, VPN servers.
5. Song removal needs a connection to Shazam and YouTube.
6. Live transcription downloads ~210 MB once on first enable (from GitHub Releases and Hugging Face,
   pinned by SHA-256) and supports `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`.

To build from a clone: JDK 21, the Android SDK, and `GITHUB_ACTOR`/`GITHUB_TOKEN` with `read:packages`.

- Tests: `gradlew :extensions:twitch:testDebugUnitTest :patches:test`
- Patch bundle: `gradlew buildAndroid` (run it last: the test task rebuilds the bundle without the Android code
  Morphe needs). The result is `patches/build/libs/patches-<version>.mpp`.

## Notes

- Supported Twitch versions: 32.4.0 (Android 12 and newer) and 31.8.0 (Android 9 and newer).
- Song removal and the Ear condom work on streams with 48 kHz sound, and only removes recorded versions of songs (a live version or
  cover has no matching copy on YouTube).
- Failures are shown on screen with their reason. The ad blocker's are shown as they happen on the line under its
  switch in the player's Options, with a code, until another stream is opened:

  | Code | Meaning |
  | --- | --- |
  | E1 | Ad markers the ad blocker does not know: ads may play (needs an update) |
  | E2 | No ad-free stream could be requested (Twitch refused or the network failed): ads play under a black cover instead |
  | E3 | Playlist processing failed: ads may play |
  | E4 | A live playlist address the ad blocker does not know: ads may play (needs an update) |
  | E5 | The app's own ad check changed: those ads may play (needs an update) |
  | E7 | The ad label could not be shown: ads are still blocked |

- To test the ad blocker when Twitch serves no ads, `adb shell setprop debug.twitchmorphed.fake_ad 3` makes the
  newest 3 segments of the watched stream look like a stitched ad; `0` ends it.
- Commits to `dev` publish pre-releases and commits to `main` publish releases
  ([conventional commits](https://www.conventionalcommits.org)).
