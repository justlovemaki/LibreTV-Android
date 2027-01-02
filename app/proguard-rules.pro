# ==================== LibreTV Android R8 / ProGuard Rules ====================

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 1. Data Models & kotlinx.serialization
-keep class com.fongmi.android.tv.libre.data.model.** { *; }
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}
-keep,includedescriptorclasses class com.fongmi.android.tv.libre.**$$serializer { *; }
-keepclassmembers class com.fongmi.android.tv.libre.** {
    *** Companion;
}
-keepclasseswithmembers class com.fongmi.android.tv.libre.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 2. TVBox CatVod DEX Spider Reflection Bridge & QuickJS / Chaquopy Runtimes (MUST KEEP)
-keep class com.github.catvod.** { *; }
-keep class com.fongmi.android.tv.libre.tvbox.** { *; }
-keep class com.whl.quickjs.** { *; }
-keep class com.chaquo.python.** { *; }
# 外部 spider.jar 运行时会调用宿主提供的 OkHttp / Gson / Jsoup / ZXing / AndroidX Core 公开 API（含网盘扫码二维码生成）
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class com.google.gson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.google.zxing.** { *; }
-keep class androidx.core.content.ContextCompat { *; }
-keep class androidx.core.content.FileProvider { *; }
-keep class androidx.core.graphics.drawable.DrawableCompat { *; }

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
-dontwarn org.jspecify.annotations.**
-dontwarn sun.misc.Unsafe
