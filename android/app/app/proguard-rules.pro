# BRIDGE.md: Swift finds these by name over JNI.
-keep class dev.heeler.android.core.HeelerCore { *; }
-keep class * implements dev.heeler.android.core.HeelerListener { *; }
-keep interface dev.heeler.android.core.HeelerListener { *; }

# Keep kotlinx.serialization DTOs and annotations for R8 release builds.
-keepattributes *Annotation*, InnerClasses, RuntimeVisibleAnnotations
-keepclassmembers class dev.heeler.android.chat.** {
    @kotlinx.serialization.Serializable <fields>;
}
-keep,includedescriptorclasses class dev.heeler.android.chat.**$$serializer { *; }
-keepclassmembers class dev.heeler.android.chat.ChatDeltaDto {
    *** Companion;
}
-keepclasseswithmembers class dev.heeler.android.chat.ChatDeltaDto$Companion {
    kotlinx.serialization.KSerializer serializer();
}
