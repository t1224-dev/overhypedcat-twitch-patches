package com.k2fsa.sherpa.onnx;

/** Pure-Java mirror of sherpa-onnx v2.0.4 OfflineTransducerModelConfig for JNI compatibility. */
public final class OfflineTransducerModelConfig {
    public String encoder = "";
    public String decoder = "";
    public String joiner = "";
    public QnnConfig qnnConfig = new QnnConfig();
}
