package com.k2fsa.sherpa.onnx;

/** Pure-Java mirror of sherpa-onnx v2.0.4 VadModelConfig for JNI compatibility. */
public final class VadModelConfig {
    public SileroVadModelConfig sileroVadModelConfig = new SileroVadModelConfig();
    public TenVadModelConfig tenVadModelConfig = new TenVadModelConfig();
    public int sampleRate = 16000;
    public int numThreads = 1;
    public String provider = "cpu";
    public boolean debug = false;
}
