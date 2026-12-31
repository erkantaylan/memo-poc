# The libraries bring their own rules, kotlinx.serialization's included, so there
# is little to add. Tink, under the encrypted session, refers to annotations that
# are only there at compile time.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Readable stack traces in logcat.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
