# ngrok's native code looks these up by name.
-keep class com.ngrok.** { *; }

# Finds its other half through a list in the package. There is only the one that throws everything away.
-keep class org.slf4j.nop.** { *; }
-dontwarn org.slf4j.**

# Readable stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
