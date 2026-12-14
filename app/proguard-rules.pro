# Preserve source positions for retracing crash reports with the Release mapping.
-keepattributes SourceFile,LineNumberTable

# Methods implemented only in the separate DEX have no concrete targets in R8's program graph.
-keep,includedescriptorclasses interface com.raven.app.core.sitespi.** { *; }
-keep class com.raven.app.core.sitespi.**$DefaultImpls { *; }
-keep interface kotlin.jvm.functions.** { *; }
-keep interface kotlin.coroutines.Continuation { *; }
