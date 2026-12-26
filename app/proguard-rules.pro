# Proguard rules for PavlikEQ

# Keep Shizuku UserService and AIDL stub for runtime IPC binding
-keep class com.pavlikeq.equalizer.interception.ShizukuDumpService { *; }
-keep class com.pavlikeq.equalizer.interception.IShizukuDumpService { *; }
-keep class com.pavlikeq.equalizer.interception.IShizukuDumpService$Stub { *; }
-keepclassmembers class rikka.shizuku.** { *; }
