package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SubtitleBufferTest {
    @Test
    public void normalizesTokensWhitespaceAndRejectsEmptyOrPunctuationOnly() {
        assertEquals("こんにちは 世界", SubtitleBuffer.normalize("  <blk>こんにちは\u3000\u2581世界<unk>  "));
        assertEquals("", SubtitleBuffer.normalize("   "));
        assertEquals("", SubtitleBuffer.normalize("。。。！？"));
        assertEquals("", SubtitleBuffer.normalize("<blk><s></s>"));
        assertEquals("", SubtitleBuffer.normalize(null));
    }

    @Test
    public void wrapsJapanesePreferringPunctuationBreak() {
        String text = "今日はTwitchの配信を見ています。これからゲームを始めます！";
        List<String> lines = SubtitleBuffer.wrapLines(text, 22);
        assertEquals(Arrays.asList("今日はTwitchの配信を見ています。", "これからゲームを始めます！"), lines);
    }

    @Test
    public void avoidsOrphanPunctuationAtLineStart() {
        String text = "あいうえおかきくけこ。さしすせそ";
        List<String> lines = SubtitleBuffer.wrapLines(text, 10);
        assertEquals(Arrays.asList("あいうえおかきくけこ。", "さしすせそ"), lines);
    }

    @Test
    public void keepsOnlyLatestTwoLinesAndExpiresAfterTimeout() {
        SubtitleBuffer buf = new SubtitleBuffer(2, 24, 5_000);
        assertTrue(buf.append("一行目の字幕です", 1_000));
        assertEquals(Collections.singletonList("一行目の字幕です"), buf.visibleLines(1_500));

        assertTrue(buf.append("二行目の字幕です", 2_000));
        assertEquals(Arrays.asList("一行目の字幕です", "二行目の字幕です"), buf.visibleLines(2_500));

        // Duplicate within window is ignored
        assertFalse(buf.append("二行目の字幕です", 3_000));

        // Third line rolls out the oldest line
        assertTrue(buf.append("三行目の字幕です", 4_000));
        assertEquals(Arrays.asList("二行目の字幕です", "三行目の字幕です"), buf.visibleLines(4_500));
        assertEquals(4_500, buf.remainingMs(4_500));

        // After expiry timeout, visible lines clear automatically
        assertEquals(Collections.emptyList(), buf.visibleLines(9_000));
        assertEquals(0, buf.remainingMs(9_000));
    }
}
