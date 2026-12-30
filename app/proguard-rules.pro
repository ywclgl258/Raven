# Preserve source positions for retracing crash reports with the Release mapping.
-keepattributes SourceFile,LineNumberTable

# JNA registers UniFFI methods by name and resolves callback methods and native layouts reflectively.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,EnclosingMethod
-keep class com.sun.jna.** { *; }
-keep class uniffi.raven_core.IntegrityCheckingUniffiLib { *; }
-keep class uniffi.raven_core.UniffiLib { *; }
-keep class uniffi.raven_core.** extends com.sun.jna.Structure { *; }
-keep class uniffi.raven_core.** implements com.sun.jna.Callback { *; }
# JNA's AWT window handles only exist on desktop Java.
-dontwarn java.awt.Component
-dontwarn java.awt.Window
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException

# JNI entry points are bound by name.
-keep class com.raven.app.core.common.WorkerInterpreter { native <methods>; }
-keep class com.raven.app.core.common.RustParsers {
    native <methods>;
}
-keep class com.raven.app.core.common.NativeHttpBridge {
    native <methods>;
}
-keep class com.raven.app.core.network.NativeSiteExchange { *; }
-keep class com.raven.app.core.network.NativePublicHttp { *; }
-keep class com.raven.app.core.media.NativeMediaCommands { *; }
-keep class com.raven.app.core.database.NativeWriter { *; }
-keep class com.raven.app.core.media.reader.NativeImageStructure {
    native <methods>;
}
-keep class com.raven.app.core.media.reader.NcnnImageUpscalerBridge {
    native <methods>;
}
-keep class com.raven.app.core.media.cast.NativeLanHttp {
    private static native long relayV1(com.raven.app.core.media.cast.LanCastByteSource, java.io.OutputStream, byte[], long, java.lang.Runnable);
    private static native byte[] requestV1(byte[], byte[], java.lang.Runnable);
    private static native byte[] exchangeV1(java.io.InputStream, java.io.OutputStream, byte[], byte[], java.lang.Runnable);
}
-keep interface com.raven.app.core.media.cast.LanCastByteSource {
    int read(byte[], int, int);
}
-keep class com.raven.app.core.common.ResponseStreams {
    private static native byte[] readV2(java.io.InputStream, long, int, java.lang.Runnable, boolean);
    private static native long transferV1(java.io.InputStream, java.io.OutputStream, long, java.lang.Runnable, java.util.function.LongConsumer);
}
-keep class com.raven.app.core.common.ResponseLimitExceeded {
    public <init>(java.lang.String);
}

# TraceReferences sees current plugin sources, not the older default constructors used by the pinned DEX.
-keep,includedescriptorclasses class com.raven.app.core.model.SiteSectionSpec {
    public <init>(java.lang.String, java.lang.String, java.lang.String, java.lang.String,
        com.raven.app.core.model.FeedSort, com.raven.app.core.model.MediaKind, boolean, boolean,
        java.lang.String, int, kotlin.jvm.internal.DefaultConstructorMarker);
}
-keep,includedescriptorclasses class com.raven.app.core.sitespi.AuthState {
    public <init>(boolean, java.lang.String, long, boolean, int, kotlin.jvm.internal.DefaultConstructorMarker);
}

# The pinned site DEX still calls peek even though current plugin sources only use take.
-keep,includedescriptorclasses class com.raven.app.core.sitespi.GalleryUnlockCache {
    public com.raven.app.core.sitespi.UnlockedGallery peek-G_jrQb0(java.lang.String, java.lang.String);
}
