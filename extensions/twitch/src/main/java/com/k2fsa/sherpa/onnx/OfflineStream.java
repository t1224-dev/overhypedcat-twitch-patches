package com.k2fsa.sherpa.onnx;

/**
 * Pure-Java JNI bridge for sherpa-onnx v2.0.4 {@code OfflineStream}.
 * Does not call {@code System.loadLibrary} in a static block; caller loads the native library explicitly.
 */
public final class OfflineStream {
    private long ptr;

    public OfflineStream(long ptr) {
        this.ptr = ptr;
    }

    public synchronized long getPtr() {
        return ptr;
    }

    public synchronized void acceptWaveform(float[] samples, int sampleRate) {
        if (ptr == 0L) throw new IllegalStateException("OfflineStream is released");
        acceptWaveform(ptr, samples, sampleRate);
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

    private native void acceptWaveform(long ptr, float[] samples, int sampleRate);

    private native void delete(long ptr);
}
