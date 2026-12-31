# Preserve line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room database & entities (generated implementations referenced reflectively by Room.databaseBuilder)
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep @androidx.room.Entity class * {
    <fields>;
    <init>(...);
}
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# Preserve enum values()/valueOf() used by Room status mapping & codec deserializers
-keepclassmembers enum com.example.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# OkHttp optional TLS provider classes not bundled on Android
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**

# Preserve Kotlin Metadata for Compose/Room/coroutines compatibility
-keep class kotlin.Metadata { *; }

# Preserve generic signatures, annotations, and exceptions for R8 Full Mode reflection
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,Exceptions

# Explicit keep for app entrypoints and AndroidViewModel reflective constructor
-keep class com.example.ZuhriApp { *; }
-keep class com.example.MainActivity { *; }
-keep class com.example.ui.ZuhriViewModel {
    public <init>(android.app.Application);
}
-keep class com.example.service.** { *; }
-keep class androidx.datastore.preferences.** { *; }

# Preserve Aurum Lab ViewModel reflective constructor, Room data, and enums under R8 Full Mode
-keep class com.example.aurum.ui.AurumViewModel {
    public <init>(android.app.Application);
}
-keep class com.example.aurum.data.local.** { *; }
-keepclassmembers enum com.example.aurum.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Suppress optional Compose Multiplatform/desktop warnings from Vico 3.4.0 under R8 Full Mode
-dontwarn com.patrykandpatrick.vico.**
-dontwarn org.jetbrains.skiko.**
-dontwarn org.jetbrains.compose.**



