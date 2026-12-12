package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class SpeechSegmenterTest {
    private static float[] tone(float amplitude) {
        float[] frame = new float[SpeechSegmenter.FRAME_SAMPLES];
        Arrays.fill(frame, amplitude);
        return frame;
    }

    @Test
    public void silenceNeverEmitsSegment() {
        SpeechSegmenter seg = new SpeechSegmenter(0.02f, 4, 4, 50);
        for (int i = 0; i < 40; i++) {
            assertNull(seg.accept(tone(0.001f)));
        }
        assertFalse(seg.isInSpeech());
        assertNull(seg.flush());
    }

    @Test
    public void shortSpikeBelowMinimumSpeechIsDiscarded() {
        SpeechSegmenter seg = new SpeechSegmenter(0.02f, 5, 3, 50);
        assertNull(seg.accept(tone(0.1f)));
        assertNull(seg.accept(tone(0.1f)));
        for (int i = 0; i < 5; i++) {
            assertNull("spike shorter than minSpeechFrames should not emit", seg.accept(tone(0.0f)));
        }
        assertFalse(seg.isInSpeech());
    }

    @Test
    public void speechFollowedBySilenceEmitsCompleteUtteranceWithPreRoll() {
        SpeechSegmenter seg = new SpeechSegmenter(0.02f, 4, 3, 50);
        // 3 frames of pre-roll silence
        for (int i = 0; i < 3; i++) assertNull(seg.accept(tone(0.001f)));
        // 6 frames of speech
        for (int i = 0; i < 6; i++) assertNull(seg.accept(tone(0.1f)));
        assertTrue(seg.isInSpeech());
        // 2 frames of trailing silence: not enough yet
        assertNull(seg.accept(tone(0.0f)));
        assertNull(seg.accept(tone(0.0f)));
        // 3rd silence frame completes utterance
        float[] utterance = seg.accept(tone(0.0f));
        assertNotNull(utterance);
        // 3 pre-roll + 6 speech + 3 silence = 12 frames
        assertTrue("expected >= 12 frames", utterance.length >= 12 * SpeechSegmenter.FRAME_SAMPLES);
        assertFalse(seg.isInSpeech());
    }

    @Test
    public void longUninterruptedSpeechEmitsAtMaxDurationCap() {
        SpeechSegmenter seg = new SpeechSegmenter(0.02f, 4, 5, 10);
        float[] emitted = null;
        for (int i = 0; i < 10; i++) {
            emitted = seg.accept(tone(0.15f));
        }
        assertNotNull("should emit when maxSpeechFrames is reached", emitted);
        assertTrue(emitted.length >= 10 * SpeechSegmenter.FRAME_SAMPLES);
        assertFalse(seg.isInSpeech());
    }

    @Test
    public void flushEmitsInProgressUtteranceWhenLongEnough() {
        SpeechSegmenter seg = new SpeechSegmenter(0.02f, 4, 5, 50);
        for (int i = 0; i < 5; i++) assertNull(seg.accept(tone(0.1f)));
        float[] flushed = seg.flush();
        assertNotNull(flushed);
        assertTrue(flushed.length >= 5 * SpeechSegmenter.FRAME_SAMPLES);
        assertFalse(seg.isInSpeech());
    }
}
