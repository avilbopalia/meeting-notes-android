# Meeting Notes R8 keep rules.
# Release builds run with minify + resource shrinking; these rules protect the
# reflective/JNI surfaces that obfuscation would break.

# Sherpa-onnx vendored API: JNI looks up native methods by class+name and reads
# config data-class fields / constructs result classes reflectively. Keep only
# the exact classes used or passed across JNI (no package-wide wildcard).
-keep class com.k2fsa.sherpa.onnx.OnlineRecognizer { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineStream { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizer { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineStream { *; }
-keep class com.k2fsa.sherpa.onnx.SpokenLanguageIdentification { *; }
-keep class com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationConfig { *; }
-keep class com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationWhisperConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization { *; }
-keep class com.k2fsa.sherpa.onnx.FeatureConfig { *; }
-keep class com.k2fsa.sherpa.onnx.EndpointRule { *; }
-keep class com.k2fsa.sherpa.onnx.EndpointConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineNeMoCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineToneCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineLMConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineCtcFstDecoderConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineRecognizerConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OnlineRecognizerResult { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizerResult { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineDolphinModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineZipformerCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineWenetCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineMedAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineCohereTranscribeModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineFireRedAsrModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineRecognizerConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig { *; }
-keep class com.k2fsa.sherpa.onnx.FastClusteringConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig { *; }
-keep class com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationSegment { *; }
-keep class com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig { *; }
-keep class com.k2fsa.sherpa.onnx.HomophoneReplacerConfig { *; }
-keep class com.k2fsa.sherpa.onnx.QnnConfig { *; }

# Room: generated implementations (MeetingDatabase_Impl) are found reflectively,
# and entities, DAOs, and query projection POJOs are mapped by Room.
-keep class com.meetingnotes.app.data.MeetingDatabase* { *; }
-keep @androidx.room.Entity class com.meetingnotes.app.data.** { *; }
-keep @androidx.room.Database class com.meetingnotes.app.data.** { *; }
-keep @androidx.room.Dao interface com.meetingnotes.app.data.** { *; }
-keep class com.meetingnotes.app.data.SegmentSearchHit { *; }
-keep class com.meetingnotes.app.data.ActionItemRow { *; }

# WorkManager instantiates workers reflectively by class name.
-keep class com.meetingnotes.app.worker.FinalSummaryWorker {
    public <init>(...);
}
-keep class com.meetingnotes.app.worker.DiarisationWorker {
    public <init>(...);
}

# Enum names are persisted in DataStore/Room (valueOf/name round-trips).
# Keep only app enum constants + standard enum lookup methods, not every enum.
-keepclassmembers enum com.meetingnotes.app.** {
    public static final ** *;
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static **[] entries;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-dontnote kotlinx.coroutines.**

# Tink (security-crypto) references ErrorProne annotations not on the classpath.
-dontwarn com.google.errorprone.annotations.**
