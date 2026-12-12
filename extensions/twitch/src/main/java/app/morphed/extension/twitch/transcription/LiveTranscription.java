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
import java.util.concurrent.atomic.AtomicBoolean;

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
 * fallback), and decoded on a background thread. All failures (download, SHA-256 verification, native
 * {@code .so} load, model init, or decode exception) are contained here so Twitch never crashes.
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

    private static final CopyOnWriteArrayList<StatusListener> STATUS_LISTENERS = new CopyOnWriteArrayList<>();
    private static final CopyOnWriteArrayList<SubtitleListener> SUBTITLE_LISTENERS = new CopyOnWriteArrayList<>();

    private static final Object LIFECYCLE_LOCK = new Object();
    private static final Object AUDIO_LOCK = new Object();

    private static final PcmRingBuffer RING = new PcmRingBuffer(RING_CAPACITY_SAMPLES);
    private static final AudioResampler RESAMPLER = new AudioResampler(48_000);
    private static float[] pcmScratch = new float[0];

    private static volatile boolean acceptingAudio;
    private static volatile long lastAudioUptimeMs;
    private static volatile TranscriptionState state = TranscriptionState.off();

    private static volatile boolean nativeLoaded;
    private static volatile boolean nativePreloaded;
    private static volatile boolean nativePreloadChecked;

    private static Thread workerThread;
    private static AtomicBoolean cancelSignal = new AtomicBoolean(false);
    private static volatile boolean resetRequested;
    private static String activeChannel;

    static {
        PatchSettings.addListener((key, on) -> {
            if (!PatchSettings.LIVE_TRANSCRIPTION.equals(key)) return;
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
    }

    /** Current status for the player's Options row. */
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

    /** Retries after a download, native load, or recognition error. */
    public static void retry() {
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) return;
            stopWorkerLocked();
            startIfNeeded();
        } catch (Throwable t) {
            Log.e(App.TAG, "Live transcription retry failed", t);
        }
    }

    /**
     * Called periodically while a player is on screen (from {@link SubtitleOverlay}) to keep
     * transcription synced with the switch, channel switches, and live-vs-VOD state.
     */
    public static void sync() {
        try {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) {
                if (acceptingAudio || workerThread != null) stop();
                return;
            }
            String channel = PatchSettings.watchingChannel();
            boolean vod = PatchSettings.watchingVideo();
            boolean channelChanged = false;
            synchronized (LIFECYCLE_LOCK) {
                if (channel == null ? activeChannel != null : !channel.equals(activeChannel)) {
                    activeChannel = channel;
                    channelChanged = true;
                }
            }
            if (channelChanged || vod) {
                RING.clear();
                resetRequested = true;
                notifyClear();
            }
            if (state.phase != TranscriptionState.Phase.ERROR) {
                startIfNeeded();
            }
            // Update waiting status when loaded but no live audio is arriving (e.g. VOD or paused).
            if (state.phase == TranscriptionState.Phase.LISTENING
                    || state.phase == TranscriptionState.Phase.WAITING) {
                if (vod) {
                    acceptingAudio = false;
                    publish(TranscriptionState.waiting(true));
                } else if (!Watching.active() || SystemClock.uptimeMillis() - lastAudioUptimeMs > 4_000L) {
                    if (workerRunningReady()) {
                        acceptingAudio = true;
                        publish(TranscriptionState.waiting(false));
                    }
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
            acceptingAudio = false;
            RING.clear();
            notifyClear();
            publish(assetsLookReady() ? TranscriptionState.off() : TranscriptionState.notDownloaded());
        } catch (Throwable t) {
            Log.e(App.TAG, "Live transcription stop failed", t);
        }
    }

    /**
     * Called from the audio renderer thread with float stereo/mono PCM (already split into {@code left}/{@code right}).
     * Must never block or throw.
     */
    public static void onAudio(float[] left, float[] right, int frames, int sampleRate) {
        if (!acceptingAudio || frames <= 0 || left == null) return;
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
        }
    }

    /**
     * Called from the audio renderer thread when Song removal is not active or its filter is bypassed,
     * tapping raw 16-bit little-endian PCM directly from the decoder's {@link ByteBuffer}.
     * Must never block or throw.
     */
    public static void onRawPcm(ByteBuffer buffer, int size, int channels, int sampleRate) {
        if (!acceptingAudio || buffer == null || size <= 0 || channels <= 0) return;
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
        }
    }

    // --- internal lifecycle

    private static void startIfNeeded() {
        synchronized (LIFECYCLE_LOCK) {
            if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) return;
            if (workerThread != null && workerThread.isAlive()) return;
            AtomicBoolean signal = new AtomicBoolean(false);
            cancelSignal = signal;
            Thread t = new Thread(() -> runWorker(signal), "TwitchMorphed-transcribe");
            t.setDaemon(true);
            workerThread = t;
            t.start();
        }
    }

    private static void stopWorkerLocked() {
        Thread toStop;
        synchronized (LIFECYCLE_LOCK) {
            cancelSignal.set(true);
            toStop = workerThread;
            workerThread = null;
        }
        if (toStop != null) toStop.interrupt();
    }

    private static boolean workerRunningReady() {
        synchronized (LIFECYCLE_LOCK) {
            return workerThread != null && workerThread.isAlive() && !cancelSignal.get();
        }
    }

    private static void runWorker(AtomicBoolean cancelled) {
        OfflineRecognizer recognizer = null;
        Vad vad = null;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            Context context = App.application();
            if (context == null) {
                fail("App context unavailable", null, cancelled);
                return;
            }
            File baseDir = assetDir(context);
            checkPreloadedNative();
            String abi = ModelAssets.selectAbi(supportedAbis());

            // 1. Download & SHA-256 verify assets if missing or corrupted.
            if (!ModelAssets.allVerified(baseDir, abi, nativePreloaded)) {
                DebugLog.log("Live transcription: downloading model assets to " + baseDir + " (abi=" + abi + ")");
                final long[] lastUpdateMs = {0L};
                final int[] lastPct = {-1};
                publish(TranscriptionState.downloading(0, ModelAssets.totalDownloadBytes(!nativePreloaded), "Preparing…"));
                ModelAssets.ensureReady(baseDir, abi, nativePreloaded, cancelled, (done, total, file) -> {
                    long now = SystemClock.uptimeMillis();
                    int pct = TranscriptionState.percentOf(done, total);
                    if (pct != lastPct[0] || now - lastUpdateMs[0] >= PROGRESS_THROTTLE_MS) {
                        lastPct[0] = pct;
                        lastUpdateMs[0] = now;
                        publish(TranscriptionState.downloading(done, total, file));
                    }
                });
                DebugLog.log("Live transcription: assets downloaded and SHA-256 verified");
            }
            if (cancelled.get()) return;

            // 2. Load native sherpa-onnx library.
            publish(TranscriptionState.loading());
            loadNativeLibrary(baseDir, abi);
            if (cancelled.get()) return;

            // 3. Initialize ReazonSpeech recognizer and Silero VAD (with pure-Java fallback VAD).
            recognizer = createRecognizer(baseDir);
            vad = tryCreateVad(baseDir);
            if (cancelled.get()) return;

            SpeechSegmenter fallbackVad = vad == null ? new SpeechSegmenter() : null;
            RING.clear();
            resetRequested = false;
            lastAudioUptimeMs = SystemClock.uptimeMillis();
            acceptingAudio = !PatchSettings.watchingVideo();
            publish(PatchSettings.watchingVideo()
                    ? TranscriptionState.waiting(true)
                    : TranscriptionState.listening());
            DebugLog.log("Live transcription: ready (vad=" + (vad != null ? "silero" : "energy-fallback")
                    + ", threads=" + pickThreads() + ")");

            // 4. Main recognition loop.
            float[] drainBuf = new float[VAD_WINDOW_SAMPLES * 4];
            float[] frameBuf = new float[VAD_WINDOW_SAMPLES];
            int frameFill = 0;

            while (!cancelled.get() && PatchSettings.liveTranscription()) {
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

                if (PatchSettings.watchingVideo()) {
                    acceptingAudio = false;
                    if (state.phase != TranscriptionState.Phase.WAITING) {
                        publish(TranscriptionState.waiting(true));
                    }
                    sleepQuietly(250);
                    continue;
                }
                acceptingAudio = true;

                int n = RING.read(drainBuf, drainBuf.length);
                if (n == 0) {
                    long idleMs = SystemClock.uptimeMillis() - lastAudioUptimeMs;
                    if (idleMs > IDLE_RELEASE_MS) {
                        // Release ~200 MB of native ONNX memory while paused/away; sync() restarts when needed.
                        DebugLog.log("Live transcription: idle for 2 min, releasing native model memory");
                        break;
                    }
                    sleepQuietly(35);
                    continue;
                }

                if (state.phase != TranscriptionState.Phase.LISTENING
                        && state.phase != TranscriptionState.Phase.TRANSCRIBING) {
                    publish(TranscriptionState.listening());
                }

                int offset = 0;
                while (offset < n && !cancelled.get()) {
                    int take = Math.min(VAD_WINDOW_SAMPLES - frameFill, n - offset);
                    System.arraycopy(drainBuf, offset, frameBuf, frameFill, take);
                    frameFill += take;
                    offset += take;
                    if (frameFill < VAD_WINDOW_SAMPLES) continue;
                    frameFill = 0;

                    if (vad != null) {
                        vad.acceptWaveform(frameBuf);
                        while (!vad.empty() && !cancelled.get()) {
                            SpeechSegment seg = vad.front();
                            vad.pop();
                            if (seg != null && seg.samples != null && seg.samples.length > 0) {
                                decodeSegment(recognizer, seg.samples, cancelled);
                            }
                        }
                    } else if (fallbackVad != null) {
                        float[] seg = fallbackVad.accept(frameBuf);
                        if (seg != null && seg.length > 0) {
                            decodeSegment(recognizer, seg, cancelled);
                        }
                    }
                }
            }
        } catch (ModelAssets.CancelledException ignored) {
            DebugLog.log("Live transcription: download cancelled");
        } catch (UnsatisfiedLinkError e) {
            Log.e(App.TAG, "Live transcription native library load failed", e);
            fail("Native library load failed", Messages.of(e), cancelled);
        } catch (Throwable t) {
            if (!cancelled.get()) {
                Log.e(App.TAG, "Live transcription failed", t);
                fail(errorSummary(t), Messages.of(t), cancelled);
            }
        } finally {
            acceptingAudio = false;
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
            synchronized (LIFECYCLE_LOCK) {
                if (workerThread == Thread.currentThread()) workerThread = null;
            }
        }
    }

    private static void decodeSegment(OfflineRecognizer recognizer, float[] samples, AtomicBoolean cancelled) {
        if (cancelled.get()) return;
        // Skip ultra-short spikes (< 0.2 s) or overly long buffers (> 15 s) to protect latency/RAM.
        if (samples.length < AudioResampler.TARGET_RATE / 5) return;
        float[] input = samples;
        int maxSamples = AudioResampler.TARGET_RATE * 15;
        if (input.length > maxSamples) {
            input = java.util.Arrays.copyOf(input, maxSamples);
        }
        publish(TranscriptionState.transcribing());
        OfflineStream stream = null;
        try {
            stream = recognizer.createStream();
            stream.acceptWaveform(input, AudioResampler.TARGET_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            String text = result != null ? SubtitleBuffer.normalize(result.text) : "";
            if (!text.isEmpty() && !cancelled.get()) {
                notifySubtitle(text);
            }
        } finally {
            if (stream != null) {
                try {
                    stream.release();
                } catch (Throwable ignored) {
                }
            }
            if (!cancelled.get() && PatchSettings.liveTranscription()) {
                publish(TranscriptionState.listening());
            }
        }
    }

    private static void loadNativeLibrary(File baseDir, String abi) throws Exception {
        if (nativeLoaded) return;
        synchronized (LiveTranscription.class) {
            if (nativeLoaded) return;
            checkPreloadedNative();
            if (nativePreloaded) {
                nativeLoaded = true;
                return;
            }
            List<File> libs = ModelAssets.verifiedNativeLibs(baseDir, abi);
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
        Context context = App.application();
        if (context == null) return false;
        return ModelAssets.looksReady(assetDir(context), ModelAssets.selectAbi(supportedAbis()), nativePreloaded);
    }

    private static String[] supportedAbis() {
        try {
            return Build.SUPPORTED_ABIS;
        } catch (Throwable t) {
            return new String[0];
        }
    }

    private static String errorSummary(Throwable t) {
        String msg = t.getMessage();
        if (msg != null && msg.contains("SHA-256")) return "Verification failed";
        if (t instanceof java.io.IOException) return "Download failed";
        if (t instanceof LinkageError || t instanceof SecurityException) return "Native library load failed";
        return "Transcription error";
    }

    private static void fail(String summary, String detail, AtomicBoolean cancelled) {
        if (cancelled.get()) return;
        acceptingAudio = false;
        DebugLog.log("Live transcription: PROBLEM " + summary + (detail != null ? " — " + detail : ""));
        publish(TranscriptionState.error(summary, detail));
    }

    private static void publish(TranscriptionState next) {
        if (next.equals(state)) return;
        state = next;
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
