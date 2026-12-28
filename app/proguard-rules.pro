# Keep line numbers for readable crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve WebView JavaScriptInterface bridge classes and methods
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.muzrc.alkimiamy.bridge.** { *; }

# Preserve Room entities, DAOs, and generated database implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class com.muzrc.alkimiamy.data.** { *; }
-keep @androidx.room.Dao interface com.muzrc.alkimiamy.data.** { *; }
-keepclassmembers class com.muzrc.alkimiamy.data.** { *; }
-dontwarn androidx.room.paging.**

# Preserve org.json and coroutines essentials
-keep class org.json.** { *; }
-dontwarn kotlinx.coroutines.**

# Keep AndroidX WebKit asset loader classes
-keep class androidx.webkit.** { *; }

# Strip verbose/debug logs in release builds while keeping warn/error
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
