# Serialization models (instance/mod/mojang/profile) — jangan di-obfuscate,
# kalau tidak, decode JSON (manifest Mojang, daftar instance) rusak di release.
-keep class com.axel.launcher.feature.instance.** { *; }
-keep class com.axel.launcher.feature.modrinth.** { *; }
-keep class com.axel.launcher.feature.minecraft.** { *; }
-keep class com.axel.launcher.core.optimal.MinecraftProfileId { *; }
-keep class com.axel.launcher.core.optimal.MinecraftConfig { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod

# Jembatan JNI: nama kelas & method harus tetap sama karena dicari dari kode
# native memakai nama (Java_..._nativeStartGame, FindClass CallbackBridge,
# dan RegisterNatives milik libpojavexec.so).
-keep class com.axel.launcher.feature.launch.nativebridge.NativeBridge { *; }
-keep class org.lwjgl.glfw.CallbackBridge { *; }
