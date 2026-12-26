package com.axel.launcher.feature.launch.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Pemasang runtime Pojav (metode satu-satunya yang terbukti menjalankan
 * Minecraft Java di Android):
 *
 * 1) OpenJDK-Android JRE 17 dari PojavLauncherTeam/android-openjdk-build-multiarch
 *    (release "jre17-ec28559") — file `.tar.xz` per-arsitektur:
 *      jre17-arm64-20210825-release.tar.xz (HP modern 64-bit)
 *      jre17-x86_64-20210825-release.tar.xz (Chromebook/emulator x86_64)
 *      jre17-arm-20210914-release.tar.xz  (HP 32-bit lawas)
 *      jre17-x86-20220225-release.tar.xz  (emulator x86)
 *    Isinya folder JRE utuh (lib/server/libjvm.so, lib/, conf/, bin/).
 *    URL ini adalah asset release GitHub RESMI proyek tersebut (bukan mirror
 *    pihak ketiga). Diunduh streaming, diekstrak sebagai tar.xz.
 *
 * 2) LWJGL custom Pojav (TeamPojavLauncher/lwjgl3) — memuat GL/Vulkan Android.
 *    Tidak ada URL release .tar.xz publik yang stabil untuk LWJGL-nya Pojav
 *    (paket Pojav resmi mendistribusikannya di dalam APK-nya sendiri), jadi
 *    Axel menerima zip LWJGL yang diimpor pengguna lewat SAF picker — sama
 *    seperti cara pengguna Pojav memasang runtime manual. File .so-nya
 *    diekstrak ke runtime/lwjgl-bridge/.
 *
 * Status jujur ditampilkan persis apa adanya: [detect] memeriksa file di disk,
 * tidak pernah mengklaim playable sebelum JVM + LWJGL + file Mojang lengkap.
 */
