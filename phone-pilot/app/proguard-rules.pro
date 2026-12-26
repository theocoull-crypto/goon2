# The Anthropic SDK and Jackson bring their own rules.

# Only used while OpenTelemetry itself is compiled.
-dontwarn com.google.auto.value.AutoValue

# Readable stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
