package app.morphed.extension.twitch.transcription;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Pure-Java energy-based utterance segmenter (16 kHz, 512-sample = 32 ms frames).
 *
 * <p>Used as a fallback if Silero VAD cannot be initialized, and also tested independently for
 * utterance boundary logic (pre-roll padding, minimum speech length, trailing silence detection,
 * and maximum segment duration capping).
 */
public final class SpeechSegmenter {
    public static final int SAMPLE_RATE = AudioResampler.TARGET_RATE;
    public static final int FRAME_SAMPLES = 512; // 32 ms at 16 kHz (matches Silero VAD)

    private static final int PRE_ROLL_FRAMES = 8; // ~256 ms before speech onset
    private static final int MIN_SPEECH_FRAMES = 8; // ~256 ms minimum utterance
    private static final int SILENCE_END_FRAMES = 14; // ~448 ms trailing silence ends utterance
    private static final int MAX_SPEECH_FRAMES = 250; // ~8.0 s hard cap so long monologues emit captions

    private final float baseThreshold;
    private final int minSpeechFrames;
    private final int silenceEndFrames;
    private final int maxSpeechFrames;

    private final ArrayDeque<float[]> preRoll = new ArrayDeque<>();
    private float[] speechBuf = new float[FRAME_SAMPLES * 64];
    private int speechSamples;
    private boolean inSpeech;
    private int speechFrames;
    private int silenceFrames;
    private float noiseFloor = 0.005f;

    public SpeechSegmenter() {
        this(0.018f, MIN_SPEECH_FRAMES, SILENCE_END_FRAMES, MAX_SPEECH_FRAMES);
    }

    public SpeechSegmenter(float baseThreshold, int minSpeechFrames, int silenceEndFrames, int maxSpeechFrames) {
        this.baseThreshold = baseThreshold;
        this.minSpeechFrames = Math.max(1, minSpeechFrames);
        this.silenceEndFrames = Math.max(1, silenceEndFrames);
        this.maxSpeechFrames = Math.max(this.minSpeechFrames, maxSpeechFrames);
    }

    /**
     * Feeds one 16 kHz frame (typically 512 samples).
     *
     * @return a completed utterance waveform when speech ends or reaches {@code maxSpeechFrames}, else {@code null}.
     */
    public float[] accept(float[] frame) {
        if (frame == null || frame.length == 0) return null;
        float rms = rms(frame);
        float threshold = Math.max(baseThreshold, noiseFloor * 2.5f);
        boolean active = rms >= threshold;

        if (!inSpeech) {
            // Slowly track background noise floor during non-speech frames.
            if (!active) {
                noiseFloor = noiseFloor * 0.96f + rms * 0.04f;
                if (noiseFloor > baseThreshold * 0.8f) noiseFloor = baseThreshold * 0.8f;
            }
            if (active) {
                inSpeech = true;
                speechSamples = 0;
                speechFrames = 1;
                silenceFrames = 0;
                while (!preRoll.isEmpty()) {
                    append(preRoll.pollFirst());
                }
                append(frame);
            } else {
                if (preRoll.size() >= PRE_ROLL_FRAMES) preRoll.pollFirst();
                preRoll.addLast(Arrays.copyOf(frame, frame.length));
            }
            return null;
        }

        append(frame);
        speechFrames++;
        if (active) {
            silenceFrames = 0;
        } else {
            silenceFrames++;
        }

        if (silenceFrames >= silenceEndFrames) {
            boolean longEnough = (speechFrames - silenceFrames) >= minSpeechFrames;
            float[] segment = longEnough ? Arrays.copyOf(speechBuf, speechSamples) : null;
            resetSpeechOnly();
            return segment;
        }

        if (speechFrames >= maxSpeechFrames) {
            float[] segment = Arrays.copyOf(speechBuf, speechSamples);
            resetSpeechOnly();
            return segment;
        }

        return null;
    }

    /** Flushes any in-progress utterance (e.g. on stream pause/end) if it met minimum speech duration. */
    public float[] flush() {
        float[] segment = null;
        if (inSpeech && (speechFrames - silenceFrames) >= minSpeechFrames && speechSamples > 0) {
            segment = Arrays.copyOf(speechBuf, speechSamples);
        }
        reset();
        return segment;
    }

    public boolean isInSpeech() {
        return inSpeech;
    }

    public void reset() {
        preRoll.clear();
        resetSpeechOnly();
        noiseFloor = 0.005f;
    }

    private void resetSpeechOnly() {
        inSpeech = false;
        speechSamples = 0;
        speechFrames = 0;
        silenceFrames = 0;
    }

    private void append(float[] samples) {
        int needed = speechSamples + samples.length;
        if (needed > speechBuf.length) {
            int nextCap = Math.max(needed, speechBuf.length * 2);
            speechBuf = Arrays.copyOf(speechBuf, nextCap);
        }
        System.arraycopy(samples, 0, speechBuf, speechSamples, samples.length);
        speechSamples += samples.length;
    }

    public static float rms(float[] frame) {
        if (frame == null || frame.length == 0) return 0f;
        double sumSq = 0.0;
        for (float v : frame) sumSq += (double) v * v;
        return (float) Math.sqrt(sumSq / frame.length);
    }
}
