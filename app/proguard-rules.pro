# Preserve source positions for retracing crash reports with the Release mapping.
-keepattributes SourceFile,LineNumberTable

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

# Keep JNA and UniFFI native bridge signatures for libraven_core.so.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class uniffi.raven_core.** { *; }
# JNA Native$AWT references desktop AWT classes absent from Android runtime.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
