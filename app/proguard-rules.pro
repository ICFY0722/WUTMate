# JNI bindings and dynamically referenced types are documented next to their rules.
-keep class cn.wutmate.ai.Native { *; }
-keep class ai.onnxruntime.** { *; }
# WorkManager's Room database is instantiated by class name during AndroidX Startup.
# Its transitive Room rule keeps the class only in AGP 9 strict full mode.
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}
