# R8 / ProGuard rules for iLearn release builds

# Preserve youtubedl-android, ffmpeg, common, and Jackson JSON mapping used by YoutubeDLUpdater
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn org.apache.commons.io.**

# Preserve junrar archive extraction internals
-keep class com.github.junrar.** { *; }
-dontwarn com.github.junrar.**
-dontwarn org.slf4j.impl.StaticLoggerBinder

# Preserve AndroidX ViewModel factories / constructors, Application & foreground Service
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keep class com.ilearn.app.ILearnApp { *; }
-keep class com.ilearn.app.service.DownloadAndTranslationService { *; }

# Keep OkHttp/Okio optional annotation/platform stubs quiet under R8
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
