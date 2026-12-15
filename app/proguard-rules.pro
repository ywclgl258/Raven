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
