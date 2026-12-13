package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Canvas;
import android.graphics.Paint;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphed.extension.twitch.settings.PatchSettings;

public class DanmakuViewTest {
    private static final class RecordingCanvas extends Canvas {
        final List<String> drawnTexts = new ArrayList<>();

        @Override
        public void drawText(String text, float x, float y, Paint paint) {
            drawnTexts.add(text);
        }
    }

    @Before
    public void setUp() {
        PatchSettings.setForTest(true, false);
        EmoteManager.resetForTest(null, Runnable::run, () -> 1_000L);
    }

    @After
    public void tearDown() {
        EmoteManager.resetForTest(null, null, null);
    }

    @Test
    public void emoteDrawFailureFallsBackToTextWithoutStoppingDanmaku() {
        DanmakuView view = new DanmakuView(null);
        Emote broken = new Emote("KEKW", "id1", Emote.Provider.SEVEN_TV, "https://example.com/1", false, false, 64, 64);
        EmoteCatalog catalog = EmoteCatalog.merge(
                Collections.emptyList(), Collections.emptyList(), Collections.singletonList(broken),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        List<EmoteTokenizer.Segment> segs = EmoteTokenizer.tokenize("hi KEKW bye", catalog);
        assertEquals(3, segs.size());

        AtomicInteger stopCount = new AtomicInteger();
        EmoteAsset failingAsset = EmoteAsset.createForTest(64, 64, true, 16384, stopCount::incrementAndGet, () -> {
            throw new IllegalStateException("canvas boom");
        });
        failingAsset.retainDisplay();

        EmoteAsset[] assets = new EmoteAsset[segs.size()];
        assets[1] = failingAsset;
        TwitchIrc.Message msg = new TwitchIrc.Message("m1", "u", "u", "hi KEKW bye", -1, "1");
        DanmakuView.Flowing comment = new DanmakuView.Flowing(
                msg, segs, assets, new EmoteAsset[segs.size()][], 0, 100f, 36f, true, 0L);

        RecordingCanvas canvas = new RecordingCanvas();
        view.drawFlowing(canvas, comment, 10f, 50f, -30f, 40f, 255, true, 100L);

        assertFalse("danmaku must not stop on emote draw error", view.isDrawFailedForTest());
        assertFalse("single failure must not disable emotes yet", EmoteManager.isDisabled());
        assertNull("broken asset cleared from flowing comment", comment.assets[1]);
        assertEquals("display ref released and stopped", 1, stopCount.get());
        assertTrue("fallback text drawn", canvas.drawnTexts.contains("KEKW"));
        assertTrue("surrounding text still drawn", canvas.drawnTexts.contains("hi ") && canvas.drawnTexts.contains(" bye"));
    }

    @Test
    public void overlayDrawFailureFallsBackAndRepeatedFailuresDisableOnlyEmotes() {
        DanmakuView view = new DanmakuView(null);
        Emote base = new Emote("peepo", "b1", Emote.Provider.SEVEN_TV, "https://example.com/b", false, false, 64, 64);
        Emote overlay = new Emote("hat", "o1", Emote.Provider.SEVEN_TV, "https://example.com/o", false, true, 64, 64);
        List<Emote> list = new ArrayList<>();
        list.add(base);
        list.add(overlay);
        EmoteCatalog catalog = EmoteCatalog.merge(
                Collections.emptyList(), Collections.emptyList(), list,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());

        for (int attempt = 0; attempt < EmoteManager.MAX_FATAL_ERRORS; attempt++) {
            List<EmoteTokenizer.Segment> segs = EmoteTokenizer.tokenize("peepo hat", catalog);
            AtomicInteger baseDrawn = new AtomicInteger();
            EmoteAsset okBase = EmoteAsset.createForTest(64, 64, false, 16384, null, baseDrawn::incrementAndGet);
            EmoteAsset badOv = EmoteAsset.createForTest(64, 64, false, 16384, null, () -> {
                throw new RuntimeException("overlay boom");
            });
            okBase.retainDisplay();
            badOv.retainDisplay();
            EmoteAsset[] assets = new EmoteAsset[]{okBase};
            EmoteAsset[][] ovs = new EmoteAsset[][]{new EmoteAsset[]{badOv}};
            TwitchIrc.Message msg = new TwitchIrc.Message("m" + attempt, "u", "u", "peepo hat", -1, "1");
            DanmakuView.Flowing comment = new DanmakuView.Flowing(
                    msg, segs, assets, ovs, 0, 100f, 36f, true, 0L);

            RecordingCanvas canvas = new RecordingCanvas();
            view.drawFlowing(canvas, comment, 10f, 50f, -30f, 40f, 255, true, 100L);

            assertEquals("base emote drew", 1, baseDrawn.get());
            assertNull("failing overlay cleared", comment.overlayAssets[0][0]);
            assertTrue("overlay name drawn as text fallback", canvas.drawnTexts.contains("hat"));
            comment.releaseAssets();
        }

        assertFalse("danmaku view drawFailed must remain false", view.isDrawFailedForTest());
        assertTrue("repeated emote failures disable emotes only", EmoteManager.isDisabled());
    }
}
