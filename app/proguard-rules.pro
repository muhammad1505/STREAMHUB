# R8 configuration for the release build.
#
# AndroidX, Compose, and Media3 publish their own consumer rules, so they must
# not be kept wholesale here. Broad rules would cancel most of the size
# reduction.

# Enum names can be persisted as JSON when local data features are added.
# Renaming the constants would make existing user data unreadable.
-keepclassmembers enum com.streamhub.app.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep readable file names and line numbers in crash reports.
-keepattributes SourceFile,LineNumberTable

# NewPipeExtractor memuat pola timeago lewat reflection.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }

# Rhino mengeksekusi JavaScript player YouTube lewat engine scripts.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**

# Protobuf-lite menyimpan field lewat reflection.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

# youtubedl-android menjalankan Python/yt-dlp lewat proses dan JNI; API-nya
# dipanggil langsung, tetapi kelas mapper memakai Jackson lewat reflection.
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.youtubedl_common.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn java.beans.**

# NewPipeExtractor menyimpan sebagian objek sebagai Serializable.
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

# Runtime Python youtubedl-android diekstrak lewat commons-compress, yang membuat
# ZipExtraField via reflection. Tanpa ini init yt-dlp gagal di build release.
-keep class org.apache.commons.compress.archivers.zip.** { *; }
