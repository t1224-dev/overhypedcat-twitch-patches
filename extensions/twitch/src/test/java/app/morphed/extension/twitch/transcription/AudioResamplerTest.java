package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class AudioResamplerTest {
    @Test
    public void decimates48kTo16kPreservingDcAcrossUnevenChunks() {
        AudioResampler resampler = new AudioResampler(48_000);
        int totalIn = 0;
        int totalOut = 0;
        // Feed uneven chunk sizes (not multiples of 3) to test phase & FIR history continuity.
        int[] chunks = {100, 17, 250, 960, 113};
        float lastOut = 0f;
        for (int len : chunks) {
            float[] dc = new float[len];
            Arrays.fill(dc, 0.5f);
            float[] out = resampler.processMono(dc, len, 48_000);
            totalIn += len;
            totalOut += out.length;
            if (out.length > 0) lastOut = out[out.length - 1];
        }
        assertEquals(totalIn / 3, totalOut);
        assertEquals("DC gain should converge to 0.5", 0.5f, lastOut, 0.005f);
    }

    @Test
    public void averagesStereoChannelsToMono() {
        AudioResampler resampler = new AudioResampler(16_000);
        float[] left = {1.0f, 0.4f, -0.6f, 0.0f};
        float[] right = {0.0f, 0.6f, 0.6f, -1.0f};
        float[] out = resampler.processStereo(left, right, 4, 16_000);
        assertEquals(4, out.length);
        assertEquals(0.5f, out[0], 1e-6f);
        assertEquals(0.5f, out[1], 1e-6f);
        assertEquals(0.0f, out[2], 1e-6f);
        assertEquals(-0.5f, out[3], 1e-6f);
    }

    @Test
    public void linearResamplerConverts44100To16000WithAccurateLengthAndDc() {
        AudioResampler resampler = new AudioResampler(44_100);
        int totalOut = 0;
        float last = 0f;
        for (int c = 0; c < 10; c++) {
            float[] in = new float[4410];
            Arrays.fill(in, 0.25f);
            float[] out = resampler.processMono(in, in.length, 44_100);
            totalOut += out.length;
            if (out.length > 0) last = out[out.length - 1];
        }
        // 1 second of 44.1 kHz -> ~16,000 samples at 16 kHz.
        assertTrue("expected ~16000 samples, got " + totalOut, Math.abs(totalOut - 16_000) <= 2);
        assertEquals(0.25f, last, 1e-4f);
    }

    @Test
    public void rateChangeResetsStateCleanly() {
        AudioResampler resampler = new AudioResampler(48_000);
        float[] in48 = new float[300];
        Arrays.fill(in48, 1.0f);
        assertEquals(100, resampler.processMono(in48, in48.length, 48_000).length);

        float[] in16 = {0.1f, 0.2f, 0.3f};
        float[] out16 = resampler.processMono(in16, in16.length, 16_000);
        assertEquals(16_000, resampler.inputRate());
        assertEquals(3, out16.length);
        assertEquals(0.2f, out16[1], 1e-6f);
    }
}
