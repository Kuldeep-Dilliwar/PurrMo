# PurrMo R8 / ProGuard rules for minified release builds

# Keep Room database implementations and entity classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep Media3 ExoPlayer reflective factories
-keep class androidx.media3.exoplayer.** { *; }
-dontwarn androidx.media3.**

# Keep Kotlin coroutines metadata used by Dispatchers.Main
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
