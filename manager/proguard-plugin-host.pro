# What the crash reporting add-on uses from this app. Generated, don't edit:
#   python3 scripts/ci/plugin_links.py rules <shizuku-sentry.spp> > manager/proguard-plugin-host.pro
-keep class af.shizuku.telemetry.TelemetryConfig {
    java.lang.String getAppVariant();
    boolean getCaptureNonFatalErrors();
    java.lang.String getCustomDsn();
    java.lang.String getDist();
    boolean getEnableAnrDetection();
    boolean getEnableBreadcrumbs();
    boolean getEnableSessionTracking();
    boolean getEnableUserInteractionBreadcrumbs();
    java.lang.String getEnvironment();
    boolean getIncludeDeviceDiagnosticTags();
    java.lang.String getMappingUuid();
    java.lang.String getRelease();
    int getVersionCode();
    java.lang.String getVersionName();
    boolean getWifiOnlyUploads();
    boolean isDebug();
}
-keep class af.shizuku.telemetry.TelemetryHostCallbacks {
    boolean checkDailyLimitAndIncrement();
    java.util.Map collectDiagnosticTags();
    boolean isQuotaReached();
    boolean isUnmeteredNetwork();
    void onCrashEventCaptured(java.lang.String);
    java.lang.String scrub(java.lang.String);
    boolean shouldSendDeduped(java.lang.String, java.lang.String);
}
-keep class af.shizuku.telemetry.TelemetryLevel {
    af.shizuku.telemetry.TelemetryLevel DEBUG;
    af.shizuku.telemetry.TelemetryLevel ERROR;
    af.shizuku.telemetry.TelemetryLevel FATAL;
    af.shizuku.telemetry.TelemetryLevel INFO;
    af.shizuku.telemetry.TelemetryLevel WARNING;
    int ordinal();
    af.shizuku.telemetry.TelemetryLevel[] values();
}
-keep class af.shizuku.telemetry.TelemetryPlugin { *; }
-keep class af.shizuku.telemetry.TelemetrySpan { *; }
-keep class androidx.core.app.FrameMetricsAggregator {
    <init>();
    void add(android.app.Activity);
    android.util.SparseIntArray[] getMetrics();
    android.util.SparseIntArray[] remove(android.app.Activity);
    android.util.SparseIntArray[] reset();
    android.util.SparseIntArray[] stop();
}
-keep class androidx.core.view.ScrollingView
-keep class androidx.lifecycle.DefaultLifecycleObserver { *; }
-keep class androidx.lifecycle.Lifecycle$State {
    androidx.lifecycle.Lifecycle$State RESUMED;
}
-keep class androidx.lifecycle.Lifecycle {
    void addObserver(androidx.lifecycle.LifecycleObserver);
    androidx.lifecycle.Lifecycle$State getCurrentState();
    void removeObserver(androidx.lifecycle.LifecycleObserver);
}
-keep class androidx.lifecycle.LifecycleObserver
-keep class androidx.lifecycle.LifecycleOwner {
    androidx.lifecycle.Lifecycle getLifecycle();
}
-keep class androidx.lifecycle.ProcessLifecycleOwner {
    androidx.lifecycle.LifecycleOwner get();
}
-keep class kotlin.KotlinNothingValueException {
    <init>();
}
-keep class kotlin.Lazy {
    java.lang.Object getValue();
    boolean isInitialized();
}
-keep class kotlin.LazyKt {
    kotlin.Lazy lazy(kotlin.jvm.functions.Function0);
}
-keepclassmembers class kotlin.LazyKt__** {
    kotlin.Lazy lazy(kotlin.jvm.functions.Function0);
}
-keep class kotlin.Metadata
-keep class kotlin.Result$Companion
-keep class kotlin.Result {
    kotlin.Result$Companion Companion;
    java.lang.Object constructor-impl(java.lang.Object);
    boolean isFailure-impl(java.lang.Object);
}
-keep class kotlin.ResultKt {
    java.lang.Object createFailure(java.lang.Throwable);
}
-keepclassmembers class kotlin.ResultKt__** {
    java.lang.Object createFailure(java.lang.Throwable);
}
-keep class kotlin.Unit {
    kotlin.Unit INSTANCE;
}
-keep class kotlin.collections.CollectionsKt {
    java.lang.Object firstOrNull(java.util.List);
    java.lang.String joinToString$default(java.lang.Iterable, java.lang.CharSequence, java.lang.CharSequence, java.lang.CharSequence, int, java.lang.CharSequence, kotlin.jvm.functions.Function1, int, java.lang.Object);
    java.util.List listOf(java.lang.Object);
    java.util.List listOf(java.lang.Object[]);
}
-keepclassmembers class kotlin.collections.CollectionsKt__** {
    java.lang.Object firstOrNull(java.util.List);
    java.lang.String joinToString$default(java.lang.Iterable, java.lang.CharSequence, java.lang.CharSequence, java.lang.CharSequence, int, java.lang.CharSequence, kotlin.jvm.functions.Function1, int, java.lang.Object);
    java.util.List listOf(java.lang.Object);
    java.util.List listOf(java.lang.Object[]);
}
-keep class kotlin.collections.MapsKt {
    java.util.Map toMutableMap(java.util.Map);
}
-keepclassmembers class kotlin.collections.MapsKt__** {
    java.util.Map toMutableMap(java.util.Map);
}
-keep class kotlin.internal.ThrowNoWhenBranchMatchedExceptionKt {
    java.lang.Void throwNoWhenBranchMatchedException(java.lang.Object);
}
-keepclassmembers class kotlin.internal.ThrowNoWhenBranchMatchedExceptionKt__** {
    java.lang.Void throwNoWhenBranchMatchedException(java.lang.Object);
}
-keep class kotlin.io.CloseableKt {
    void closeFinally(java.io.Closeable, java.lang.Throwable);
}
-keepclassmembers class kotlin.io.CloseableKt__** {
    void closeFinally(java.io.Closeable, java.lang.Throwable);
}
-keep class kotlin.jvm.functions.Function0 { *; }
-keep class kotlin.jvm.functions.Function1 { *; }
-keep class kotlin.jvm.functions.Function2 { *; }
-keep class kotlin.jvm.internal.DefaultConstructorMarker
-keep class kotlin.jvm.internal.Intrinsics {
    boolean areEqual(java.lang.Object, java.lang.Object);
    void checkNotNull(java.lang.Object);
    void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    void checkNotNullParameter(java.lang.Object, java.lang.String);
    void throwUninitializedPropertyAccessException(java.lang.String);
}
-keep class kotlin.jvm.internal.Lambda { *; }
-keep class kotlin.jvm.internal.Ref$ObjectRef {
    <init>();
    java.lang.Object element;
}
-keep class kotlin.sequences.Sequence
-keep class kotlin.sequences.SequencesKt {
    kotlin.sequences.Sequence generateSequence(java.lang.Object, kotlin.jvm.functions.Function1);
    kotlin.sequences.Sequence take(kotlin.sequences.Sequence, int);
    java.util.List toList(kotlin.sequences.Sequence);
}
-keepclassmembers class kotlin.sequences.SequencesKt__** {
    kotlin.sequences.Sequence generateSequence(java.lang.Object, kotlin.jvm.functions.Function1);
    kotlin.sequences.Sequence take(kotlin.sequences.Sequence, int);
    java.util.List toList(kotlin.sequences.Sequence);
}
-keep class kotlin.text.Charsets {
    java.nio.charset.Charset UTF_8;
}
-keep class kotlin.text.Regex {
    <init>(java.lang.String);
    java.lang.String replace(java.lang.CharSequence, java.lang.String);
}
-keep class kotlin.text.StringsKt {
    boolean contains$default(java.lang.CharSequence, java.lang.CharSequence, boolean, int, java.lang.Object);
    boolean isBlank(java.lang.CharSequence);
    java.lang.CharSequence trim(java.lang.CharSequence);
    java.lang.CharSequence trimEnd(java.lang.CharSequence);
}
-keepclassmembers class kotlin.text.StringsKt__** {
    boolean contains$default(java.lang.CharSequence, java.lang.CharSequence, boolean, int, java.lang.Object);
    boolean isBlank(java.lang.CharSequence);
    java.lang.CharSequence trim(java.lang.CharSequence);
    java.lang.CharSequence trimEnd(java.lang.CharSequence);
}
-keep class okhttp3.CacheControl {
    boolean onlyIfCached();
}
-keep class okhttp3.Call {
    okhttp3.Request request();
}
-keep class okhttp3.Connection
-keep class okhttp3.EventListener$Factory {
    okhttp3.EventListener create(okhttp3.Call);
}
-keep class okhttp3.EventListener { *; }
-keep class okhttp3.Handshake
-keep class okhttp3.Headers {
    java.lang.String get(java.lang.String);
    java.lang.String name(int);
    int size();
    java.lang.String value(int);
}
-keep class okhttp3.HttpUrl {
    java.lang.String encodedPath();
    java.lang.String host();
    java.lang.String toString();
}
-keep class okhttp3.Interceptor$Chain {
    okhttp3.Call call();
    okhttp3.Response proceed(okhttp3.Request);
    okhttp3.Request request();
}
-keep class okhttp3.Interceptor { *; }
-keep class okhttp3.MediaType {
    java.nio.charset.Charset charset(java.nio.charset.Charset);
    java.lang.String toString();
}
-keep class okhttp3.Protocol {
    java.lang.String name();
}
-keep class okhttp3.Request$Builder {
    okhttp3.Request$Builder addHeader(java.lang.String, java.lang.String);
    okhttp3.Request build();
    okhttp3.Request$Builder method(java.lang.String, okhttp3.RequestBody);
    okhttp3.Request$Builder removeHeader(java.lang.String);
}
-keep class okhttp3.Request {
    okhttp3.RequestBody body();
    okhttp3.CacheControl cacheControl();
    okhttp3.Headers headers();
    java.util.List headers(java.lang.String);
    java.lang.String method();
    okhttp3.Request$Builder newBuilder();
    okhttp3.HttpUrl url();
}
-keep class okhttp3.RequestBody$Companion {
    okhttp3.RequestBody create$default(okhttp3.RequestBody$Companion, byte[], okhttp3.MediaType, int, int, int, java.lang.Object);
}
-keep class okhttp3.RequestBody {
    okhttp3.RequestBody$Companion Companion;
    long contentLength();
    okhttp3.MediaType contentType();
    void writeTo(okio.BufferedSink);
}
-keep class okhttp3.Response$Builder {
    okhttp3.Response$Builder body(okhttp3.ResponseBody);
    okhttp3.Response build();
}
-keep class okhttp3.Response {
    okhttp3.ResponseBody body();
    int code();
    okhttp3.Headers headers();
    okhttp3.Response$Builder newBuilder();
    okhttp3.Protocol protocol();
    okhttp3.Request request();
}
-keep class okhttp3.ResponseBody { *; }
-keep class okio.Buffer {
    <init>();
    okio.Buffer copyTo(java.io.OutputStream, long, long);
    java.io.OutputStream outputStream();
    byte[] readByteArray();
    long size();
}
-keep class okio.BufferedSink
-keep class okio.BufferedSource {
    void close();
}
-keep class okio.ForwardingSource { *; }
-keep class okio.Okio {
    okio.BufferedSource buffer(okio.Source);
}
-keep class okio.Source
-keep class timber.log.Timber$Forest {
    void d(java.lang.String, java.lang.Object[]);
    void e(java.lang.Throwable, java.lang.String, java.lang.Object[]);
    void i(java.lang.String, java.lang.Object[]);
    void plant(timber.log.Timber$Tree);
    void uproot(timber.log.Timber$Tree);
    void w(java.lang.String, java.lang.Object[]);
}
-keep class timber.log.Timber$Tree { *; }
-keep class timber.log.Timber {
    timber.log.Timber$Forest Forest;
    void plant(timber.log.Timber$Tree);
    void uproot(timber.log.Timber$Tree);
}
