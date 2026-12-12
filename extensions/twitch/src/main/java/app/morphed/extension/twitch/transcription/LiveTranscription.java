package app.morphed.extension.twitch.transcription;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.Included;
import app.morphed.extension.twitch.Messages;
import app.morphed.extension.twitch.patches.DebugLog;
import app.morphed.extension.twitch.patches.Watching;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Local live speech-to-text engine backed by sherpa-onnx (Silero VAD + ReazonSpeech Japanese Zipformer).
 *
 * <p>Audio PCM is tapped from Twitch's IVS {@code AudioTrackRenderer} (48 kHz stereo/mono), downsampled to
 * 16 kHz mono into a bounded non-blocking ring buffer, segmented by Silero VAD (with a pure-Java energy VAD
 * fallback), and decoded on a single serialized background worker. All failures (download, SHA-256
 * verification, native {@code .so} load, model init, or decode exception) are contained here so Twitch
 * never crashes.
 *
 * <p>JNI contract note (pinned {@code sherpa-onnx-static-link-onnxruntime-2.0.4.aar}, SHA-256
 * {@code 0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087}): verified {@code classes.jar}
 * via {@code javap -p -s} ({@code SpeechSegment(long, float[])} &rarr; {@code (J[F)V}) and
 * {@code jni/arm64-v8a/libsherpa-onnx-jni.so} via {@code strings} ({@code (J[F)V} = 1 match, legacy
 * {@code (I[F)V} = 0 matches; {@code OfflineRecognizerResult} ctor = 1 match; all 33 mirrored classes matched).
 */
public final class LiveTranscription {
    public interface StatusListener {
        void onStatus(TranscriptionState state);
    }

    public interface SubtitleListener {
        void onSubtitle(String text);

        void onClear();
    }

    private static final int RING_CAPACITY_SAMPLES = AudioResampler.TARGET_RATE * 6; // 6 s @ 16 kHz
    private static final int VAD_WINDOW_SAMPLES = SpeechSegmenter.FRAME_SAMPLES; // 512 samples (32 ms)
    private static final long IDLE_RELEASE_MS = 2 * 60_000L;
    private static final long PROGRESS_THROTTLE_MS = 200L;
    static final int MAX_CONSECUTIVE_DECODE_FAILURES = 5;

    private static final CopyOnWriteArrayList<StatusListener> STATUS_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<SubtitleListener> SUBTITLE_LISTENERS = new CopyOnWriteArrayList<>();

    private static final Object LIFECYCLE_LOCK = new Object();
    private static final Object AUDIO_LOCK = new Object();

    /** Single serialized worker so rapid OFF->ON toggles never overlap downloads or double-load ONNX models. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TwitchMorphed-transcribe");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicLong GENERATION = new AtomicLong(0L);

    private static final PcmRingBuffer RING = new PcmRingBuffer(RING_CAPACITY_SAMPLES);
    private static final AudioResampler RESAMPLER = new AudioResampler(48_000);
    private static float[] pcmScratch = new float[0];

    private static volatile boolean foreground = true;
    private static volatile boolean acceptingAudio;
    private static volatile boolean wakeOnAudio;
    private static volatile long lastAudioUptimeMs;
    private static volatile TranscriptionState state = TranscriptionState.off();
    private static volatile Boolean cachedLooksReady;

    private static volatile boolean nativeLoaded;
    private static volatile boolean nativePreloaded;
    private static volatile boolean nativePreloadChecked;

    private static Future<?> activeTask;
    private static AtomicBoolean cancelSignal = new AtomicBoolean(false);
    private static volatile boolean resetRequested;
    private static String activeChannel;
    private static boolean wasVod;

    static {
        PatchSettings.addListener((key, on) -> {
            if (!PatchSettings.LIVE_TRANSCRIPTION.equals(key)) return;
            resetSongRemovalTapSafely();
            if (on) {
                startIfNeeded();
            } else {
                stop();
            }
        });
    }

    private LiveTranscription() {
    }

    public static void addStatusListener(StatusListener listener) {
        if (listener != null) STATUS_LISTENERS.addIfAbsent(listener);
    }

    public static void removeStatusListener(StatusListener listener) {
        STATUS_LISTENERS.remove(listener);
    }

    public static void addSubtitleListener(SubtitleListener listener) {
        if (listener != null) SUBTITLE_LISTENERS.addIfAbsent(listener);
    }

    public static void removeSubtitleListener(SubtitleListener listener) {
        SUBTITLE_LISTENERS.remove(listener);
        if (SUBTITLE_LISTENERS.isEmpty()) {
            pauseAudioIntake();
        }
    }

    /**
     * Tracks whether the app currently has a foreground (non-paused, non-PiP) screen.
     * When backgrounded, paused, or in PiP (or when no subtitle viewer is attached), audio intake
     * stops immediately and {@link TranscriptionState.Phase#IDLE} will not wake on background audio.
     */
    public static void setForeground(boolean active) {
        foreground = active;
        if (!active) {
            pauseAudioIntake();
        }
    }

    /** Whether a foreground subtitle display is currently attached to receive decoded lines. */
    static boolean isDisplayActive() {
        return foreground && !SUBTITLE_LISTENERS.isEmpty();
    }

    static boolean isAcceptingAudioForTest() {
        return acceptingAudio;
    }

    static void setAcceptingAudioForTest(boolean value) {
        synchronized (LIFECYCLE_LOCK) {
            acceptingAudio = value;
        }
    }

    static TranscriptionState rawStateForTest() {
        return state;
    }

    static void resetStateForTest() {
        synchronized (LIFECYCLE_LOCK) {
            acceptingAudio = false;
            wakeOnAudio = false;
        }
        state = TranscriptionState.off();
        foreground = true;
        SUBTITLE_LISTENERS.clear();
        STATUS_LISTENERS.clear();
    }

    private static void pauseAudioIntake() {
        synchronized (LIFECYCLE_LOCK) {
            acceptingAudio = false;
        }
        RING.clear();
        resetRequested = true;
    }

    private static void resetSongRemovalTapSafely() {
        try {
            app.morphed.extension.twitch.musicfilter.SongRemoval.resetTranscriptionTap();
        } catch (Throwable ignored) {
        }
    }

    /** Current status for the player's Options row and toggle button (non-blocking, zero filesystem I/O on frames). */
    public static TranscriptionState status() {
        try {
            if (!Included.liveTranscription()) return TranscriptionState.off();
            if (!PatchSettings.liveTranscription()) {
                return assetsLookReady() ? TranscriptionState.off() : TranscriptionState.notDownloaded();
            }
            return state;
        } catch (Throwable t) {
            return TranscriptionState.off();
        }
    }

    /** Retries after a download, native load, audio-tap, or recognition error. */
    public static void retry() {
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) return;
            resetSongRemovalTapSafely();
            stopWorkerLocked();
            startIfNeeded();
        } catch (Throwable t) {
            Log.e(App.TAG, "Live transcription retry failed", t);
        }
    }

    /**
     * Reports an audio-tap failure from {@code SongRemoval}'s renderer hook: stops the worker,
     * halts audio intake, and surfaces {@link TranscriptionState.Phase#ERROR} so the user sees
     * the problem and can recover via Retry or toggling OFF->ON. Must never throw.
     */
    public static void reportTapFailure(String detail) {
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) return;
            applyTapFailure(detail);
        } catch (Throwable ignored) {
            // Never disrupt audio playback.
        }
    }

    static void applyTapFailure(String detail) {
        stopWorkerLocked();
        RING.clear();
        DebugLog.log("Live transcription: PROBLEM Audio tap failed"
                + (detail != null && !detail.isEmpty() ? " — " + detail : ""));
        publish(TranscriptionState.error("Audio tap failed", detail));
    }

    /**
     * Called periodically while a player is on screen (from {@link SubtitleOverlay}) to keep
     * transcription synced with the switch, channel switches, and live-vs-VOD state.
     * Never restarts a worker that released native memory into {@link TranscriptionState.Phase#IDLE};
     * only incoming live audio wakes an idle engine.
     */
    public static void sync() {
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) {
                if (acceptingAudio || wakeOnAudio || workerRunningReady()) stop();
                return;
            }
            String channel = PatchSettings.watchingChannel();
            boolean vod = PatchSettings.watchingVideo();
            boolean shouldClear = false;
            synchronized (LIFECYCLE_LOCK) {
                boolean channelChanged = channel == null ? activeChannel != null : !channel.equals(activeChannel);
                boolean enteredVod = vod && !wasVod;
                activeChannel = channel;
                wasVod = vod;
                shouldClear = channelChanged || enteredVod;
            }
            if (shouldClear) {
                RING.clear();
                resetRequested = true;
                notifyClear();
            }

            TranscriptionState.Phase phase = state.phase;
            if (vod) {
                acceptingAudio = false;
                if (phase != TranscriptionState.Phase.IDLE
                        && phase != TranscriptionState.Phase.ERROR
                        && phase != TranscriptionState.Phase.DOWNLOADING) {
                    publish(TranscriptionState.waiting(true));
                }
                return;
            }

            if (foreground && phase != TranscriptionState.Phase.ERROR && phase != TranscriptionState.Phase.IDLE) {
                startIfNeeded();
            }

            // Update waiting status when loaded but no live audio is arriving (e.g. paused or between streams).
            if (phase == TranscriptionState.Phase.LISTENING || phase == TranscriptionState.Phase.WAITING) {
                if (workerRunningReady() && (!Watching.active() || SystemClock.uptimeMillis() - lastAudioUptimeMs > 4_000L)) {
                    synchronized (LIFECYCLE_LOCK) {
                        acceptingAudio = isDisplayActive();
                    }
                    publish(TranscriptionState.waiting(false));
                }
            }
        } catch (Throwable t) {
            Log.e(App.TAG, "Live transcription sync failed", t);
        }
    }

    /** Stops worker, cancels any active download, clears subtitles, and frees native memory. */
    public static void stop() {
        try {
            stopWorkerLocked();
            RING.clear();
            notifyClear();
            publish(refreshAssetsLookReady() ? TranscriptionState.off() : TranscriptionState.notDownloaded());
        } catch (Throwable t) {
            Log.e(App.TAG, "Live transcription stop failed", t);
        }
    }

    /**
     * Called from the audio renderer thread with float stereo/mono PCM (already split into {@code left}/{@code right}).
     * Must never block or throw.
     */
    public static void onAudio(float[] left, float[] right, int frames, int sampleRate) {
        if (frames <= 0 || left == null) return;
        if (!acceptingAudio) {
            if (wakeOnAudio && isDisplayActive()) wakeFromIdle();
            return;
        }
        if (!isDisplayActive()) return;
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription() || PatchSettings.watchingVideo()) {
                return;
            }
            float[] resampled;
            synchronized (AUDIO_LOCK) {
                resampled = RESAMPLER.processStereo(left, right, frames, sampleRate);
            }
            if (resampled.length > 0) {
                RING.write(resampled, 0, resampled.length);
                lastAudioUptimeMs = SystemClock.uptimeMillis();
            }
        } catch (Throwable t) {
            // Never disrupt audio playback.
            acceptingAudio = false;
            Log.e(App.TAG, "Live transcription audio tap failed", t);
            reportTapFailure(Messages.of(t));
        }
    }

    /**
     * Called from the audio renderer thread when Song removal is not active or its filter is bypassed,
     * tapping raw 16-bit little-endian PCM directly from the decoder's {@link ByteBuffer}.
     * Must never block or throw.
     */
    public static void onRawPcm(ByteBuffer buffer, int size, int channels, int sampleRate) {
        if (buffer == null || size <= 0 || channels <= 0) return;
        if (!acceptingAudio) {
            if (wakeOnAudio && isDisplayActive()) wakeFromIdle();
            return;
        }
        if (!isDisplayActive()) return;
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription() || PatchSettings.watchingVideo()) {
                return;
            }
            int frames = size / (2 * channels);
            if (frames <= 0) return;
            ByteBuffer pcm = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            int start = buffer.position();
            float[] resampled;
            synchronized (AUDIO_LOCK) {
                if (pcmScratch.length < frames) pcmScratch = new float[frames];
                if (channels == 1) {
                    for (int f = 0; f < frames; f++) {
                        pcmScratch[f] = pcm.getShort(start + f * 2) / 32768f;
                    }
                } else {
                    for (int f = 0; f < frames; f++) {
                        int at = start + f * 2 * channels;
                        float l = pcm.getShort(at) / 32768f;
                        float r = pcm.getShort(at + 2) / 32768f;
                        pcmScratch[f] = 0.5f * (l + r);
                    }
                }
                resampled = RESAMPLER.processMono(pcmScratch, frames, sampleRate);
            }
            if (resampled.length > 0) {
                RING.write(resampled, 0, resampled.length);
                lastAudioUptimeMs = SystemClock.uptimeMillis();
            }
        } catch (Throwable t) {
            acceptingAudio = false;
            Log.e(App.TAG, "Live transcription raw PCM tap failed", t);
            reportTapFailure(Messages.of(t));
        }
    }

    // --- internal lifecycle

    private static void wakeFromIdle() {
        if (!wakeOnAudio || !isDisplayActive()) return;
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()
                    || PatchSettings.watchingVideo() || !Watching.active()
                    || !isDisplayActive()) {
                return;
            }
            synchronized (LIFECYCLE_LOCK) {
                if (!wakeOnAudio || !isDisplayActive()) return;
                wakeOnAudio = false;
                DebugLog.log("Live transcription: live audio arrived, waking from IDLE");
                startIfNeededLocked();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void startIfNeeded() {
        synchronized (LIFECYCLE_LOCK) {
            startIfNeededLocked();
        }
    }

    private static void startIfNeededLocked() {
        if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) return;
        if (activeTask != null && !activeTask.isDone() && !cancelSignal.get()) return;
        cancelSignal.set(true);
        if (activeTask != null) activeTask.cancel(true);
        long gen = GENERATION.incrementAndGet();
        AtomicBoolean signal = new AtomicBoolean(false);
        cancelSignal = signal;
        wakeOnAudio = false;
        activeTask = WORKER.submit(() -> runWorker(gen, signal));
    }

    private static void stopWorkerLocked() {
        Future<?> toCancel;
        synchronized (LIFECYCLE_LOCK) {
            GENERATION.incrementAndGet();
            cancelSignal.set(true);
            wakeOnAudio = false;
            acceptingAudio = false;
            toCancel = activeTask;
            activeTask = null;
        }
        if (toCancel != null) toCancel.cancel(true);
    }

    private static boolean workerRunningReady() {
        synchronized (LIFECYCLE_LOCK) {
            return activeTask != null && !activeTask.isDone() && !cancelSignal.get();
        }
    }

    private static boolean isCurrent(long gen, AtomicBoolean cancelled) {
        return !cancelled.get() && GENERATION.get() == gen;
    }

    private static void runWorker(long gen, AtomicBoolean cancelled) {
        if (!isCurrent(gen, cancelled)) return;
        OfflineRecognizer recognizer = null;
        Vad vad = null;
        boolean idleReleased = false;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            Context context = App.application();
            if (context == null) {
                fail("App context unavailable", null, gen, cancelled);
                return;
            }
            File baseDir = assetDir(context);
            checkPreloadedNative();
            String abi = ModelAssets.selectAbi(supportedAbis());

            // 1. Verify assets via stamp cache (or download & SHA-256 verify if missing/changed).
            if (!ModelAssets.allVerifiedCached(baseDir, abi, nativePreloaded, cancelled)) {
                if (!isCurrent(gen, cancelled)) return;
                DebugLog.log("Live transcription: downloading model assets to " + baseDir + " (abi=" + abi + ")");
                final long[] lastUpdateMs = {0L};
                final int[] lastPct = {-1};
                publishIfCurrent(gen, cancelled,
                        TranscriptionState.downloading(0, ModelAssets.totalDownloadBytes(!nativePreloaded), "Preparing…"));
                ModelAssets.ensureReady(baseDir, abi, nativePreloaded, cancelled, (done, total, file) -> {
                    if (!isCurrent(gen, cancelled)) return;
                    long now = SystemClock.uptimeMillis();
                    int pct = TranscriptionState.percentOf(done, total);
                    if (pct != lastPct[0] || now - lastUpdateMs[0] >= PROGRESS_THROTTLE_MS) {
                        lastPct[0] = pct;
                        lastUpdateMs[0] = now;
                        publishIfCurrent(gen, cancelled, TranscriptionState.downloading(done, total, file));
                    }
                });
                cachedLooksReady = Boolean.TRUE;
                DebugLog.log("Live transcription: assets downloaded and SHA-256 verified");
            } else {
                cachedLooksReady = Boolean.TRUE;
            }
            if (!isCurrent(gen, cancelled)) return;

            // 2. Load native sherpa-onnx library.
            publishIfCurrent(gen, cancelled, TranscriptionState.loading());
            loadNativeLibrary(baseDir, abi, cancelled);
            if (!isCurrent(gen, cancelled)) return;

            // 3. Initialize ReazonSpeech recognizer and Silero VAD (with pure-Java fallback VAD).
            recognizer = createRecognizer(baseDir);
            vad = tryCreateVad(baseDir);
            if (!isCurrent(gen, cancelled)) return;

            SpeechSegmenter fallbackVad = vad == null ? new SpeechSegmenter() : null;
            RING.clear();
            resetRequested = false;
            lastAudioUptimeMs = SystemClock.uptimeMillis();
            boolean activeDisplay = isDisplayActive();
            synchronized (LIFECYCLE_LOCK) {
                if (!isCurrent(gen, cancelled)) return;
                acceptingAudio = activeDisplay && !PatchSettings.watchingVideo();
            }
            publishIfCurrent(gen, cancelled, PatchSettings.watchingVideo()
                    ? TranscriptionState.waiting(true)
                    : activeDisplay ? TranscriptionState.listening() : TranscriptionState.waiting(false));
            DebugLog.log("Live transcription: ready (vad=" + (vad != null ? "silero" : "energy-fallback")
                    + ", threads=" + pickThreads() + ")");

            // 4. Main recognition loop.
            float[] drainBuf = new float[VAD_WINDOW_SAMPLES * 4];
            float[] frameBuf = new float[VAD_WINDOW_SAMPLES];
            int frameFill = 0;
            int consecutiveDecodeFailures = 0;
            boolean pausedForDisplay = !activeDisplay;

            while (isCurrent(gen, cancelled) && PatchSettings.liveTranscription()) {
                if (resetRequested) {
                    resetRequested = false;
                    RING.clear();
                    frameFill = 0;
                    if (vad != null) {
                        vad.clear();
                        vad.reset();
                    }
                    if (fallbackVad != null) fallbackVad.reset();
                }

                // Stop audio intake & decoding while paused, in PiP, backgrounded, or without a subtitle view.
                if (!isDisplayActive()) {
                    pausedForDisplay = true;
                    synchronized (LIFECYCLE_LOCK) {
                        if (isCurrent(gen, cancelled)) acceptingAudio = false;
                    }
                    long idleMs = SystemClock.uptimeMillis() - lastAudioUptimeMs;
                    if (idleMs > IDLE_RELEASE_MS) {
                        DebugLog.log("Live transcription: background/no display for 2 min, releasing native model memory (IDLE)");
                        idleReleased = true;
                        break;
                    }
                    sleepQuietly(250);
                    continue;
                }

                if (PatchSettings.watchingVideo()) {
                    synchronized (LIFECYCLE_LOCK) {
                        if (isCurrent(gen, cancelled)) acceptingAudio = false;
                    }
                    if (state.phase != TranscriptionState.Phase.WAITING) {
                        publishIfCurrent(gen, cancelled, TranscriptionState.waiting(true));
                    }
                    long idleMs = SystemClock.uptimeMillis() - lastAudioUptimeMs;
                    if (idleMs > IDLE_RELEASE_MS) {
                        DebugLog.log("Live transcription: VOD/idle for 2 min, releasing native model memory (IDLE)");
                        idleReleased = true;
                        break;
                    }
                    sleepQuietly(250);
                    continue;
                }

                if (pausedForDisplay) {
                    pausedForDisplay = false;
                    RING.clear();
                    lastAudioUptimeMs = SystemClock.uptimeMillis();
                }

                synchronized (LIFECYCLE_LOCK) {
                    if (!isCurrent(gen, cancelled)) break;
                    acceptingAudio = isDisplayActive();
                }
                if (!acceptingAudio) {
                    sleepQuietly(50);
                    continue;
                }

                int n = RING.read(drainBuf, drainBuf.length);
                if (n == 0) {
                    long idleMs = SystemClock.uptimeMillis() - lastAudioUptimeMs;
                    if (idleMs > IDLE_RELEASE_MS) {
                        // Release ~200 MB of native ONNX memory while paused/away; only incoming live audio wakes it.
                        DebugLog.log("Live transcription: idle for 2 min, releasing native model memory (IDLE)");
                        idleReleased = true;
                        break;
                    }
                    sleepQuietly(35);
                    continue;
                }

                if (state.phase != TranscriptionState.Phase.LISTENING
                        && state.phase != TranscriptionState.Phase.TRANSCRIBING) {
                    publishIfCurrent(gen, cancelled, TranscriptionState.listening());
                }

                int offset = 0;
                boolean abortOnDecodeErrors = false;
                while (offset < n && isCurrent(gen, cancelled) && isDisplayActive()) {
                    int take = Math.min(VAD_WINDOW_SAMPLES - frameFill, n - offset);
                    System.arraycopy(drainBuf, offset, frameBuf, frameFill, take);
                    frameFill += take;
                    offset += take;
                    if (frameFill < VAD_WINDOW_SAMPLES) continue;
                    frameFill = 0;

                    if (vad != null) {
                        vad.acceptWaveform(frameBuf);
                        while (!vad.empty() && isCurrent(gen, cancelled) && isDisplayActive()) {
                            SpeechSegment seg = vad.front();
                            vad.pop();
                            if (seg != null && seg.samples != null && seg.samples.length > 0) {
                                Throwable err = decodeSegmentSafely(recognizer, seg.samples, gen, cancelled);
                                if (err == null) {
                                    consecutiveDecodeFailures = 0;
                                } else {
                                    consecutiveDecodeFailures++;
                                    if (shouldAbortDecode(err, consecutiveDecodeFailures)) {
                                        fail(errorSummary(err), Messages.of(err), gen, cancelled);
                                        abortOnDecodeErrors = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (abortOnDecodeErrors) break;
                    } else if (fallbackVad != null) {
                        float[] seg = fallbackVad.accept(frameBuf);
                        if (seg != null && seg.length > 0) {
                            Throwable err = decodeSegmentSafely(recognizer, seg, gen, cancelled);
                            if (err == null) {
                                consecutiveDecodeFailures = 0;
                            } else {
                                consecutiveDecodeFailures++;
                                if (shouldAbortDecode(err, consecutiveDecodeFailures)) {
                                    fail(errorSummary(err), Messages.of(err), gen, cancelled);
                                    abortOnDecodeErrors = true;
                                    break;
                                }
                            }
                        }
                    }
                }
                if (abortOnDecodeErrors) break;
            }
        } catch (ModelAssets.CancelledException ignored) {
            DebugLog.log("Live transcription: download/verify cancelled");
        } catch (UnsatisfiedLinkError e) {
            Log.e(App.TAG, "Live transcription native library load failed", e);
            fail("Native library load failed", Messages.of(e), gen, cancelled);
        } catch (Throwable t) {
            if (isCurrent(gen, cancelled)) {
                Log.e(App.TAG, "Live transcription failed", t);
                fail(errorSummary(t), Messages.of(t), gen, cancelled);
            }
        } finally {
            // Always release native memory on this single worker thread before any next task can run.
            if (vad != null) {
                try {
                    vad.release();
                } catch (Throwable ignored) {
                }
            }
            if (recognizer != null) {
                try {
                    recognizer.release();
                } catch (Throwable ignored) {
                }
            }
            boolean publishIdle = false;
            synchronized (LIFECYCLE_LOCK) {
                // Never overwrite acceptingAudio/state belonging to a newer generation.
                if (GENERATION.get() == gen) {
                    acceptingAudio = false;
                    activeTask = null;
                    if (idleReleased && !cancelled.get() && PatchSettings.liveTranscription()) {
                        wakeOnAudio = true;
                        publishIdle = true;
                    }
                }
            }
            // Publish outside LIFECYCLE_LOCK; generation guard prevents overwriting a newer wake/start.
            if (publishIdle) {
                publishIfCurrent(gen, cancelled, TranscriptionState.idle());
            }
        }
    }

    /** Returns null on success, or the caught Throwable for per-segment failure tracking. */
    private static Throwable decodeSegmentSafely(
            OfflineRecognizer recognizer,
            float[] samples,
            long gen,
            AtomicBoolean cancelled) {
        try {
            decodeSegment(recognizer, samples, gen, cancelled);
            return null;
        } catch (Throwable t) {
            if (!isCurrent(gen, cancelled)) return null;
            Log.w(App.TAG, "Live transcription segment decode failed", t);
            DebugLog.log("Live transcription: segment decode failed: " + Messages.of(t));
            return t;
        }
    }

    static boolean shouldAbortDecode(Throwable error, int consecutiveFailures) {
        if (error instanceof OutOfMemoryError || error instanceof LinkageError) return true;
        return consecutiveFailures >= MAX_CONSECUTIVE_DECODE_FAILURES;
    }

    private static void decodeSegment(
            OfflineRecognizer recognizer,
            float[] samples,
            long gen,
            AtomicBoolean cancelled) {
        if (!isCurrent(gen, cancelled)) return;
        // Skip ultra-short spikes (< 0.2 s) or overly long buffers (> 15 s) to protect latency/RAM.
        if (samples.length < AudioResampler.TARGET_RATE / 5) return;
        float[] input = samples;
        int maxSamples = AudioResampler.TARGET_RATE * 15;
        if (input.length > maxSamples) {
            input = java.util.Arrays.copyOf(input, maxSamples);
        }
        publishIfCurrent(gen, cancelled, TranscriptionState.transcribing());
        OfflineStream stream = null;
        try {
            stream = recognizer.createStream();
            stream.acceptWaveform(input, AudioResampler.TARGET_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            String text = result != null ? SubtitleBuffer.normalize(result.text) : "";
            if (!text.isEmpty() && isCurrent(gen, cancelled)) {
                notifySubtitle(text);
            }
        } finally {
            if (stream != null) {
                try {
                    stream.release();
                } catch (Throwable ignored) {
                }
            }
            if (isCurrent(gen, cancelled) && PatchSettings.liveTranscription()) {
                publishIfCurrent(gen, cancelled, TranscriptionState.listening());
            }
        }
    }

    private static void loadNativeLibrary(File baseDir, String abi, AtomicBoolean cancelled) throws Exception {
        if (nativeLoaded) return;
        synchronized (LiveTranscription.class) {
            if (nativeLoaded) return;
            checkPreloadedNative();
            if (nativePreloaded) {
                nativeLoaded = true;
                return;
            }
            List<File> libs = ModelAssets.verifiedNativeLibs(baseDir, abi, cancelled);
            for (File lib : libs) {
                DebugLog.log("Live transcription: System.load(" + lib.getAbsolutePath() + ")");
                System.load(lib.getAbsolutePath());
            }
            nativeLoaded = true;
        }
    }

    private static void checkPreloadedNative() {
        if (nativePreloadChecked) return;
        synchronized (LiveTranscription.class) {
            if (nativePreloadChecked) return;
            nativePreloadChecked = true;
            try {
                System.loadLibrary("sherpa-onnx-jni");
                nativePreloaded = true;
                nativeLoaded = true;
                DebugLog.log("Live transcription: using bundled libsherpa-onnx-jni.so");
            } catch (UnsatisfiedLinkError ignored) {
                nativePreloaded = false;
            } catch (Throwable ignored) {
                nativePreloaded = false;
            }
        }
    }

    private static OfflineRecognizer createRecognizer(File baseDir) {
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.featConfig.sampleRate = AudioResampler.TARGET_RATE;
        config.featConfig.featureDim = 80;
        config.modelConfig.transducer.encoder = new File(baseDir, ModelAssets.ENCODER.fileName).getAbsolutePath();
        config.modelConfig.transducer.decoder = new File(baseDir, ModelAssets.DECODER.fileName).getAbsolutePath();
        config.modelConfig.transducer.joiner = new File(baseDir, ModelAssets.JOINER.fileName).getAbsolutePath();
        config.modelConfig.tokens = new File(baseDir, ModelAssets.TOKENS.fileName).getAbsolutePath();
        config.modelConfig.modelType = "transducer";
        config.modelConfig.provider = "cpu";
        config.modelConfig.numThreads = pickThreads();
        config.modelConfig.debug = false;
        config.decodingMethod = "greedy_search";
        return new OfflineRecognizer(config);
    }

    private static Vad tryCreateVad(File baseDir) {
        try {
            VadModelConfig vadConfig = new VadModelConfig();
            vadConfig.sileroVadModelConfig.model = new File(baseDir, ModelAssets.SILERO_VAD.fileName).getAbsolutePath();
            vadConfig.sileroVadModelConfig.threshold = 0.5f;
            vadConfig.sileroVadModelConfig.minSilenceDuration = 0.45f;
            vadConfig.sileroVadModelConfig.minSpeechDuration = 0.25f;
            vadConfig.sileroVadModelConfig.windowSize = VAD_WINDOW_SAMPLES;
            vadConfig.sileroVadModelConfig.maxSpeechDuration = 8.0f;
            vadConfig.sampleRate = AudioResampler.TARGET_RATE;
            vadConfig.numThreads = 1;
            vadConfig.provider = "cpu";
            vadConfig.debug = false;
            return new Vad(vadConfig);
        } catch (Throwable t) {
            DebugLog.log("Live transcription: Silero VAD init failed, using energy VAD fallback: " + Messages.of(t));
            return null;
        }
    }

    private static int pickThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        return Math.max(1, Math.min(4, cores / 2));
    }

    private static File assetDir(Context context) {
        return new File(context.getFilesDir(), ModelAssets.ASSET_DIR_NAME);
    }

    private static boolean assetsLookReady() {
        Boolean cached = cachedLooksReady;
        if (cached != null) return cached;
        return refreshAssetsLookReady();
    }

    private static boolean refreshAssetsLookReady() {
        Context context = App.application();
        if (context == null) return false;
        boolean ready = ModelAssets.looksReady(assetDir(context), ModelAssets.selectAbi(supportedAbis()), nativePreloaded);
        cachedLooksReady = ready;
        return ready;
    }

    private static String[] supportedAbis() {
        try {
            return Build.SUPPORTED_ABIS;
        } catch (Throwable t) {
            return new String[0];
        }
    }

    static String errorSummary(Throwable t) {
        String msg = t.getMessage();
        if (msg != null && msg.contains("storage space")) return "Not enough storage";
        if (msg != null && msg.contains("SHA-256")) return "Verification failed";
        if (t instanceof java.io.IOException) return "Download failed";
        if (t instanceof LinkageError || t instanceof SecurityException) return "Native library load failed";
        return "Transcription error";
    }

    private static void fail(String summary, String detail, long gen, AtomicBoolean cancelled) {
        if (!isCurrent(gen, cancelled)) return;
        synchronized (LIFECYCLE_LOCK) {
            if (!isCurrent(gen, cancelled)) return;
            acceptingAudio = false;
            wakeOnAudio = false;
        }
        DebugLog.log("Live transcription: PROBLEM " + summary + (detail != null ? " — " + detail : ""));
        publish(TranscriptionState.error(summary, detail));
    }

    private static void publishIfCurrent(long gen, AtomicBoolean cancelled, TranscriptionState next) {
        if (!isCurrent(gen, cancelled)) return;
        publish(next);
    }

    private static void publish(TranscriptionState next) {
        if (next.equals(state)) return;
        state = next;
        if (STATUS_LISTENERS.isEmpty()) return;
        App.onMain(() -> {
            for (StatusListener listener : STATUS_LISTENERS) {
                try {
                    listener.onStatus(next);
                } catch (Throwable t) {
                    Log.e(App.TAG, "A transcription status listener failed", t);
                }
            }
        });
    }

    private static void notifySubtitle(String text) {
        for (SubtitleListener listener : SUBTITLE_LISTENERS) {
            try {
                listener.onSubtitle(text);
            } catch (Throwable t) {
                Log.e(App.TAG, "A transcription subtitle listener failed", t);
            }
        }
    }

    private static void notifyClear() {
        for (SubtitleListener listener : SUBTITLE_LISTENERS) {
            try {
                listener.onClear();
            } catch (Throwable t) {
                Log.e(App.TAG, "A transcription clear listener failed", t);
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
