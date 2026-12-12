package app.morphed.extension.twitch.transcription;

import java.util.Arrays;

/**
 * Streaming mono resampler targeting 16 kHz ({@link #TARGET_RATE}) for speech recognition and VAD.
 *
 * <p>Twitch/IVS streams are almost always 48 kHz, which is an exact 3:1 integer multiple of 16 kHz.
 * For 48 kHz input this uses a 9-tap symmetric low-pass FIR filter (Hamming-windowed sinc, ~7 kHz cutoff)
 * before decimating by 3, preserving filter state across buffer boundaries with minimal CPU cost.
 * For 16 kHz input it copies directly; for any other rate (e.g. 44.1 kHz) it uses stateful linear interpolation.
 */
public final class AudioResampler {
    public static final int TARGET_RATE = 16_000;
    private static final int FAST_RATE = 48_000;

    // 9-tap symmetric Hamming-windowed sinc low-pass FIR (fc = 0.145 * fs = 6.96 kHz at 48 kHz), normalized to sum 1.
    private static final float[] FIR_48K_TO_16K = {
            -0.008568f, -0.017605f, 0.056199f, 0.251284f, 0.437380f,
            0.251284f, 0.056199f, -0.017605f, -0.008568f
    };
    private static final int FIR_HISTORY = FIR_48K_TO_16K.length - 1; // 8 samples

    private int inputRate;
    private final float[] firHistory = new float[FIR_HISTORY];
    private int firPhase; // 0..2 phase modulo 3 into next 48 kHz chunk

    private double linearPos;
    private float linearPrev;
    private boolean linearHasPrev;

    private float[] monoScratch = new float[0];
    private float[] outScratch = new float[0];

    public AudioResampler() {
        this(FAST_RATE);
    }

    public AudioResampler(int inputRate) {
        reset(inputRate);
    }

    public int inputRate() {
        return inputRate;
    }

    public void reset(int newInputRate) {
        this.inputRate = newInputRate > 0 ? newInputRate : FAST_RATE;
        Arrays.fill(firHistory, 0f);
        firPhase = 0;
        linearPos = 0.0;
        linearPrev = 0f;
        linearHasPrev = false;
    }

    /**
     * Mixes stereo {@code left}/{@code right} float buffers to mono and resamples to 16 kHz.
     *
     * @return a newly sized {@code float[]} of 16 kHz mono samples (possibly length 0 if input is very short).
     */
    public float[] processStereo(float[] left, float[] right, int frames, int sampleRate) {
        if (frames <= 0 || left == null) return new float[0];
        if (sampleRate > 0 && sampleRate != inputRate) reset(sampleRate);
        ensureMono(frames);
        if (right == null || right == left) {
            System.arraycopy(left, 0, monoScratch, 0, frames);
        } else {
            for (int i = 0; i < frames; i++) {
                monoScratch[i] = 0.5f * (left[i] + right[i]);
            }
        }
        return processMono(monoScratch, frames, this.inputRate);
    }

    /** Resamples a mono float buffer of length {@code frames} at {@code sampleRate} to 16 kHz. */
    public float[] processMono(float[] mono, int frames, int sampleRate) {
        if (frames <= 0 || mono == null) return new float[0];
        if (sampleRate > 0 && sampleRate != inputRate) reset(sampleRate);
        if (inputRate == TARGET_RATE) {
            return Arrays.copyOf(mono, frames);
        }
        if (inputRate == FAST_RATE) {
            return decimate48kTo16k(mono, frames);
        }
        return resampleLinear(mono, frames);
    }

    private float[] decimate48kTo16k(float[] mono, int frames) {
        int maxOut = (frames + 2) / 3;
        ensureOut(maxOut);
        int outCount = 0;
        int idx = firPhase;
        while (idx < frames) {
            float acc = 0f;
            // Convolve FIR_48K_TO_16K centered on history + current chunk at position (FIR_HISTORY + idx)
            // using samples [idx - 8 .. idx].
            for (int k = 0; k < FIR_48K_TO_16K.length; k++) {
                int sIdx = idx - FIR_HISTORY + k;
                float sample = sIdx < 0 ? firHistory[FIR_HISTORY + sIdx] : mono[sIdx];
                acc += sample * FIR_48K_TO_16K[k];
            }
            outScratch[outCount++] = acc;
            idx += 3;
        }
        firPhase = idx - frames; // 0, 1, or 2
        // Update 8-sample FIR tail history
        if (frames >= FIR_HISTORY) {
            System.arraycopy(mono, frames - FIR_HISTORY, firHistory, 0, FIR_HISTORY);
        } else {
            int keep = FIR_HISTORY - frames;
            System.arraycopy(firHistory, frames, firHistory, 0, keep);
            System.arraycopy(mono, 0, firHistory, keep, frames);
        }
        return Arrays.copyOf(outScratch, outCount);
    }

    private float[] resampleLinear(float[] mono, int frames) {
        double step = (double) inputRate / TARGET_RATE;
        int maxOut = (int) Math.ceil(frames / step) + 2;
        ensureOut(maxOut);
        int outCount = 0;

        double pos = linearPos;
        if (!linearHasPrev) {
            linearPrev = mono[0];
            linearHasPrev = true;
        }
        // Treat linearPrev as sample at index -1 and mono[0..frames-1] at 0..frames-1.
        while (pos < frames - 1) {
            int i0 = (int) Math.floor(pos);
            double frac = pos - i0;
            float s0 = i0 < 0 ? linearPrev : mono[i0];
            float s1 = mono[i0 + 1];
            outScratch[outCount++] = (float) (s0 + (s1 - s0) * frac);
            pos += step;
        }
        // Carry fractional position relative to next chunk where mono[frames - 1] becomes index -1.
        linearPos = pos - frames;
        linearPrev = mono[frames - 1];
        return Arrays.copyOf(outScratch, outCount);
    }

    private void ensureMono(int frames) {
        if (monoScratch.length < frames) monoScratch = new float[frames];
    }

    private void ensureOut(int size) {
        if (outScratch.length < size) outScratch = new float[size];
    }
}
