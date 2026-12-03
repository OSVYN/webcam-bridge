# Keep MediaCodec / camera related classes from being stripped aggressively.
# The streaming stack uses reflection-free APIs, so default rules are mostly fine.

# ZXing
-keep class com.google.zxing.** { *; }

# Keep Kotlin metadata for coroutines
-keepclassmembers class kotlin.Metadata { *; }

# Our networking/stream classes are referenced only internally; keep names for
# clearer stack traces in release crash reports.
-keepnames class com.wicam.app.stream.** { *; }
-keepnames class com.wicam.app.codec.** { *; }
