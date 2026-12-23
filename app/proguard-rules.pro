# Keep accessibility service class reachable by the Android framework.
-keep class com.scrollless.detection.ReelAccessibilityService { *; }

# Keep Room database schema entities and generated implementations.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class com.scrollless.database.** { *; }
