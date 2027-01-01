# ==================== LibreTV Android R8 / ProGuard Rules ====================

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 1. Data Models & kotlinx.serialization
-keep class com.libretv.android.data.model.** { *; }
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keep,includedescriptorclasses class com.libretv.android.**$$serializer { *; }
-keepclassmembers class com.libretv.android.** {
    *** Companion;
}
-keepclasseswithmembers class com.libretv.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 2. TVBox CatVod DEX Spider Reflection Bridge (MUST KEEP)
-keep class com.github.catvod.** { *; }
-keep class com.libretv.android.tvbox.** { *; }
# 外部 spider.jar 运行时会调用宿主提供的 OkHttp / Gson 公开 API
-keep class okhttp3.** { public *; }
-keep class okio.** { public *; }
-keep class com.google.gson.** { *; }

# 3. Media3 ExoPlayer & Jellyfin FFmpeg Soft Decoder (JNI Native)
-keep class androidx.media3.** { *; }
-keep class org.jellyfin.media3.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# 4. Kotlin Coroutines & Serialization Runtime
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# 5. Suppress harmless optional platform warnings from OkHttp / Okio / Conscrypt
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn sun.misc.Unsafe
