# Serialization models (instance/mod) — jangan di-obfuscate sembarangan.
-keep class com.axel.launcher.feature.instance.Instance { *; }
-keep class com.axel.launcher.feature.modrinth.** { *; }

# Jembatan JNI: nama kelas & method harus tetap sama karena dicari dari kode
# native memakai nama (Java_..._nativeStartGame, FindClass CallbackBridge,
# dan RegisterNatives milik libpojavexec.so).
-keep class com.axel.launcher.feature.launch.nativebridge.NativeBridge { *; }
-keep class org.lwjgl.glfw.CallbackBridge { *; }
