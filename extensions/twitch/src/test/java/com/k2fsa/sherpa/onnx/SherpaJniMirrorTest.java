package com.k2fsa.sherpa.onnx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Reflection contract tests pinning every JNI-visible constructor, field, and native method
 * signature of our pure-Java {@code com.k2fsa.sherpa.onnx} mirror against the verified
 * {@code sherpa-onnx-static-link-onnxruntime-2.0.4.aar} ({@code classes.jar} + {@code libsherpa-onnx-jni.so}).
 *
 * <p>Any mismatch here causes a native {@code SIGABRT} inside JNI {@code GetMethodID}/{@code GetFieldID}
 * that Java {@code try/catch} cannot intercept, so these signatures must stay exact.
 */
public class SherpaJniMirrorTest {

    @Test
    public void speechSegmentConstructorMatchesV204Binary() throws Exception {
        Constructor<SpeechSegment> ctor = SpeechSegment.class.getConstructor(long.class, float[].class);
        assertEquals("(J[F)V", methodDescriptor(void.class, ctor.getParameterTypes()));
        assertField(SpeechSegment.class, "start", "J");
        assertField(SpeechSegment.class, "samples", "[F");

        SpeechSegment seg = ctor.newInstance(12345L, new float[]{0.25f, -0.5f});
        assertEquals(12345L, seg.start);
        assertEquals(2, seg.samples.length);
    }

    @Test
    public void offlineRecognizerResultConstructorMatchesV204Binary() throws Exception {
        Constructor<OfflineRecognizerResult> ctor = OfflineRecognizerResult.class.getConstructor(
                String.class,
                String[].class,
                float[].class,
                String.class,
                String.class,
                String.class,
                float[].class,
                int[].class
        );
        assertEquals(
                "(Ljava/lang/String;[Ljava/lang/String;[FLjava/lang/String;Ljava/lang/String;Ljava/lang/String;[F[I)V",
                methodDescriptor(void.class, ctor.getParameterTypes())
        );
        assertField(OfflineRecognizerResult.class, "text", "Ljava/lang/String;");
        assertField(OfflineRecognizerResult.class, "tokens", "[Ljava/lang/String;");
        assertField(OfflineRecognizerResult.class, "timestamps", "[F");
        assertField(OfflineRecognizerResult.class, "lang", "Ljava/lang/String;");
        assertField(OfflineRecognizerResult.class, "emotion", "Ljava/lang/String;");
        assertField(OfflineRecognizerResult.class, "event", "Ljava/lang/String;");
        assertField(OfflineRecognizerResult.class, "durations", "[F");
        assertField(OfflineRecognizerResult.class, "words", "[I");
    }

    @Test
    public void nativeMethodSignaturesMatchExportedSymbols() throws Exception {
        // Vad
        assertNative(Vad.class, "newFromFile", "(Lcom/k2fsa/sherpa/onnx/VadModelConfig;)J", VadModelConfig.class);
        assertNative(Vad.class, "delete", "(J)V", long.class);
        assertNative(Vad.class, "acceptWaveform", "(J[F)V", long.class, float[].class);
        assertNative(Vad.class, "empty", "(J)Z", long.class);
        assertNative(Vad.class, "pop", "(J)V", long.class);
        assertNative(Vad.class, "clear", "(J)V", long.class);
        assertNative(Vad.class, "front", "(J)Lcom/k2fsa/sherpa/onnx/SpeechSegment;", long.class);
        assertNative(Vad.class, "isSpeechDetected", "(J)Z", long.class);
        assertNative(Vad.class, "reset", "(J)V", long.class);
        assertNative(Vad.class, "flush", "(J)V", long.class);

        // OfflineRecognizer
        assertNative(OfflineRecognizer.class, "newFromFile",
                "(Lcom/k2fsa/sherpa/onnx/OfflineRecognizerConfig;)J", OfflineRecognizerConfig.class);
        assertNative(OfflineRecognizer.class, "delete", "(J)V", long.class);
        assertNative(OfflineRecognizer.class, "createStream", "(J)J", long.class);
        assertNative(OfflineRecognizer.class, "decode", "(JJ)V", long.class, long.class);
        assertNative(OfflineRecognizer.class, "getResult",
                "(J)Lcom/k2fsa/sherpa/onnx/OfflineRecognizerResult;", long.class);

        // OfflineStream
        assertNative(OfflineStream.class, "acceptWaveform", "(J[FI)V", long.class, float[].class, int.class);
        assertNative(OfflineStream.class, "delete", "(J)V", long.class);
    }