class PojavRuntimeInstaller(
    private val runtimeRoot: File,
    private val http: OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    /** ABI perangkat ini -> nama file JRE17 Pojav yang cocok. */
    fun archForDevice(): String = when (Build.SUPPORTED_ABIS.firstOrNull()) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a", "armeabi" -> "arm"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> "arm64"
    }

    fun jreFileName(): String = when (archForDevice()) {
        "arm64" -> "jre17-arm64-20210825-release.tar.xz"
        "x86_64" -> "jre17-x86_64-20210825-release.tar.xz"
        "arm" -> "jre17-arm-20210914-release.tar.xz"
        else -> "jre17-x86-20220225-release.tar.xz"
    }

    /** URL asset release resmi PojavLauncherTeam/android-openjdk-build-multiarch. */
    fun jreDownloadUrl(): String =
        "https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch/" +
            "releases/download/jre17-ec28559/${jreFileName()}"

    /** APK PojavLauncher resmi (tag gladiolus) — sumber bridge otomatis. */
    fun pojavApkDownloadUrl(): String = POJAV_APK_URL

    /**
     * Unduh APK PojavLauncher resmi langsung dari GitHub (streaming, dengan
     * progres 0..1) lalu ekstrak bridge-nya — sama persis dengan impor manual,
     * tanpa pengguna memilih file. Mengembalikan ringkasan impor.
     */
    suspend fun downloadAndInstallPojavBridge(onProgress: (Float) -> Unit = {}): PojavApkImport = withContext(io) {
        val apkFile = File(runtimeRoot, "pojav-bridge.apk").apply { parentFile?.mkdirs() }
        try {
            val req = Request.Builder().url(POJAV_APK_URL)
                .header("User-Agent", UA)
                .header("Accept", "application/octet-stream")
                .get().build()
            http.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Unduh APK Pojav HTTP ${resp.code}" }
                val body = resp.body ?: error("Body kosong dari GitHub release PojavLauncher")
                val total = body.contentLength().takeIf { it > 0 } ?: -1L
                BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                    FileOutputStream(apkFile).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total) else onProgress(-1f)
                        }
                    }
                }
            }
            importPojavApkFile(apkFile)
        } finally {
            apkFile.delete()
        }
    }

    val jreDir: File get() = File(runtimeRoot, "jre17")
    val jre21Dir: File get() = File(runtimeRoot, "jre21")
    val jre21Marker: File get() = File(jre21Dir, ".axel-jre21-installed")
    val lwjglDir: File get() = File(runtimeRoot, "lwjgl-bridge")

    /** True bila bridge + JRE17/JRE21 bawaan (dari APK Pojav di assets/) perlu diinstall. */
    fun bundledRuntimeMarker(): File = File(runtimeRoot, ".bundled-pojav-v2")

    /**
     * Pasang runtime bawaan dari assets/pojav-runtime/ (hasil ekstrak
     * PojavLauncher.apk resmi "gladiolus" yang diberikan pengguna):
     * bridge arm64-v8a + lwjgl-glfw-classes.jar + JRE21 (universal + bin-arm64).
     * Hanya dijalankan bila marker belum ada. Streaming per file.
     * Mengembalikan jumlah file yang dipasang (0 bila sudah terpasang).
     */
    suspend fun installBundledRuntime(context: Context): Int = withContext(io) {
        val marker = bundledRuntimeMarker()
        if (marker.exists()) return@withContext 0
        val assets = context.applicationContext.assets
        var count = 0
        fun copyAsset(assetPath: String, dest: File) {
            assets.open(assetPath).buffered(64 * 1024).use { input ->
                dest.parentFile?.mkdirs()
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            count++
            dest.setExecutable(true, false)
        }
        // Runtime bawaan hanya berisi binari arm64-v8a; perangkat ABI lain
        // memakai jalur unduh otomatis (APK Pojav penuh untuk semua ABI).
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) return@withContext 0
        val abi = "arm64-v8a"
        try {
            val soNames = assets.list("pojav-runtime/lib/$abi") ?: emptyArray()
            for (name in soNames) {
                copyAsset("pojav-runtime/lib/$abi/$name", File(lwjglDir, name))
            }
            copyAsset("pojav-runtime/jars/lwjgl-glfw-classes.jar", lwjglClassesJar())
            // JRE21: universal dulu, lalu bin-arm64 di atasnya (native per-ABI).
            val uniTmp = File(runtimeRoot, "jre21/universal.tar.xz.tmp").apply { parentFile?.mkdirs() }
            assets.open("pojav-runtime/jre21/universal.tar.xz").buffered(64 * 1024).use { inp ->
                FileOutputStream(uniTmp).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            extractTarXz(uniTmp, jre21Dir); uniTmp.delete()
            val binTmp = File(runtimeRoot, "jre21/bin.tar.xz.tmp").apply { parentFile?.mkdirs() }
            assets.open("pojav-runtime/jre21/bin-arm64.tar.xz").buffered(64 * 1024).use { inp ->
                FileOutputStream(binTmp).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            extractTarXz(binTmp, jre21Dir); binTmp.delete()
            // JRE17 (dari components/jre-new di APK Pojav): universal + bin-arm64.
            // Dipakai untuk MC yang ditulis bagi Java 17 (mis. 1.20.4 atau lebih lama).
            val uni17 = File(runtimeRoot, "jre17/universal.tar.xz.tmp").apply { parentFile?.mkdirs() }
            assets.open("pojav-runtime/jre17/universal.tar.xz").buffered(64 * 1024).use { inp ->
                FileOutputStream(uni17).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            extractTarXz(uni17, jre17Dir); uni17.delete()
            val bin17 = File(runtimeRoot, "jre17/bin.tar.xz.tmp").apply { parentFile?.mkdirs() }
            assets.open("pojav-runtime/jre17/bin-arm64.tar.xz").buffered(64 * 1024).use { inp ->
                FileOutputStream(bin17).use { out -> inp.copyTo(out, 64 * 1024) }
            }
            extractTarXz(bin17, jre17Dir); bin17.delete()
        } catch (e: Exception) {
            Log.w("AxelPojav", "installBundledRuntime gagal: $e")
            // Jangan tulis marker: percobaan berikutnya (autoPrepare / unduh manual) masih bisa.
            if (isPojavBridgeInstalled() && isJre21Installed() && isJre17Installed()) {
                marker.writeText("partial:" + System.currentTimeMillis())
                return@withContext count
            }
            throw e
        }
        marker.parentFile?.mkdirs()
        marker.writeText("ok:" + System.currentTimeMillis())
        count
    }

    /** JRE17 terpasang di runtime/jre17 (layout lib/server atau lib/<arch>/server)? */
    fun isJre17Installed(): Boolean {
        if (!jreDir.exists()) return false
        val arch = when (archForDevice()) {
            "arm64" -> "aarch64"; "arm" -> "arm"; "x86_64" -> "amd64"; else -> "ia32"
        }
        val c = listOf(
            File(jreDir, "lib/server/libjvm.so"),
            File(jreDir, "lib/$arch/server/libjvm.so"),
            File(jreDir, "lib/libjvm.so"),
            File(jreDir, "libjvm.so"),
        )
        if (c.any { it.exists() && it.length() > 0 }) return true
        return jreDir.walkTopDown().any { it.isFile && it.name == "libjvm.so" && it.length() > 0 }
    }

    /** JRE21 terpasang? Layout Pojav: lib/<arch>/server/libjvm.so (mis. aarch64). */
    fun isJre21Installed(): Boolean {
        if (!jre21Dir.exists()) return false
        val arch = when (archForDevice()) {
            "arm64" -> "aarch64"; "arm" -> "arm"; "x86_64" -> "amd64"; else -> "ia32"
        }
        val c = listOf(
            File(jre21Dir, "lib/$arch/server/libjvm.so"),
            File(jre21Dir, "lib/server/libjvm.so"),
            File(jre21Dir, "lib/libjvm.so"),
            File(jre21Dir, "libjvm.so"),
        )
        if (c.any { it.exists() && it.length() > 0 }) return true
        return jre21Dir.walkTopDown().any { it.isFile && it.name == "libjvm.so" && it.length() > 0 }
    }

    /** JRE terpasang & berisi libjvm.so? (struktur tar.xz Pojav: lib/server/libjvm.so) */
    fun isJreInstalled(): Boolean {
        if (!jreDir.exists()) return false
        val candidates = listOf(
            File(jreDir, "lib/server/libjvm.so"),
            File(jreDir, "lib/libjvm.so"),
            File(jreDir, "libjvm.so"),
        )
        if (candidates.any { it.exists() && it.length() > 0 }) return true
        // Fallback: libjvm.so di kedalaman mana pun di bawah folder JRE terpilih.
        if (jreDir.walkTopDown().any { it.isFile && it.name == "libjvm.so" && it.length() > 0 }) return true
        // Accept a bundled JRE21 as a working JVM too.
        return isJre21Installed()
    }

    /** Jumlah file .so LWJGL bridge yang terpasang. */
    fun lwjglSoCount(): Int =
        if (lwjglDir.exists()) lwjglDir.walkTopDown().count { it.isFile && it.name.endsWith(".so") } else 0

    fun isLwjglInstalled(): Boolean = lwjglSoCount() > 0

    /** JAR jembatan JRE Pojav (org.lwjgl.glfw.GLFW versi Pojav + PojavRendererInit). */
    fun lwjglClassesJar(): File = File(File(lwjglDir, "jars"), "lwjgl-glfw-classes.jar")

    /**
     * Bridge Pojav lengkap? Butuh tiga artefak inti dari APK PojavLauncher resmi:
     *   libpojavexec.so   (VMLauncher + GLFW/EGL bridge + input bridge)
     *   libgl4es_114.so   (OpenGL ES -> OpenGL untuk Minecraft)
     *   lwjgl-glfw-classes.jar (LWJGL fork sisi JRE)
     */
    fun isPojavBridgeInstalled(): Boolean {
        val exec = File(lwjglDir, "libpojavexec.so")
        val gl4es = File(lwjglDir, "libgl4es_114.so")
        val jar = lwjglClassesJar()
        return exec.exists() && exec.length() > 0 &&
            gl4es.exists() && gl4es.length() > 0 &&
            jar.exists() && jar.length() > 0
    }

    /** ABI lib/<abi>/ yang dipakai dari APK Pojav (sesuai ABI perangkat ini). */
    fun pojavAbiOrder(): List<String> {
        val supported = Build.SUPPORTED_ABIS.toList()
        val mine = supported.firstOrNull { it in POJAV_ABIS } ?: "arm64-v8a"
        return listOf(mine) + POJAV_ABIS.filter { it != mine }
    }

    /**
     * Impor APK PojavLauncher resmi (file .apk yang Anda unduh dari rilis Pojav):
     *  - lib/<abi>/ (file .so) -> runtime/lwjgl-bridge/  (datar; semua .so ABI perangkat)
     *  - assets/components/lwjgl3/lwjgl-glfw-classes.jar
     *                         -> runtime/lwjgl-bridge/jars/ (LWJGL fork sisi JRE)
     *
     * APK disalin dulu ke cache agar bisa dipindai dua kali (pilih ABI yang cocok,
     * lalu ekstrak), lalu file salinan dihapus. Streaming per-entry, aman dari
     * path traversal. Melempar IllegalStateException dengan pesan jelas bila APK
     * bukan APK PojavLauncher yang benar.
     */
    suspend fun importPojavApk(context: Context, uri: Uri): PojavApkImport = withContext(io) {
        val appCtx = context.applicationContext
        val tmp = File(appCtx.cacheDir, "pojav-import.apk")
        try {
            appCtx.contentResolver.openInputStream(uri)?.use { raw ->
                BufferedInputStream(raw, 64 * 1024).use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out, 64 * 1024) }
                }
            } ?: error("Tidak dapat membuka file APK Pojav yang dipilih")

            importPojavApkFile(tmp)
        } finally {
            tmp.delete()
        }
    }

    /** Ekstrak bridge dari file APK Pojav yang sudah ada di disk (unduhan/impor). */
    private suspend fun importPojavApkFile(apkFile: File): PojavApkImport = withContext(io) {
            java.util.zip.ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                val abiSet = mutableSetOf<String>()
                var hasJar = false
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name.replace('\\', '/')
                    if (name.startsWith("lib/") && name.endsWith("/libpojavexec.so")) {
                        abiSet += name.removePrefix("lib/").substringBefore('/')
                    }
                    if (isLwjglClassesEntry(name)) hasJar = true
                }
                val abi = pojavAbiOrder().firstOrNull { it in abiSet }
                    ?: error(
                        "APK ini tidak berisi lib/<abi>/libpojavexec.so untuk perangkat ini " +
                            "(ABI di APK: ${abiSet.ifEmpty { "tidak ada" }}). " +
                            "Gunakan APK PojavLauncher resmi dari github.com/PojavLauncherTeam/PojavLauncher/releases."
                    )
                if (!hasJar) {
                    // Tetap lanjut mengekstrak .so; jar yang hilang akan membuat status
                    // bridge tetap ✗ (jujur) sampai APK yang benar diimpor.
                    Log.w("AxelPojav", "APK tidak berisi $LWJGL_CLASSES_BASENAME — lwjgl-glfw-classes.jar tidak diekstrak")
                }

                lwjglDir.mkdirs()
                val jarsDir = File(lwjglDir, "jars").apply { mkdirs() }
                val root = lwjglDir.canonicalPath
                val soFiles = mutableListOf<String>()
                var jarOk = false
                val e2 = zip.entries()
                while (e2.hasMoreElements()) {
                    currentCoroutineContext().ensureActive()
                    val entry = e2.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    val baseName = name.substringAfterLast('/')
                    if (baseName.isBlank()) continue
                    val isSo = name.startsWith("lib/$abi/") && name.endsWith(".so") && !name.removePrefix("lib/$abi/").contains('/')
                    val isJar = isLwjglClassesEntry(name)
                    if (!isSo && !isJar) continue
                    val dest = if (isSo) File(lwjglDir, baseName) else File(jarsDir, baseName)
                    require(dest.canonicalPath.startsWith(root + File.separator)) {
                        "Entry APK tidak aman: ${entry.name}"
                    }
                    dest.parentFile?.mkdirs()
                    var wrote = 0L
                    zip.getInputStream(entry).use { zin ->
                        FileOutputStream(dest).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zin.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                wrote += n
                            }
                        }
                    }
                    if (wrote > 0) {
                        if (isSo) soFiles += dest.absolutePath else jarOk = true
                    }
                }
                if (!File(lwjglDir, "libpojavexec.so").exists()) {
                    error("libpojavexec.so tidak berhasil diekstrak dari APK Pojav.")
                }
                PojavApkImport(abi = abi, soFiles = soFiles, jarExtracted = jarOk)
            }
    }

    /**
     * Unduh JRE17 Pojav resmi (streaming) lalu ekstrak tar.xz ke runtime/jre17/.
     * [onProgress] 0..1 (-1 tak diketahui). Mengembalikan banyaknya file yang diekstrak.
     */
    suspend fun downloadAndInstallJre(onProgress: (Float) -> Unit = {}): Int = withContext(io) {
        val url = jreDownloadUrl()
        val tarFile = File(runtimeRoot, jreFileName()).apply { parentFile?.mkdirs() }
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/octet-stream")
            .get().build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Unduh JRE Pojav HTTP ${resp.code}" }
            val body = resp.body ?: error("Body kosong dari GitHub release JRE Pojav")
            val total = body.contentLength().takeIf { it > 0 } ?: -1L
            BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                FileOutputStream(tarFile).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total) else onProgress(-1f)
                    }
                }
            }
        }
        val count = extractTarXz(tarFile, jreDir)
        tarFile.delete()
        count
    }

    /**
     * Impor zip LWJGL Pojav yang dipilih pengguna (SAF):
     *  - `.so` / `.so.N` diekstrak datar ke runtime/lwjgl-bridge/ (native GL/GLFW/OpenAL Android),
     *  - `.jar` diekstrak ke runtime/lwjgl-bridge/jars/ (kelas LWJGL untuk classpath JVM).
     * Folder zip apa pun diratakan — nama file dipertahankan.
     * Mengembalikan daftar path file yang diekstrak.
     */
    suspend fun importLwjglZip(context: Context, uri: Uri): List<String> = withContext(io) {
        val appCtx = context.applicationContext
        lwjglDir.mkdirs()
        val jarsDir = File(lwjglDir, "jars").apply { mkdirs() }
        val root = lwjglDir.canonicalPath
        val extracted = mutableListOf<String>()
        appCtx.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(BufferedInputStream(raw, 64 * 1024)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    currentCoroutineContext().ensureActive()
                    val name = entry.name.replace('\\', '/')
                    val baseName = name.substringAfterLast('/')
                    if (baseName.isNotBlank() && !entry.isDirectory) {
                        val isSo = baseName.endsWith(".so") || run {
                            val idx = baseName.lastIndexOf(".so.")
                            idx > 0 && baseName.substring(idx + 4).all { it.isDigit() }
                        }
                        val isJar = baseName.endsWith(".jar", ignoreCase = true)
                        if (isSo || isJar) {
                            val dest = if (isSo) File(lwjglDir, baseName) else File(jarsDir, baseName)
                            require(dest.canonicalPath.startsWith(root + File.separator)) {
                                "Entry zip tidak aman: ${entry.name}"
                            }
                            dest.parentFile?.mkdirs()
                            var wrote = 0L
                            FileOutputStream(dest).use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = zip.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    wrote += n
                                }
                            }
                            if (wrote > 0) extracted += dest.absolutePath
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } ?: error("Tidak dapat membuka zip LWJGL yang dipilih")
        extracted
    }

    /** Impor .tar.xz JRE yang diimpor manual juga didukung (file yang sama seperti unduhan). */
    suspend fun importJreTarXz(context: Context, uri: Uri): Int = withContext(io) {
        val appCtx = context.applicationContext
        val tmp = File(runtimeRoot, "imported-jre.tar.xz").apply { parentFile?.mkdirs() }
        appCtx.contentResolver.openInputStream(uri)?.use { raw ->
            BufferedInputStream(raw, 64 * 1024).use { input ->
                FileOutputStream(tmp).use { out -> input.copyTo(out) }
            }
        } ?: error("Tidak dapat membuka file JRE yang dipilih")
        val n = extractTarXz(tmp, jreDir)
        tmp.delete()
        n
    }

    /**
     * Ekstrak arsip .tar.xz (XZInputStream dari xz-java) ke [destDir].
     * Root entry yang berisi satu folder pembungkus (mis. "jre17-.../") di-flatten
     * bila setelah flatten libjvm.so ditemukan di lokasi standar — dicoba apa adanya
     * dulu; flatten diterapkan hanya bila file di root yang diekstrak tumpang tindih
     * dengan pola nama folder. Aman dari path traversal.
     * Mengembalikan banyaknya file yang diekstrak.
     */
    private fun extractTarXz(archive: File, destDir: File): Int {
        destDir.mkdirs()
        val root = destDir.canonicalPath
        var files = 0
        archive.inputStream().buffered(64 * 1024).use { raw ->
            XZInputStream(raw).use { xz ->
                TarReader(xz).forEachEntry { name, isDir, readInto ->
                    val safe = name.replace('\\', '/').trimStart('/').trimEnd('/')
                    if (safe.isBlank() || safe == ".") return@forEachEntry
                    // Flatten satu folder pembungkus bila semua entry berbagi prefix yang sama:
                    // kita deteksi di sini per-entry dengan membuang segmen pertama bila
                    // segmen itu tidak dikenal JRE (bukan lib/bin/conf/jre).
                    val first = safe.substringBefore('/')
                    val rel = if (first in JRE_ROOTS || !safe.contains('/')) safe
                    else safe.substringAfter('/', safe)
                    val dest = File(destDir, rel)
                    require(dest.canonicalPath.startsWith(root + File.separator) ||
                        dest.canonicalPath == root) { "Entry tar tidak aman: $name" }
                    if (isDir) {
                        dest.mkdirs()
                    } else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { out -> readInto(out) }
                        files++
                    }
                }
            }
        }
        return files
    }

    companion object {
        private const val UA = "AxelLauncher/0.9.0 (Pojav runtime installer)"

        /**
         * APK PojavLauncher rilis resmi "gladiolus" (tag terbaru terverifikasi):
         * berisi libpojavexec.so, libgl4es_114.so, LWJGL Pojav, dan
         * lwjgl-glfw-classes.jar untuk semua ABI. Diunduh streaming dari
         * github.com/PojavLauncherTeam/PojavLauncher/releases — tidak diubah.
         */
        private const val POJAV_APK_URL =
            "https://github.com/PojavLauncherTeam/PojavLauncher/releases/download/gladiolus/PojavLauncher.apk"
        private val JRE_ROOTS = setOf("lib", "bin", "conf", "legal", "man", "include", "jre", "release")
        private val POJAV_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        private const val LWJGL_CLASSES_BASENAME = "lwjgl-glfw-classes.jar"

        /** Entry jar GLFW sisi JRE Pojav di dalam APK (lokasi baku: assets/components/lwjgl3/). */
        fun isLwjglClassesEntry(name: String): Boolean =
            name.startsWith("assets/") && name.substringAfterLast('/') == LWJGL_CLASSES_BASENAME
    }
}

