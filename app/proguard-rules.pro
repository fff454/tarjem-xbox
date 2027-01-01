# Keep WebRTC classes
-keep class org.webrtc.** { *; }

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class com.tarjem.xbox.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Ktor CIO reflection
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