    @Test
    public void vadConfigFieldsMatchV204Jni() throws Exception {
        assertField(VadModelConfig.class, "sileroVadModelConfig", "Lcom/k2fsa/sherpa/onnx/SileroVadModelConfig;");
        assertField(VadModelConfig.class, "tenVadModelConfig", "Lcom/k2fsa/sherpa/onnx/TenVadModelConfig;");
        assertField(VadModelConfig.class, "sampleRate", "I");
        assertField(VadModelConfig.class, "numThreads", "I");
        assertField(VadModelConfig.class, "provider", "Ljava/lang/String;");
        assertField(VadModelConfig.class, "debug", "Z");

        assertField(SileroVadModelConfig.class, "model", "Ljava/lang/String;");
        assertField(SileroVadModelConfig.class, "threshold", "F");
        assertField(SileroVadModelConfig.class, "minSilenceDuration", "F");
        assertField(SileroVadModelConfig.class, "minSpeechDuration", "F");
        assertField(SileroVadModelConfig.class, "windowSize", "I");
        assertField(SileroVadModelConfig.class, "maxSpeechDuration", "F");

        assertField(TenVadModelConfig.class, "model", "Ljava/lang/String;");
        assertField(TenVadModelConfig.class, "threshold", "F");
        assertField(TenVadModelConfig.class, "minSilenceDuration", "F");
        assertField(TenVadModelConfig.class, "minSpeechDuration", "F");
        assertField(TenVadModelConfig.class, "windowSize", "I");
        assertField(TenVadModelConfig.class, "maxSpeechDuration", "F");

        VadModelConfig cfg = new VadModelConfig();
        assertNotNull(cfg.sileroVadModelConfig);
        assertNotNull(cfg.tenVadModelConfig);
    }

    @Test
    public void offlineRecognizerAndModelConfigFieldsMatchV204Jni() throws Exception {
        assertField(OfflineRecognizerConfig.class, "featConfig", "Lcom/k2fsa/sherpa/onnx/FeatureConfig;");
        assertField(OfflineRecognizerConfig.class, "modelConfig", "Lcom/k2fsa/sherpa/onnx/OfflineModelConfig;");
        assertField(OfflineRecognizerConfig.class, "hr", "Lcom/k2fsa/sherpa/onnx/HomophoneReplacerConfig;");
        assertField(OfflineRecognizerConfig.class, "decodingMethod", "Ljava/lang/String;");
        assertField(OfflineRecognizerConfig.class, "maxActivePaths", "I");
        assertField(OfflineRecognizerConfig.class, "hotwordsFile", "Ljava/lang/String;");
        assertField(OfflineRecognizerConfig.class, "hotwordsScore", "F");
        assertField(OfflineRecognizerConfig.class, "ruleFsts", "Ljava/lang/String;");
        assertField(OfflineRecognizerConfig.class, "ruleFars", "Ljava/lang/String;");
        assertField(OfflineRecognizerConfig.class, "blankPenalty", "F");
        assertField(OfflineRecognizerConfig.class, "ctcFstDecoderConfig",
                "Lcom/k2fsa/sherpa/onnx/OfflineCtcFstDecoderConfig;");

        assertField(FeatureConfig.class, "sampleRate", "I");
        assertField(FeatureConfig.class, "featureDim", "I");
        assertField(FeatureConfig.class, "dither", "F");

        assertField(HomophoneReplacerConfig.class, "dictDir", "Ljava/lang/String;");
        assertField(HomophoneReplacerConfig.class, "lexicon", "Ljava/lang/String;");
        assertField(HomophoneReplacerConfig.class, "ruleFsts", "Ljava/lang/String;");

        assertField(OfflineCtcFstDecoderConfig.class, "graph", "Ljava/lang/String;");
        assertField(OfflineCtcFstDecoderConfig.class, "maxActive", "I");

        assertField(QnnConfig.class, "backendLib", "Ljava/lang/String;");
        assertField(QnnConfig.class, "contextBinary", "Ljava/lang/String;");
        assertField(QnnConfig.class, "systemLib", "Ljava/lang/String;");
        assertField(QnnConfig.class, "htpPerfMode", "Z");

        assertField(OfflineModelConfig.class, "transducer", "Lcom/k2fsa/sherpa/onnx/OfflineTransducerModelConfig;");
        assertField(OfflineModelConfig.class, "paraformer", "Lcom/k2fsa/sherpa/onnx/OfflineParaformerModelConfig;");
        assertField(OfflineModelConfig.class, "whisper", "Lcom/k2fsa/sherpa/onnx/OfflineWhisperModelConfig;");
        assertField(OfflineModelConfig.class, "fireRedAsr", "Lcom/k2fsa/sherpa/onnx/OfflineFireRedAsrModelConfig;");
        assertField(OfflineModelConfig.class, "moonshine", "Lcom/k2fsa/sherpa/onnx/OfflineMoonshineModelConfig;");
        assertField(OfflineModelConfig.class, "nemo", "Lcom/k2fsa/sherpa/onnx/OfflineNemoEncDecCtcModelConfig;");
        assertField(OfflineModelConfig.class, "senseVoice", "Lcom/k2fsa/sherpa/onnx/OfflineSenseVoiceModelConfig;");
        assertField(OfflineModelConfig.class, "dolphin", "Lcom/k2fsa/sherpa/onnx/OfflineDolphinModelConfig;");
        assertField(OfflineModelConfig.class, "zipformerCtc", "Lcom/k2fsa/sherpa/onnx/OfflineZipformerCtcModelConfig;");
        assertField(OfflineModelConfig.class, "wenetCtc", "Lcom/k2fsa/sherpa/onnx/OfflineWenetCtcModelConfig;");
        assertField(OfflineModelConfig.class, "omnilingual", "Lcom/k2fsa/sherpa/onnx/OfflineOmnilingualAsrCtcModelConfig;");
        assertField(OfflineModelConfig.class, "medasr", "Lcom/k2fsa/sherpa/onnx/OfflineMedAsrCtcModelConfig;");
        assertField(OfflineModelConfig.class, "funasrNano", "Lcom/k2fsa/sherpa/onnx/OfflineFunAsrNanoModelConfig;");
        assertField(OfflineModelConfig.class, "qwen3Asr", "Lcom/k2fsa/sherpa/onnx/OfflineQwen3AsrModelConfig;");
        assertField(OfflineModelConfig.class, "fireRedAsrCtc", "Lcom/k2fsa/sherpa/onnx/OfflineFireRedAsrCtcModelConfig;");
        assertField(OfflineModelConfig.class, "canary", "Lcom/k2fsa/sherpa/onnx/OfflineCanaryModelConfig;");
        assertField(OfflineModelConfig.class, "cohereTranscribe", "Lcom/k2fsa/sherpa/onnx/OfflineCohereTranscribeModelConfig;");
        assertField(OfflineModelConfig.class, "w2vBertCtc", "Lcom/k2fsa/sherpa/onnx/OfflineW2vBertCtcModelConfig;");
        assertField(OfflineModelConfig.class, "kaldi", "Lcom/k2fsa/sherpa/onnx/KaldiModelConfig;");
        assertField(OfflineModelConfig.class, "teleSpeech", "Ljava/lang/String;");
        assertField(OfflineModelConfig.class, "numThreads", "I");
        assertField(OfflineModelConfig.class, "debug", "Z");
        assertField(OfflineModelConfig.class, "provider", "Ljava/lang/String;");
        assertField(OfflineModelConfig.class, "modelType", "Ljava/lang/String;");
        assertField(OfflineModelConfig.class, "tokens", "Ljava/lang/String;");
        assertField(OfflineModelConfig.class, "modelingUnit", "Ljava/lang/String;");
        assertField(OfflineModelConfig.class, "bpeVocab", "Ljava/lang/String;");

        assertField(OfflineTransducerModelConfig.class, "encoder", "Ljava/lang/String;");
        assertField(OfflineTransducerModelConfig.class, "decoder", "Ljava/lang/String;");
        assertField(OfflineTransducerModelConfig.class, "joiner", "Ljava/lang/String;");
        assertField(OfflineTransducerModelConfig.class, "qnnConfig", "Lcom/k2fsa/sherpa/onnx/QnnConfig;");

        // Nested defaults must be non-null so JNI never dereferences a null sub-config.
        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
        assertNotNull(cfg.featConfig);
        assertNotNull(cfg.modelConfig);
        assertNotNull(cfg.hr);
        assertNotNull(cfg.ctcFstDecoderConfig);
        assertNotNull(cfg.modelConfig.transducer);
        assertNotNull(cfg.modelConfig.transducer.qnnConfig);
        assertNotNull(cfg.modelConfig.paraformer.qnnConfig);
        assertNotNull(cfg.modelConfig.whisper.qnnConfig);
        assertNotNull(cfg.modelConfig.moonshine.qnnConfig);
        assertNotNull(cfg.modelConfig.nemo.qnnConfig);
        assertNotNull(cfg.modelConfig.senseVoice.qnnConfig);
        assertNotNull(cfg.modelConfig.zipformerCtc.qnnConfig);
        assertNotNull(cfg.modelConfig.kaldi);
    }

