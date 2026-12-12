package com.k2fsa.sherpa.onnx;

/**
 * Constructed directly by native {@code Java_com_k2fsa_sherpa_onnx_Vad_front}.
 * Constructor signature {@code (J[F)V} must remain exact.
 */
public final class SpeechSegment {
    public final long start;
    public final float[] samples;

    public SpeechSegment(long start, float[] samples) {
        this.start = start;
        this.samples = samples != null ? samples : new float[0];
    }
}
