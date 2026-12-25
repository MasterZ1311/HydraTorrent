# Proguard rules for HydraTorrent release builds

# Preserve line numbers and source files for Google Play Console deobfuscation
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable,EnclosingMethod,InnerClasses,Signature,*Annotation*

# Room Database persistence
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
-keep class com.nutorrent.data.database.** { *; }

# Fast-resume & core domain models
-keep class com.nutorrent.data.storage.FastResumeData { *; }
-keep class com.nutorrent.core.model.** { *; }

# Torrent Metainfo and protocol models
-keep class com.nutorrent.torrent.metainfo.** { *; }

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
