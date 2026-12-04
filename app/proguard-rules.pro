# OLO keeps kotlinx.serialization metadata through its generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.qux.olo.**$$serializer { *; }
-keepclassmembers class com.qux.olo.** { *** Companion; }
-keepclasseswithmembers class com.qux.olo.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp + Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }

# OkHttp platform implementations (loaded reflectively).
-keepnames class okhttp3.internal.platform.** { *; }

# kotlinx.serialization
-keepclassmembers class ** {
    @kotlinx.serialization.Serializable *;
}

# Keep serializables
-keepclassmembers class **$Serializer { *; }
