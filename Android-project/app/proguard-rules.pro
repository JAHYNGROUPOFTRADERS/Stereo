# ProGuard rules for Stereo

# Extension packages are loaded at runtime with DexClassLoader and link against
# the Echo common API and Stereo's extension interface by name. Keep that API
# surface unobfuscated so installed extensions keep working in release builds.
-keep class dev.brahmkshatriya.echo.** { *; }
# Host-provided libraries that dynamically loaded extensions link against BY NAME.
# R8 full mode otherwise renames/shrinks them (kotlin.Unit, okhttp3.OkHttpClient,
# kotlinx.serialization.*, kotlinx.coroutines.* were all absent from the 2.8.0/2.8.1
# release dex), so every Echo extension died in its constructor with
# NoClassDefFoundError wrapped in InvocationTargetException ("unknown error").
# These are part of the extension host API contract: keep names + members.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep interface com.gungun.music.extension.** { *; }
-keep class com.gungun.music.extension.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod

# Remove debug/verbose logging from release builds (privacy: perf logs include track titles)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
