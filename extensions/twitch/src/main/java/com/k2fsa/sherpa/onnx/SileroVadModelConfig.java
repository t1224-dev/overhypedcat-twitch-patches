package com.k2fsa.sherpa.onnx;

/** Pure-Java mirror of sherpa-onnx v2.0.4 SileroVadModelConfig for JNI compatibility. */
public final class SileroVadModelConfig {
    public String model = "";
    public float threshold = 0.5f;
    public float minSilenceDuration = 0.25f;
    public float minSpeechDuration = 0.25f;
    public int windowSize = 512;
    public float maxSpeechDuration = 5.0f;
}
