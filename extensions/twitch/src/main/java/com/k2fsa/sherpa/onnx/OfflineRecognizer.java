package com.k2fsa.sherpa.onnx;

/**
 * Pure-Java JNI bridge for sherpa-onnx v2.0.4 {@code OfflineRecognizer}.
 * Matches the exact native symbols exported by {@code libsherpa-onnx-jni.so} without depending on Kotlin stdlib,
 * and omits static library loading so native load failures can be handled gracefully without crashing Twitch.
 */
public final class OfflineRecognizer {
    private long ptr;

    public OfflineRecognizer(OfflineRecognizerConfig config) {
        long p = newFromFile(config);
        if (p == 0L) {
            throw new IllegalStateException("Failed to create native OfflineRecognizer");
        }
        this.ptr = p;
    }

    public synchronized OfflineStream createStream() {
        if (ptr == 0L) throw new IllegalStateException("OfflineRecognizer is released");
        long p = createStream(ptr);
        if (p == 0L) throw new IllegalStateException("Failed to create native OfflineStream");
        return new OfflineStream(p);
    }

    public synchronized void decode(OfflineStream stream) {
        if (ptr == 0L) throw new IllegalStateException("OfflineRecognizer is released");
        long sp = stream.getPtr();
        if (sp == 0L) throw new IllegalStateException("OfflineStream is released");
        decode(ptr, sp);
    }

    public synchronized OfflineRecognizerResult getResult(OfflineStream stream) {
        if (ptr == 0L) throw new IllegalStateException("OfflineRecognizer is released");
        long sp = stream.getPtr();
        if (sp == 0L) throw new IllegalStateException("OfflineStream is released");
        return getResult(sp);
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

    private native long newFromFile(OfflineRecognizerConfig config);

    private native void delete(long ptr);

    private native long createStream(long ptr);

    private native void decode(long ptr, long streamPtr);

    private native OfflineRecognizerResult getResult(long streamPtr);
}
