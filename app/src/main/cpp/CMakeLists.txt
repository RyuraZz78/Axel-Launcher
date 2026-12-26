cmake_minimum_required(VERSION 3.22.1)
project("axelbridge")

# Standar C++ eksplisit agar tidak bergantung default toolchain NDK.
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Jembatan native Axel: titik masuk JNI untuk menjalankan Minecraft Java
# di atas JVM Android. Library ini SENGAJA kecil — ia hanya:
#   1) membuat JVM dari libjvm.so (OpenJDK-Android) bila tersedia,
#   2) meneruskan android.view.Surface ke bridge LWJGL,
#   3) menjalankan mainClass Minecraft dengan argumen yang diberikan.
# Bagian berat (OpenJDK-Android, pemetaan LWJGL->GL/Vulkan) adalah .so
# terpisah yang dipasok ke filesDir/runtime/ saat runtime — lihat
# NativeBridge.kt & RuntimeManager.kt. Tanpa mereka, fungsi di bawah
# mengembalikan pesan status yang jujur, tidak crash, tidak berpura-pura.

add_library(axelbridge SHARED axel_bridge.cpp)

find_library(log-lib log)
target_link_libraries(axelbridge ${log-lib})
