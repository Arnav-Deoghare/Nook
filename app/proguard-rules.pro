# WebRTC's native code calls back into these Java classes by name, so R8 must keep them as they are.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
