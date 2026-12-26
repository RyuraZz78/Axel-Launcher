package com.axel.launcher.feature.launch

import android.content.Context
import android.net.Uri
import android.os.Build
import com.axel.launcher.feature.launch.nativebridge.NativeBridge
import com.axel.launcher.feature.launch.runtime.PojavRuntimeInstaller
import com.axel.launcher.feature.minecraft.MojangRule
import com.axel.launcher.feature.minecraft.MojangVersionDetail
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Status kesiapan runtime Minecraft Java di perangkat ini.
 * JUJUR: sampai tahap ini pipeline unduh Mojang (client.jar, version.json,
 * assets, libraries, natives-linux) sudah lengkap dan terverifikasi SHA-1 —
 * itulah Minecraft Java RESMI-nya. Yang BELUM ada (dan tidak bisa dibuat
 * hanya dengan kode Kotlin murni) adalah:
 *  1. OpenJDK untuk Android (JVM yang bisa jalan di proses Android), dan
 *  2. bridge native LWJGL -> OpenGL/Vulkan Android (gaya Pojav Launcher).
 * Keduanya adalah artefak native `.so` besar yang harus dibangun/dipasok
 * terpisah; mereka bukan bagian dari client.jar Mojang.
 * RuntimeManager memeriksa dengan jujur apa yang sudah ada di disk dan
 * melaporkan persis apa yang kurang, tidak pernah berpura-pura bisa launch.
 */
data class RuntimeStatus(
    val versionId: String,
    val clientJarOk: Boolean,
    val versionJsonOk: Boolean,
    val assetsOk: Boolean,
    val librariesOk: Boolean,
    val nativesOk: Boolean,
    val androidJvmPresent: Boolean,
    val lwjglBridgePresent: Boolean,
    val bridgeLibraryLoaded: Boolean = false,
) {
    /** Semua file Mojang lengkap? (bukan berarti bisa jalan — lihat blok di bawah) */
    val mojangFilesComplete: Boolean
        get() = clientJarOk && versionJsonOk && assetsOk && librariesOk && nativesOk

    /** Benar-benar bisa dijalankan di Android? Butuh JVM Android + bridge LWJGL + lib jembatan termuat. */
    val playable: Boolean
        get() = mojangFilesComplete && androidJvmPresent && lwjglBridgePresent && bridgeLibraryLoaded

    /** Daftar kekurangan yang masih menghalangi — untuk ditampilkan apa adanya. */
    fun missing(): List<String> = buildList {
        if (!clientJarOk) add("client.jar resmi")
        if (!versionJsonOk) add("version.json resmi")
        if (!assetsOk) add("assets (objects) Mojang")
        if (!librariesOk) add("libraries Mojang")
        if (!nativesOk) add("natives linux")
        if (!androidJvmPresent) add("OpenJDK untuk Android (JVM) — unduh JRE17 Pojav")
        if (!lwjglBridgePresent) add("bridge Pojav (libpojavexec + LWJGL + GL4ES) — impor APK PojavLauncher resmi")
        if (androidJvmPresent && lwjglBridgePresent && !bridgeLibraryLoaded) {
            add("libaxelbridge.so (JNI) belum termuat — bangun dengan NDK (app/src/main/cpp)")
        }
    }
}

/**
 * Memeriksa kelengkapan file per versi dan keberadaan runtime native.
 * Hanya menerima File/path — tidak menyimpan Context.
 * Lokasi runtime: `<runtimeRoot>/jvm/` dan `<runtimeRoot>/lwjgl-bridge/`
 * (dipasok nanti sebagai artefak .so; tahap ini hanya memeriksa, jujur).
 */
