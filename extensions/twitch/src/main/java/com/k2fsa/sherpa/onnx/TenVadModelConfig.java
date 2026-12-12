package com.k2fsa.sherpa.onnx;

/** Pure-Java mirror of sherpa-onnx v2.0.4 TenVadModelConfig for JNI compatibility. */
public final class TenVadModelConfig {
    public String model = "";
    public float threshold = 0.5f;
    public float minSilenceDuration = 0.25f;
    public float minSpeechDuration = 0.25f;
    public int windowSize = 256;
    public float maxSpeechDuration = 5.0f;
}
