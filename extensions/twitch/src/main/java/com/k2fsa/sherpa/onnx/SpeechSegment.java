package com.k2fsa.sherpa.onnx;

/**
 * Constructed directly by native {@code Java_com_k2fsa_sherpa_onnx_Vad_front}.
 * Constructor signature {@code (J[F)V} must remain exact.
 *
 * <p>Verified against official {@code sherpa-onnx-static-link-onnxruntime-2.0.4.aar}
 * (SHA-256 {@code 0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087}):
 * <ul>
 *   <li>{@code classes.jar} ({@code javap -p -s}):
 *       {@code public com.k2fsa.sherpa.onnx.SpeechSegment(long, float[]);} &mdash; {@code descriptor: (J[F)V}</li>
 *   <li>{@code jni/arm64-v8a/libsherpa-onnx-jni.so} ({@code strings}):
 *       {@code (J[F)V} = 1 match; legacy {@code (I[F)V} = 0 matches.</li>
 * </ul>
 */
public final class SpeechSegment {
    public final long start;
    public final float[] samples;

    public SpeechSegment(long start, float[] samples) {
        this.start = start;
        this.samples = samples != null ? samples : new float[0];
    }
}
