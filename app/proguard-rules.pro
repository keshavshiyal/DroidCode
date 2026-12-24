# Project-specific ProGuard / R8 rules for DroidCode

# Preserve line numbers for readable crash reports while stripping source filenames
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room entities and DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Hilt / Dagger
-dontwarn dagger.hilt.**
-dontwarn javax.annotation.**

# Keep custom JavaScript interface members if ever added in the future
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}
