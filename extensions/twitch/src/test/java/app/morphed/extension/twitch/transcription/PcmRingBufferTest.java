package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PcmRingBufferTest {
    @Test
    public void readsBackWrittenSamplesAcrossWrapAround() {
        PcmRingBuffer ring = new PcmRingBuffer(6);
        ring.write(new float[]{1, 2, 3, 4}, 0, 4);
        float[] out = new float[3];
        assertEquals(3, ring.read(out, 3));
        assertArrayEquals(new float[]{1, 2, 3}, out, 0f);

        ring.write(new float[]{5, 6, 7, 8}, 0, 4);
        float[] out2 = new float[5];
        assertEquals(5, ring.read(out2, 5));
        assertArrayEquals(new float[]{4, 5, 6, 7, 8}, out2, 0f);
        assertEquals(0, ring.available());
        assertEquals(0, ring.droppedSamples());
    }

    @Test
    public void overflowDropsOldestSamplesWithoutBlocking() {
        PcmRingBuffer ring = new PcmRingBuffer(4);
        ring.write(new float[]{1, 2, 3}, 0, 3);
        ring.write(new float[]{4, 5, 6}, 0, 3);
        assertEquals(4, ring.available());
        assertEquals(2, ring.droppedSamples());

        float[] out = new float[4];
        assertEquals(4, ring.read(out, 4));
        assertArrayEquals(new float[]{3, 4, 5, 6}, out, 0f);
    }

    @Test
    public void writeLargerThanCapacityKeepsNewestSamples() {
        PcmRingBuffer ring = new PcmRingBuffer(3);
        ring.write(new float[]{10, 20, 30, 40, 50}, 0, 5);
        assertEquals(3, ring.available());
        assertEquals(2, ring.droppedSamples());

        float[] out = new float[3];
        assertEquals(3, ring.read(out, 3));
        assertArrayEquals(new float[]{30, 40, 50}, out, 0f);
    }

    @Test
    public void clearEmptiesBuffer() {
        PcmRingBuffer ring = new PcmRingBuffer(5);
        ring.write(new float[]{1, 2, 3}, 0, 3);
        ring.clear();
        assertEquals(0, ring.available());
        assertEquals(0, ring.read(new float[5], 5));
    }
}
