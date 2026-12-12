package com.k2fsa.sherpa.onnx;

/**
 * Pure-Java JNI bridge for sherpa-onnx v2.0.4 {@code Vad}.
 * Matches the exact native symbols exported by {@code libsherpa-onnx-jni.so} without depending on Kotlin stdlib,
 * and omits static library loading so native load failures can be handled gracefully without crashing Twitch.
 */
public final class Vad {
    private long ptr;

    public Vad(VadModelConfig config) {
        long p = newFromFile(config);
        if (p == 0L) {
            throw new IllegalStateException("Failed to create native Vad");
        }
        this.ptr = p;
    }

    public synchronized void acceptWaveform(float[] samples) {
        if (ptr == 0L) throw new IllegalStateException("Vad is released");
        acceptWaveform(ptr, samples);
    }

    public synchronized boolean empty() {
        if (ptr == 0L) return true;
        return empty(ptr);
    }

    public synchronized void pop() {
        if (ptr == 0L) return;
        pop(ptr);
    }

    public synchronized void clear() {
        if (ptr == 0L) return;
        clear(ptr);
    }

    public synchronized SpeechSegment front() {
        if (ptr == 0L) throw new IllegalStateException("Vad is released");
        return front(ptr);
    }

    public synchronized boolean isSpeechDetected() {
        if (ptr == 0L) return false;
        return isSpeechDetected(ptr);
    }

    public synchronized void reset() {
        if (ptr == 0L) return;
        reset(ptr);
    }

    public synchronized void flush() {
        if (ptr == 0L) return;
        flush(ptr);
    }

    public synchronized void release() {
        if (ptr != 0L) {
            delete(ptr);
            ptr = 0L;
        }
    }

    @Override
    protected void finalize() throws Throwable {
        try {
            release();
        } finally {
            super.finalize();
        }
    }

    private native long newFromFile(VadModelConfig config);

    private native void delete(long ptr);

    private native void acceptWaveform(long ptr, float[] samples);

    private native boolean empty(long ptr);

    private native void pop(long ptr);

    private native void clear(long ptr);

    private native SpeechSegment front(long ptr);

    private native boolean isSpeechDetected(long ptr);

    private native void reset(long ptr);

    private native void flush(long ptr);
}
