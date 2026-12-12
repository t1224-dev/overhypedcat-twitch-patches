package app.morphed.extension.twitch.transcription;

/**
 * Bounded float PCM ring buffer bridging the real-time audio renderer thread and the background
 * speech recognition thread.
 *
 * <p>{@link #write} never blocks: if the recognizer falls behind, the oldest unread samples are
 * overwritten so playback audio can never stall.
 */
public final class PcmRingBuffer {
    private final float[] data;
    private int readPos;
    private int size;
    private long droppedSamples;

    public PcmRingBuffer(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.data = new float[capacity];
    }

    public int capacity() {
        return data.length;
    }

    public synchronized int available() {
        return size;
    }

    public synchronized long droppedSamples() {
        return droppedSamples;
    }

    /** Appends samples; drops the oldest unread samples if capacity would be exceeded. */
    public synchronized void write(float[] samples, int offset, int length) {
        if (samples == null || length <= 0) return;
        int cap = data.length;
        int srcOffset = offset;
        int count = length;
        if (count >= cap) {
            int skip = count - cap;
            droppedSamples += size + skip;
            srcOffset += skip;
            count = cap;
            readPos = 0;
            size = 0;
        } else if (size + count > cap) {
            int overflow = (size + count) - cap;
            readPos = (readPos + overflow) % cap;
            size -= overflow;
            droppedSamples += overflow;
        }
        int writePos = (readPos + size) % cap;
        int first = Math.min(count, cap - writePos);
        System.arraycopy(samples, srcOffset, data, writePos, first);
        int second = count - first;
        if (second > 0) {
            System.arraycopy(samples, srcOffset + first, data, 0, second);
        }
        size += count;
    }

    /** Drains up to {@code maxLen} samples into {@code dest} starting at index 0. */
    public synchronized int read(float[] dest, int maxLen) {
        if (dest == null || maxLen <= 0 || size == 0) return 0;
        int count = Math.min(size, Math.min(maxLen, dest.length));
        int cap = data.length;
        int first = Math.min(count, cap - readPos);
        System.arraycopy(data, readPos, dest, 0, first);
        int second = count - first;
        if (second > 0) {
            System.arraycopy(data, 0, dest, first, second);
        }
        readPos = (readPos + count) % cap;
        size -= count;
        return count;
    }

    public synchronized void clear() {
        readPos = 0;
        size = 0;
    }
}
