# WebRTC's native code calls back into these Java classes by name, so R8 must keep them as they are.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Keeps class and method names readable in crash reports (Settings > Report a problem). Exact line
# numbers still need the mapping.txt of that build. Nook's code is public, so renaming would hide nothing.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
