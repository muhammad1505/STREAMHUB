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
