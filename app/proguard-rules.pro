# Keep all classes in the app
-keep class com.ciotrack.** { *; }

# Keep Supabase classes
-keep class io.github.jan.supabase.** { *; }

# Keep Kotlin metadata
-keep class kotlin.Metadata { *; }

# Keep annotations
-keepattributes *Annotation*
-keepattributes SourceFile,LineNumberTable

# Keep serialization
-keep class kotlinx.serialization.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata {
    public *;
}

# Keep Serializable classes
-keep class * implements kotlinx.serialization.Serializable {
    *;
}

# Keep JSON classes
-keep class org.json.** { *; }
-keepclassmembers class org.json.** { *; }

# Keep PDF/AndroidX Document
-keep class androidx.documentfile.** { *; }

# Prevent R8 from removing MLKit dependencies
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**

# Keep FileProvider
-keep class androidx.core.content.FileProvider { *; }