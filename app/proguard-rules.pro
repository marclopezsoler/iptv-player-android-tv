-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn org.checkerframework.**

# The library for shared folders can also log in with Kerberos and filter its events by expressions. Android has neither, and Stream uses neither.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
# It finds the methods that hear about closed connections by their annotation.
-keepattributes RuntimeVisibleAnnotations
-keepclassmembers class com.hierynomus.** { @net.engio.mbassy.listener.Handler <methods>; }
-keep class net.engio.mbassy.** { <init>(...); }
