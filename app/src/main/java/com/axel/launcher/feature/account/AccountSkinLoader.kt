package com.axel.launcher.feature.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Pemuat skin akun Minecraft untuk avatar 3D di beranda.
 *
 * - Nama kosong / "Steve" → skin Steve bawaan (assets/skins/steve.png).
 * - Nama lain → lookup publik Mojang (api.mojang.com → sessionserver → textures.minecraft.net).
 *   Ini TIDAK login/mengautentikasi akun; hanya membaca skin publik milik nama tersebut.
 * - Gagal / offline / tidak ditemukan → fallback skin Steve (jujur, tidak error ke UI).
 * - PNG disimpan di filesDir/skins/<nama>.png dan dipakai ulang 24 jam.
 */
object AccountSkinLoader {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun defaultSteve(context: Context): Bitmap? =
        runCatching {
            context.assets.open("skins/steve.png").use { BitmapFactory.decodeStream(it) }
        }.getOrNull()?.let { normalize(it) }

    suspend fun load(context: Context, playerName: String): Bitmap? = withContext(Dispatchers.IO) {
        val name = playerName.trim()
        if (name.isEmpty() || name.equals("Steve", ignoreCase = true)) {
            return@withContext defaultSteve(context)
        }
        val dir = File(context.filesDir, "skins").apply { mkdirs() }
        val key = name.lowercase().replace(Regex("[^a-z0-9_]"), "_")
        val cache = File(dir, key + ".png")
        val fresh = cache.isFile && cache.length() > 0 &&
            (System.currentTimeMillis() - cache.lastModified() < 24L * 3600_000L)
        var file = if (fresh) cache else null
        if (file == null) {
            val downloaded = runCatching { downloadSkin(name, cache) }.getOrDefault(false)
            if (downloaded) file = cache
            else if (cache.isFile && cache.length() > 0) file = cache
        }
        val bmp = file?.let { f -> runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() }
        if (bmp != null) normalize(bmp) else defaultSteve(context)
    }

    /** Unduh skin PNG ke [target] (streaming, batas 512 KB). true bila berhasil. */
    private fun downloadSkin(name: String, target: File): Boolean {
        val profileText = getText("https://api.mojang.com/users/profiles/minecraft/" + name) ?: return false
        val id = runCatching {
            json.parseToJsonElement(profileText).jsonObject["id"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false

        val sessionText = getText("https://sessionserver.mojang.com/session/minecraft/profile/" + id)
            ?: return false
        val valueB64 = runCatching {
            json.parseToJsonElement(sessionText).jsonObject["properties"]
                ?.let { el -> el as? kotlinx.serialization.json.JsonArray }
                ?.firstOrNull { p -> p.jsonObject["name"]?.jsonPrimitive?.contentOrNull == "textures" }
                ?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return false
        val decoded = runCatching { String(Base64.getDecoder().decode(valueB64)) }.getOrNull() ?: return false
        val skinUrl = runCatching {
            json.parseToJsonElement(decoded).jsonObject["textures"]?.jsonObject
                ?.get("SKIN")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return false

        val req = Request.Builder().url(skinUrl).header("User-Agent", "AxelLauncher").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return false
            val body = resp.body ?: return false
            if (body.contentLength() > 512 * 1024) return false
            val tmp = File(target.parentFile, target.name + ".part")
            var total = 0L
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > 512 * 1024) { tmp.delete(); return false }
                        out.write(buf, 0, n)
                    }
                }
            }
            if (total <= 0L) { tmp.delete(); return false }
            if (target.exists()) target.delete()
            return tmp.renameTo(target)
        }
    }

    private fun getText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "AxelLauncher").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.getOrNull()

    /** Pastikan bitmap 64x64. Skin lama 64x32 dilengkapi lengan/kaki kiri dari sisi kanan. */
    private fun normalize(src: Bitmap): Bitmap {
        if (src.width == 64 && src.height == 64) return src
        val out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        if (src.width == 64 && src.height == 32) {
            canvas.drawBitmap(src, 0f, 0f, null)
            val srcArm = android.graphics.Rect(40, 16, 56, 32)
            val srcLeg = android.graphics.Rect(0, 16, 16, 32)
            canvas.drawBitmap(src, srcArm, android.graphics.Rect(32, 48, 48, 64), null)
            canvas.drawBitmap(src, srcLeg, android.graphics.Rect(16, 48, 32, 64), null)
        } else {
            val scaled = Bitmap.createScaledBitmap(src, 64, 64, false)
            canvas.drawBitmap(scaled, 0f, 0f, null)
            if (scaled !== src) scaled.recycle()
        }
        return out
    }
}