    private static void assertField(Class<?> cls, String name, String expectedDescriptor) throws Exception {
        Field f = cls.getDeclaredField(name);
        assertEquals(cls.getSimpleName() + "." + name, expectedDescriptor, typeDescriptor(f.getType()));
    }

    private static void assertNative(Class<?> cls, String name, String expectedDescriptor, Class<?>... params)
            throws Exception {
        Method m = cls.getDeclaredMethod(name, params);
        assertTrue(cls.getSimpleName() + "." + name + " must be native", Modifier.isNative(m.getModifiers()));
        assertEquals(cls.getSimpleName() + "." + name, expectedDescriptor,
                methodDescriptor(m.getReturnType(), m.getParameterTypes()));
    }

    private static String methodDescriptor(Class<?> returnType, Class<?>[] params) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : params) sb.append(typeDescriptor(p));
        sb.append(')').append(typeDescriptor(returnType));
        return sb.toString();
    }

    private static String typeDescriptor(Class<?> c) {
        if (c == void.class) return "V";
        if (c == boolean.class) return "Z";
        if (c == byte.class) return "B";
        if (c == char.class) return "C";
        if (c == short.class) return "S";
        if (c == int.class) return "I";
        if (c == long.class) return "J";
        if (c == float.class) return "F";
        if (c == double.class) return "D";
        if (c.isArray()) return "[" + typeDescriptor(c.getComponentType());
        return "L" + c.getName().replace('.', '/') + ";";
    }
}
