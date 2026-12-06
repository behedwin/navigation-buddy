# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.github.behedwin.navigationbuddy.**$$serializer { *; }
-keepclassmembers class io.github.behedwin.navigationbuddy.** { *** Companion; }
-keepclasseswithmembers class io.github.behedwin.navigationbuddy.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Anthropic SDK: ships its own R8 rules. OpenTelemetry (an SDK dependency) refers to an annotation-only class.
-dontwarn com.google.auto.value.AutoValue

# Keep exception class names readable in the exported debug log.
-keepnames class * extends java.lang.Throwable