class RuntimeManager(
    private val minecraftRoot: File,
    private val runtimeRoot: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val pojavInstaller: PojavRuntimeInstaller? = null,
) {
    /** Installer runtime Pojav (JRE17 resmi + impor LWJGL). Null bila dibangun tanpa HTTP client. */
    val installer: PojavRuntimeInstaller? get() = pojavInstaller
    suspend fun status(versionId: String): RuntimeStatus = withContext(io) {
        val versionDir = File(minecraftRoot, versionId)
        val jar = File(versionDir, "$versionId.jar")
        val versionJson = File(versionDir, "$versionId.json")
        val assetsDir = File(File(minecraftRoot, "assets"), "objects")
        val libsDir = File(minecraftRoot, "libraries")
        val nativesOk = run {
            val natives = File(versionDir, "natives-linux")
            natives.exists() && natives.listFiles()?.any { it.extension.lowercase() == "jar" } == true
        }
        val assetsOk = assetsDir.listFiles()?.any { it.isDirectory && it.listFiles()?.isNotEmpty() == true } == true
        val librariesOk = libsDir.listFiles()?.isNotEmpty() == true
        // Runtime Pojav: JRE17 (.tar.xz resmi) di runtime/jre17, LWJGL di runtime/lwjgl-bridge.
        // Jalur lama runtime/jvm (berisi file .so) tetap diakui demi kompatibilitas impor sebelumnya.
        val pojavJreOk = pojavInstaller?.isJreInstalled() == true || pojavInstaller?.isJre21Installed() == true
        val jvmDir = File(runtimeRoot, "jvm")
        val legacyJvmOk = jvmDir.listFiles()?.any { it.name.endsWith(".so") } == true
        // Bridge yang dianggap siap untuk benar-benar bermain adalah bridge Pojav
        // lengkap (libpojavexec.so + libgl4es_114.so + lwjgl-glfw-classes.jar).
        val pojavBridgeOk = pojavInstaller?.isPojavBridgeInstalled() == true
        // Muat libaxelbridge.so sekarang (aman & lazy) supaya status jujur: tanpa
        // ini bridgeLibraryLoaded selalu false dan tombol "▶ Mainkan" tidak pernah muncul.
        NativeBridge.ensureLoaded()
        RuntimeStatus(
            versionId = versionId,
            clientJarOk = jar.exists() && jar.length() > 0,
            versionJsonOk = versionJson.exists() && versionJson.length() > 0,
            assetsOk = assetsOk,
            librariesOk = librariesOk,
            nativesOk = nativesOk,
            androidJvmPresent = pojavJreOk || legacyJvmOk,
            lwjglBridgePresent = pojavBridgeOk,
            bridgeLibraryLoaded = NativeBridge.isLibraryLoaded,
        )
    }

    /**
     * Impor paket runtime (.zip) yang dipilih pengguna lewat SAF picker:
     * ekstrak ke `runtimeRoot` secara streaming (tidak menahan RAM).
     * Struktur zip yang diharapkan (gaya Pojav):
     *   jvm/libjvm.so (+ .so pendukung di jvm/)
     *   lwjgl-bridge/<name>.so
     * Mengembalikan daftar path .so yang berhasil diekstrak.
     * Hanya applicationContext yang dipakai — Uri hanya hidup selama panggilan.
     */
    suspend fun importRuntimeZip(context: Context, uri: Uri): List<String> = withContext(io) {
        val appCtx = context.applicationContext
        runtimeRoot.mkdirs()
        val extracted = mutableListOf<String>()
        appCtx.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(BufferedInputStream(raw, 64 * 1024)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    // Tolak path traversal — zip hasil unduhan tidak boleh menulis keluar runtimeRoot.
                    val safeName = name.replace('\\', '/').trimStart('/')
                    val dest = File(runtimeRoot, safeName)
                    val canonicalDest = dest.canonicalPath
                    require(canonicalDest.startsWith(runtimeRoot.canonicalPath + File.separator)) {
                        "Entry zip tidak aman: $name"
                    }
                    if (!entry.isDirectory) {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                        if (dest.name.endsWith(".so")) extracted += dest.absolutePath
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } ?: error("Tidak dapat membuka zip runtime yang dipilih")
        extracted
    }

    /**
     * Spesifikasi peluncuran JVM sesuai kontrak C++ (axel_bridge.cpp):
     * [jvmArgs] = opsi JVM saja (-Xmx, -Djava.library.path, opsi wajib Pojav),
     * [env] berisi AXEL_JVM_HOME / AXEL_CLASSPATH / AXEL_MAIN_CLASS / AXEL_GAME_ARGS.
     */
    data class JvmLaunchSpec(
        val jvmArgs: List<String>,
        val env: Map<String, String>,
        /** Peringatan jujur (mis. versi MC butuh Java 21 padahal JRE terpasang 17). */
        val warnings: List<String>,
    )

    /**
     * Susun classpath, mainClass, argumen game, opsi JVM, dan environment proses
     * dari `<minecraftRoot>/<versionId>/<versionId>.json` (version.json resmi Mojang),
     * mengikuti peluncuran PojavLauncher v3_openjdk:
     *  - classpath: JAR LWJGL Pojav (runtime/lwjgl-bridge, lwjgl-glfw-classes.jar paling
     *    depan) → client.jar resmi → library Mojang berlayout Maven yang ada di disk
     *  - opsi JVM: opsi instance + opsi wajib Pojav (java.home, jna, glfwstub ukuran
     *    jendela, libgl4es_114.so, libfreetype.so, os.name/os.version, dst)
     *  - env: AXEL_* untuk C++ + environment JRE Pojav (JAVA_HOME, LD_LIBRARY_PATH,
     *    LIBGL_*, POJAV_RENDERER=opengles3, FORCE_VSYNC, ...)
     * Yang tidak ada di disk TIDAK dimasukkan ke classpath — dilaporkan lewat [JvmLaunchSpec.warnings].
     * [windowWidth]/[windowHeight] = ukuran permukaan game dalam piksel (layar landscape).
     */
    fun buildLaunchSpec(
        profile: LaunchProfile, gameDir: File, versionId: String,
        assetsDir: File, username: String,
        windowWidth: Int = 1280, windowHeight: Int = 720,
        loaderProfile: LoaderProfile? = null,
        extraJvmArgs: String = "",
        renderer: String = "opengles3",
    ): JvmLaunchSpec {
        val versionDir = File(minecraftRoot, versionId)
        val clientJar = File(versionDir, "$versionId.jar")
        val versionJson = File(versionDir, "$versionId.json")
        val warnings = mutableListOf<String>()

        val detail: MojangVersionDetail? = runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString<MojangVersionDetail>(versionJson.readText())
        }.getOrNull()
        if (detail == null) warnings += "version.json tidak terbaca — memakai mainClass default dan library hasil pemindaian folder."

        var mainClass = detail?.mainClass?.takeIf { it.isNotBlank() } ?: profile.mainClass
        val assetIndexId = detail?.assetIndex?.id?.takeIf { it.isNotBlank() } ?: versionId

        val cp = LinkedHashSet<String>()
        // 1) LWJGL Pojav lebih dulu: kelas GLFW/LWJGL harus dari fork yang paham Surface Android.
        //    lwjgl-glfw-classes.jar (jembatan sisi JRE dari Pojav) diletakkan paling depan.
        val lwjglDir = File(runtimeRoot, "lwjgl-bridge")
        if (lwjglDir.exists()) {
            lwjglDir.walkTopDown().filter { it.isFile && it.extension.equals("jar", true) }
                .sortedWith(compareBy({ if (it.name == "lwjgl-glfw-classes.jar") 0 else 1 }, { it.absolutePath }))
                .forEach { cp += it.absolutePath }
        }
        // 2) client.jar resmi Minecraft.
        if (clientJar.exists() && clientJar.length() > 0) cp += clientJar.absolutePath
        else warnings += "client.jar tidak ditemukan untuk $versionId."

        // 3) Library Mojang berlayout Maven, hanya yang lolos rule linux dan ada di disk.
        val libsRoot = File(minecraftRoot, "libraries")
        if (detail != null) {
            for (lib in detail.libraries) {
                val parts = lib.name.split(":")
                if (parts.size < 3) continue
                val (group, artifact, version) = parts
                if (!linuxAllowed(lib.rules)) continue
                val jar = File(libsRoot, "${group.replace('.', '/')}/$artifact/$version/$artifact-$version.jar")
                if (jar.exists() && jar.length() > 0) cp += jar.absolutePath
                else if (lib.downloads?.artifact?.url?.isNotBlank() == true) {
                    warnings += "Library hilang: $artifact-$version.jar"
                }
            }
        } else {
            libsRoot.walkTopDown().filter { it.isFile && it.extension.equals("jar", true) }
                .forEach { cp += it.absolutePath }
        }

        // 4) Profil loader instance ini (Fabric/Quilt/Forge/NeoForge): classpath
        //    loader dari cache bersama + installer jar Forge/NeoForge, mainClass
        //    loader BILA profilnya cocok dengan versi MC ini. Tak cocok → abaikan
        //    dengan peringatan jujur (jangan jalankan loader untuk MC lain).
        var loaderMainClass: String? = null // diterapkan ke mainClass di bawah
        if (loaderProfile != null) {
            if (loaderProfile.minecraftVersion == versionId) {
                loaderProfile.classpathJars.forEach { path ->
                    val f = File(path)
                    if (f.exists() && f.length() > 0) cp += path
                    else warnings += "Library loader tidak ditemukan: " + f.name + " — jalankan Repair / buat ulang instance."
                }
                if (loaderProfile.mainClass.isNotBlank()) loaderMainClass = loaderProfile.mainClass
                if (loaderProfile.jvmArgs.isNotEmpty()) {
                    // disisipkan di depan daftar opsi JVM di bawah lewat baseJvmArgs tambahan
                    warnings += "Loader " + loaderProfile.loader + " " + loaderProfile.loaderVersion + " terpasang."
                }
            } else {
                warnings += "Profil loader (" + loaderProfile.loader + " untuk MC " + loaderProfile.minecraftVersion +
                    ") tidak cocok dengan versi berjalan " + versionId + " — loader diabaikan."
            }
        }

        // 5) Mod & library per-instance: game/mods/*.jar aktif (abaikan .disabled),
        //    ditambahkan PALING BELAKANG agar tidak menimpa kelas vanilla/loader.
        val modsJarDir = File(gameDir, "mods")
        if (modsJarDir.isDirectory) {
            modsJarDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                if (f.isFile && f.name.endsWith(".jar", true) && !f.name.endsWith(".disabled", true)) cp += f.absolutePath
            }
        }

        if (loaderMainClass != null) mainClass = loaderMainClass!!

                // JVM home: JRE17 Pojav bila ada; kalau tidak, layout lama runtime/jvm.
        val requiredJava = detail?.javaVersion?.majorVersion ?: 17
        fun findJvmIn(dir: File): String? {
            val cands = listOf(
                File(dir, "lib/server/libjvm.so"),
                File(dir, "lib/aarch64/server/libjvm.so"),
                File(dir, "lib/arm/server/libjvm.so"),
                File(dir, "lib/amd64/server/libjvm.so"),
                File(dir, "lib/x86_64/server/libjvm.so"),
                File(dir, "lib/libjvm.so"),
                File(dir, "libjvm.so"),
            )
            cands.firstOrNull { it.exists() && it.length() > 0 }?.let { return it.absolutePath }
            return dir.walkTopDown().firstOrNull { it.isFile && it.name == "libjvm.so" && it.length() > 0 }?.absolutePath
        }
        val jre17Home = File(runtimeRoot, "jre17")
        val jre21Home = File(runtimeRoot, "jre21")
        val jre17Lib = findJvmIn(jre17Home)
        val jre21Lib = findJvmIn(jre21Home)
        val jvmHome = when {
            requiredJava >= 21 && jre21Lib != null -> jre21Home
            jre17Lib != null -> jre17Home
            jre21Lib != null -> jre21Home
            else -> File(runtimeRoot, "jvm")
        }
        if (requiredJava > 17 && jre21Lib == null) {
            warnings += "Versi ini butuh Java $requiredJava tetapi JRE21 belum terpasang — kemungkinan gagal dimuat."
        }
        if (installer?.isPojavBridgeInstalled() != true) {
            warnings += "Bridge Pojav belum lengkap — impor APK PojavLauncher resmi lewat panel Mainkan (libpojavexec.so + libgl4es_114.so + lwjgl-glfw-classes.jar)."
        } else if (cp.none { it.endsWith("lwjgl-glfw-classes.jar") }) {
            warnings += "lwjgl-glfw-classes.jar tidak ditemukan di runtime/lwjgl-bridge/jars — impor ulang APK Pojav."
        }

        // Renderer grafis dari Setting (opengles3 / opengles2 / vulkan-eksperimental).
        val rendererId = when (renderer.lowercase()) {
            "opengles2", "vulkan", "opengles3" -> renderer.lowercase()
            else -> "opengles3"
        }
        if (rendererId == "vulkan") {
            warnings += "Renderer Vulkan/Zink bersifat eksperimental dan butuh driver Vulkan + library Zink — " +
                "bila gagal, kembali ke OpenGL ES 3 di Setting."
        }
        // Ukuran jendela GLFW (piksel) — sama dengan permukaan SurfaceView di GameScreen.
        val w = windowWidth.coerceAtLeast(320)
        val h = windowHeight.coerceAtLeast(240)
        val tmpDir = File(gameDir, "tmp").apply { mkdirs() }

        // Library sistem Android untuk LD_LIBRARY_PATH (64-bit: lib64, 32-bit: lib).
        val sysLib = if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "lib64" else "lib"
        // Sama dengan JREUtils.relocateLibPath + initJavaRuntime milik Pojav:
        // lib/jli dan lib JRE, library sistem, lalu folder native Pojav (lwjgl-bridge).
        val archLib = (jre21Lib ?: jre17Lib)?.let { File(it).parentFile?.absolutePath }
        val hostArch = when (android.os.Build.SUPPORTED_ABIS.firstOrNull()) {
            "arm64-v8a" -> "aarch64"; "armeabi-v7a", "armeabi" -> "arm"; "x86_64" -> "amd64"; else -> "ia32"
        }
        val ldLibraryPath = listOf(
            "${jvmHome.absolutePath}/lib/jli",
            "${jvmHome.absolutePath}/lib",
            "${jvmHome.absolutePath}/lib/server",
            "${jvmHome.absolutePath}/lib/$hostArch/jli",
            "${jvmHome.absolutePath}/lib/$hostArch",
            "${jvmHome.absolutePath}/lib/$hostArch/server",
            archLib,
            "/system/$sysLib",
            "/vendor/$sysLib",
            "/vendor/$sysLib/hw",
            lwjglDir.absolutePath,
).joinToString(":")

        // -Djava.library.path: folder native Pojav + lib JRE + folder game.
        val libPath = listOf(
            lwjglDir.absolutePath,
            File(jvmHome, "lib").absolutePath,
            File(jvmHome, "lib/server").absolutePath,
            File(jvmHome, "lib/$hostArch").absolutePath,
            File(jvmHome, "lib/$hostArch/server").absolutePath,
            archLib,
            gameDir.absolutePath,
).joinToString(":")

        // Opsi JVM tambahan: hanya opsi yang benar-benar opsi ('-'), bukan argumen
        // game (mis. "--gameDir", nilainya) yang ikut tersimpan di profile.jvmArgs.
        // Opsi yang ditentukan ulang di bawah dibuang agar tidak bentrok.
        val replacedPrefixes = listOf(
            "-Djava.library.path=", "-Duser.home=", "-Djava.io.tmpdir=", "-Duser.dir=", "-Djava.home=",
            "-Dos.name=", "-Dos.version=", "-Dorg.lwjgl.opengl.libname=", "-Dorg.lwjgl.freetype.libname=",
            "-Dorg.lwjgl.librarypath=", "-Dorg.lwjgl.vulkan.libname=", "-Djna.", "-Dglfwstub.",
            "-Dpojav.", "-Dnet.minecraft.clientmodname=", "-Dlog4j2.formatMsgNoLookups=",
            "-Dfml.earlyprogresswindow=", "-Dloader.disable_forked_guis=",
            "-Djdk.lang.Process.launchMechanism=", "-XX:ActiveProcessorCount=",
        )
        val baseJvmArgs = profile.jvmArgs.filter { arg ->
            arg.startsWith("-") && !arg.startsWith("--") && replacedPrefixes.none { arg.startsWith(it) }
        }

        // Opsi wajib peluncuran Pojav (lihat JREUtils.getJavaArgs / launchJavaVM):
        // java.home, lokasi native JNA/freetype/gl4es, ukuran jendela GLFW stub,
        // os.name Linux + os.version Android, dan pengaman Log4j.
        val pojavArgs = listOf(
            "-Djava.home=${jvmHome.absolutePath}",
            "-Djava.io.tmpdir=${tmpDir.absolutePath}",
            "-Duser.home=${gameDir.absolutePath}",
            "-Duser.dir=${gameDir.absolutePath}",
            "-Djava.library.path=$libPath",
            "-Dos.name=Linux",
            "-Dos.version=Android-${Build.VERSION.RELEASE}",
            "-Dorg.lwjgl.opengl.libname=libgl4es_114.so",
            "-Dorg.lwjgl.freetype.libname=${lwjglDir.absolutePath}/libfreetype.so",
            "-Dorg.lwjgl.librarypath=${lwjglDir.absolutePath}",
            "-Dorg.lwjgl.vulkan.libname=libvulkan.so",
            "-Djna.boot.library.path=${lwjglDir.absolutePath}",
            "-Dglfwstub.windowWidth=$w",
            "-Dglfwstub.windowHeight=$h",
            "-Dglfwstub.initEgl=false",
            "-Dnet.minecraft.clientmodname=AxelLauncher",
            "-Dlog4j2.formatMsgNoLookups=true",
            "-Dfml.earlyprogresswindow=false",
            "-Dloader.disable_forked_guis=true",
            "-Djdk.lang.Process.launchMechanism=FORK",
            "-XX:ActiveProcessorCount=${Runtime.getRuntime().availableProcessors().coerceAtLeast(1)}",
        )
        // Opsi JVM loader (mis. -Dfabric.addMods pada profil Fabric yang menunjuk
        // folder mods cache bersama) + argumen tambahan pengguna: hanya opsi '-'
        // yang aman, dan tidak boleh menimpa opsi wajib Pojav di atas.
        val loaderJvmArgs = (loaderProfile?.jvmArgs ?: emptyList()).filter {
            it.startsWith("-") && replacedPrefixes.none { pp -> it.startsWith(pp) }
        }
        val userJvmArgs = extraJvmArgs.split(Regex("\\s+")).filter {
            it.startsWith("-") && !it.startsWith("--") &&
                listOf("-Djava.home=", "-XX:").none { pp -> it.startsWith(pp) }
        }
        val jvmArgs = baseJvmArgs + loaderJvmArgs + userJvmArgs + pojavArgs

        // Argumen game: bentuk yang dibaca net.minecraft.client.main.Main.
        val gameArgs = listOf(
            "--username", username.ifBlank { "Steve" },
            "--version", versionId,
            "--gameDir", gameDir.absolutePath,
            "--assetsDir", assetsDir.absolutePath,
            "--assetIndex", assetIndexId,
            "--uuid", "00000000-0000-0000-0000-000000000000",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ) + (loaderProfile?.takeIf { it.minecraftVersion == versionId }?.gameArgs ?: emptyList())

        // AXEL_* = kontrak dengan axel_bridge.cpp. Sisanya environment proses untuk
        // JRE Pojav, disamakan dengan JREUtils.setJavaEnvironment (gl4es + GLFW stub).
        val env = linkedMapOf(
            "AXEL_RUNTIME_ROOT" to runtimeRoot.absolutePath,
            "AXEL_JVM_HOME" to jvmHome.absolutePath,
            "AXEL_LIB_DIR" to lwjglDir.absolutePath,
            "AXEL_CLASSPATH" to cp.joinToString(":"),
            "AXEL_MAIN_CLASS" to mainClass,
            "AXEL_GAME_ARGS" to gameArgs.joinToString("\n"),
            "AXEL_VERSION" to versionId,
            "AXEL_GAME_DIR" to gameDir.absolutePath,
            "AXEL_WINDOW_WIDTH" to w.toString(),
            "AXEL_WINDOW_HEIGHT" to h.toString(),
            // Mesin peluncur utama Axel (JNI_CreateJavaVM + main langsung).
            // "pojav" = paksa jalur cadangan VMLauncher (untuk diagnosis).
            "AXEL_ENGINE" to "axel",
            "POJAV_NATIVEDIR" to lwjglDir.absolutePath,
            "JAVA_HOME" to jvmHome.absolutePath,
            "HOME" to gameDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "LD_LIBRARY_PATH" to ldLibraryPath,
            "LIBGL_MIPMAP" to "3",
            "LIBGL_NOERROR" to "1",
            "LIBGL_NOINTOVLHACK" to "1",
            "LIBGL_NORMALIZE" to "1",
            "LIBGL_ES" to if (rendererId == "opengles2") "2" else "3",
            "FORCE_VSYNC" to "false",
            "POJAV_RENDERER" to rendererId,
            "AWTSTUB_WIDTH" to w.toString(),
            "AWTSTUB_HEIGHT" to h.toString(),
        )
        return JvmLaunchSpec(jvmArgs = jvmArgs, env = env, warnings = warnings)
    }

    /** Evaluasi rule Mojang untuk Linux (tanpa fitur demo seperti has_custom_resolution). */
    private fun linuxAllowed(rules: List<MojangRule>): Boolean {
        if (rules.isEmpty()) return true
        var allowed = false
        for (rule in rules) {
            // Rule yang bergantung pada fitur (mis. is_demo_user) atau khusus arsitektur
            // 32-bit / OS lain tidak berlaku untuk artifact umum ini → dilewati.
            if (rule.features != null && rule.features.isNotEmpty()) continue
            val os = rule.os
            if (!os?.arch.isNullOrBlank()) continue
            val osName = os?.name
            val osOk = osName == null || osName.isEmpty() || osName == "linux"
            if (!osOk) continue
            allowed = rule.action == "allow"
        }
        return allowed
    }
}
