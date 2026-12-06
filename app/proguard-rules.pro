# Preserve source positions for retracing crash reports with the Release mapping.
-keepattributes SourceFile,LineNumberTable
-keep class com.raven.app.core.media.reader.NativeImageUpscalerBridge { *; }
