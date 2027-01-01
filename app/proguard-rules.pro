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
-keep class com.hydratorrent.data.database.** { *; }

# Fast-resume & core domain models
-keep class com.hydratorrent.data.storage.FastResumeData { *; }
-keep class com.hydratorrent.core.model.** { *; }

# Torrent Metainfo and protocol models
-keep class com.hydratorrent.torrent.metainfo.** { *; }

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