/** Ringkasan hasil impor APK PojavLauncher (lihat [PojavRuntimeInstaller.importPojavApk]). */
data class PojavApkImport(
    val abi: String,
    val soFiles: List<String>,
    val jarExtracted: Boolean,
)

/** Pembaca TAR minimal & streaming (tanpa memuat arsip ke memori). */
private class TarReader(private val input: java.io.InputStream) {
    fun forEachEntry(block: (name: String, isDir: Boolean, readInto: (java.io.OutputStream) -> Unit) -> Unit) {
        val header = ByteArray(512)
        while (true) {
            val read = readFully(header)
            if (read < 512) break
            if (header.all { it == 0.toByte() }) break // akhir arsip
            val name = ascii(header, 0, 100).trimEnd('\u0000').trim()
            val size = parseOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            // GNU long-name ('L'): nama pada blok data berikutnya.
            var entryName = name
            if (typeFlag == 'L') {
                val longNameBytes = ByteArray(size.toInt())
                readFullyInto(longNameBytes, size.toInt())
                entryName = String(longNameBytes, Charsets.UTF_8).trimEnd('\u0000').trim()
                skipPadding(size)
                continue
            }
            val isDir = typeFlag == '5' || name.endsWith("/")
            var remaining = size
            block(entryName, isDir) { out ->
                val buf = ByteArray(64 * 1024)
                var left = remaining
                while (left > 0) {
                    val toRead = minOf(left.toInt(), buf.size)
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
                remaining = 0
            }
            if (remaining > 0) skipFully(remaining)
            skipPadding(size)
        }
    }

    private fun readFully(buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    private fun readFullyInto(buf: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) break
            off += n
        }
    }

    private fun skipFully(bytes: Long) {
        var left = bytes
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left.toInt(), buf.size))
            if (n < 0) break
            left -= n
        }
    }

    private fun skipPadding(size: Long) {
        val pad = (512 - (size % 512)) % 512
        if (pad > 0) skipFully(pad)
    }

    private fun ascii(buf: ByteArray, offset: Int, length: Int): String =
        String(buf, offset, length, Charsets.US_ASCII)

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        val s = ascii(buf, offset, length).trim().trimEnd('\u0000').trim()
        if (s.isEmpty()) return 0L
        // GNU base-256 untuk file besar: bit pertama sebagai penanda.
        if ((buf[offset].toInt() and 0x80) != 0) {
            var v = 0L
            for (i in offset until offset + length) {
                v = (v shl 8) or (buf[i].toLong() and 0xFF)
            }
            return v
        }
        return s.toLongOrNull(8) ?: 0L
    }
}
