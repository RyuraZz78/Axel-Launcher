# Konteks Proyek — Axel Launcher

Dokumen ini adalah konteks utama proyek untuk siapa pun (manusia atau agen) yang
melanjutkan pengembangan di folder lokal `Documents/AxelLauncher`. Baca ini dulu
sebelum mengubah kode. **Perbarui dokumen ini setiap ada perubahan arsitektur,
versi, atau keputusan teknis penting.**

## 1. Tujuan & Status

- **Axel Launcher**: launcher Minecraft Java Edition untuk Android, UI landscape,
  Kotlin + Jetpack Compose. Gaya PojavLauncher, tanpa root, semua perubahan bisa
  dibalik (tidak mengubah file sistem).
- **Target pengguna**: HP Android 10+ (minSdk 26, targetSdk 28, compileSdk 35).
- **Versi saat ini**: `0.9.28` (versionCode 39) — lihat `app/build.gradle.kts`.
- **Fitur utama**: Instance Manager (wizard popup), unduh Minecraft resmi dari
  Mojang (client, assets, libraries, natives), Modrinth (mod & modpack), loader
  resmi Fabric/Quilt/Forge/NeoForge, background dinamis + palet warna, pemutar
  musik lokal (Media3 ExoPlayer dengan playlist tersimpan), overlay kontrol
  sentuh ala Bedrock yang bisa dikustomisasi (geser posisi + tambah/hapus
  tombol), Setting global (resolusi game, batas FPS, renderer), tab About, dan
  peluncuran game memakai **metode PojavLauncher asli** (JRE17/JRE21
  OpenJDK-Android + bridge dari APK Pojav). **Sistem AOE sudah DIHAPUS total.**
- **Status jujur**: kode v0.9.0 belum pernah dikompilasi/diuji di perangkat oleh
  agen pembuatnya (tidak ada Gradle/NDK di lingkungan agen). Kompilasi terjadi di
  GitHub Actions (`.github/workflows/build-apk.yml`, `:app:assembleDebug`), lalu
  APK debug diuji di HP. Jangan pernah mengklaim sudah teruji di device bila belum.

## 2. Cara Build & Uji

- **Lokal**: buka folder di Android Studio (JDK 17). Butuh NDK `26.3.11579264` (r26d; BUKAN `...265`, angka itu tidak ada di repo Google dan membuat sdkmanager gagal "Failed to find package")
  dan CMake `3.22.1` untuk `libaxelbridge.so`. Modul: `app` saja.
- **CI**: push ke `RyuraZz78/Axel-Launcher` (branch `main`/`master`) → GitHub
  Actions → artifact `axel-launcher-debug-apk`. Workflow memeriksa dulu bahwa
  `AxelApplication.kt` dan `MainActivity.kt` tidak tertukar (pernah terjadi).
- **Belum ada unit test** di repo (`app/src/test` belum ada).
- **Alur uji di HP**:
  1. Tab **Instance**: ketuk **+** untuk membuka wizard popup, pilih versi
     (disarankan **MC 1.20.4 atau lebih lama**), loader, lalu unduh.
  2. Setelah unduhan selesai aplikasi otomatis membuka panel Mainkan untuk
     instance itu; runtime bawaan (JRE17/JRE21 + bridge Pojav) dipasang
     otomatis. Bila perlu manual, panel Mainkan tetap menyediakan tombol
     unduh JRE / impor APK Pojav resmi.
  3. Tekan **▶ Mainkan** saat semua status ✓.
  4. Setting ada di ikon gear kanan atas: resolusi, batas FPS, renderer,
     kustomisasi kontrol, login offline, ganti background.
  5. Saat gagal: logcat tag `AxelBridge` (C++), `AxelJvm` (stdout/stderr JVM),
     `AxelPojav` (impor APK); file log `files/logs/axel-jvm.log` di folder game.

## 3. Peta Folder

```
app/src/main/cpp/axel_bridge.cpp     JNI libaxelbridge: peluncur JVM (jalur Pojav + cadangan)
app/src/main/cpp/CMakeLists.txt      definisi libaxelbridge.so
app/src/main/java/org/lwjgl/glfw/CallbackBridge.java
                                     kelas ART yang dicari libpojavexec.so (JANGAN dihapus)
app/src/main/java/com/axel/launcher/
  AxelApplication.kt, MainActivity.kt  Application + UI: sidebar Instance/Music/Kontrol,
                                     About di bawah, Setting ikon gear kanan atas
  core/memory/MemoryGuard.kt         validasi alokasi RAM vs perangkat (RamPreset)
  core/perf/PotatoMode.kt            mode hemat untuk HP lemah
  core/theme/*                       AxelTheme, BackgroundPalette, DynamicColorExtractor
  feature/about/AboutPanel.kt        tab About (pengganti Dashboard)
  feature/settings/GameSettings.kt   LaunchSettings: resolusi, batas FPS, renderer
  feature/background/*               DynamicBackground, BackgroundSettings
  feature/instance/*                 InstanceModels, InstanceRepository (JSON per instance),
                                     InstanceViewModel
  feature/minecraft/*                MojangClient (API resmi Mojang, streaming, SHA-1),
                                     (dihapus 0.9.5 — kini wizard instance)
  feature/modrinth/*                 ModrinthClient (API v2), DownloadQueue
  feature/music/*                    MusicPlayerController (ExoPlayer + playlist lokal tersimpan),
                                     MusicStreamResolver (stub lama, tidak dipakai UI)
  feature/touchcontrol/*             ControlPanel (kustomisasi geser/tambah tombol), ControlPrefs
                                     (prefs axel_touch), OverlayConfig, TouchOverlay
  feature/launch/                    LaunchProfile (heap via MemoryGuard), RuntimeManager
                                     (status + buildLaunchSpec), GameLaunchPanel (panel
                                     Mainkan di tab Instance), GameScreen (SurfaceView)
  feature/launch/runtime/PojavRuntimeInstaller.kt
                                     unduh/ekstrak JRE17, impor APK Pojav, impor zip/tar.xz,
                                     TarReader streaming
  feature/launch/nativebridge/NativeBridge.kt
                                     wrapper JNI satu-satunya titik kontak Kotlin ↔ C++
app/proguard-rules.pro               keep rule JNI (NativeBridge, CallbackBridge, model)
.github/workflows/build-apk.yml      CI build debug APK
README.md                            ringkasan arsitektur & catatan jujur
PANDUAN-PUSH.md                      panduan unggah ke GitHub
```

## 4. Arsitektur Peluncuran (v0.9.24, mesin Axel + bridge Pojav)

Lokasi data runtime: `filesDir/runtime/` (`jre17/`, `lwjgl-bridge/`,
`lwjgl-bridge/jars/`). File game: `filesDir/...` sesuai `MojangClient`/panel.

1. **JRE17 OpenJDK-Android** (`PojavRuntimeInstaller.downloadAndInstallJre`):
   unduh `.tar.xz` resmi per-ABI (arm64/x86_64/arm/x86), ekstrak streaming
   dengan `TarReader` + `XZInputStream` ke `runtime/jre17/` (flatten satu folder
   pembungkus). `libjvm.so` ada di `jre17/lib/server/`.
2. **Impor APK Pojav** (`importPojavApk`): salin APK ke cache, pindai 2 kali
   dengan `java.util.zip.ZipFile`:
   - `lib/<abi>/*.so` (ABI perangkat diprioritaskan) → `runtime/lwjgl-bridge/` datar
     (termasuk `libpojavexec.so`, `libgl4es_114.so`, `liblwjgl*.so`, `libopenal.so`,
     `libfreetype.so`, `libjnidispatch.so`).
   - `assets/**/lwjgl-glfw-classes.jar` → `runtime/lwjgl-bridge/jars/` (LWJGL fork
     sisi JRE: `org.lwjgl.glfw.GLFW` versi Pojav).
   Jangan menolak APK hanya karena jar tidak ada (ekstrak .so tetap jalan; status
   bridge akan ✗ secara jujur). Lindungi path traversal.
3. **`RuntimeManager.status()`**: memeriksa file Mojang + JRE + bridge Pojav
   (`isPojavBridgeInstalled` = `libpojavexec.so` + `libgl4es_114.so` +
   `lwjgl-glfw-classes.jar` tidak kosong) + memanggil `NativeBridge.ensureLoaded()`.
   `RuntimeStatus.playable` menentukan munculnya tombol "▶ Mainkan".
4. **`RuntimeManager.buildLaunchSpec()`**: menyusun dari `version.json` resmi:
   - classpath: `lwjgl-glfw-classes.jar` **paling depan**, jar lain di
     `lwjgl-bridge/**`, client.jar, library Maven Mojang yang lolos rule linux
     dan ada di disk.
   - argumen JVM: opsi instance dari `profile.jvmArgs` (hanya yang diawali `-`, bukan
     `--`; opsi yang ditimpa dibuang) + opsi wajib Pojav (`-Djava.home`,
     `-Duser.home`, `-Dos.name=Linux`, `-Dos.version=Android-<REL>`,
     `-Dorg.lwjgl.opengl.libname=libgl4es_114.so`, `-Dorg.lwjgl.freetype.libname=…`,
     `-Dglfwstub.windowWidth/Height/initEgl=false`, `-Djna.boot.library.path`,
     `-Dlog4j2.formatMsgNoLookups=true`, `-XX:ActiveProcessorCount`, dst).
   - argumen game: `--username --version --gameDir --assetsDir --assetIndex --uuid
     --accessToken 0 --userType legacy --versionType release`.
   - env `AXEL_*` (kontrak dengan C++): `AXEL_RUNTIME_ROOT`, `AXEL_JVM_HOME`,
     `AXEL_LIB_DIR`, `AXEL_CLASSPATH`, `AXEL_MAIN_CLASS`, `AXEL_GAME_ARGS`
     (baris dipisah `\n`), `AXEL_GAME_DIR`, `AXEL_WINDOW_WIDTH/HEIGHT`,
     `AXEL_ENGINE=axel` ("pojav" = paksa jalur cadangan VMLauncher).
   - env proses Pojav: `JAVA_HOME`, `HOME`, `TMPDIR`, `LD_LIBRARY_PATH`,
     `LIBGL_MIPMAP/NOERROR/NOINTOVLHACK/NORMALIZE`, `LIBGL_ES` (2 untuk
     opengles2, selain itu 3), `FORCE_VSYNC=false`, `POJAV_RENDERER` dari Setting
     (opengles3 default / opengles2 / vulkan eksperimental), `AWTSTUB_WIDTH/HEIGHT`,
     `POJAV_NATIVEDIR`.
   Jangan hapus `FORCE_VSYNC`/`POJAV_RENDERER` (kode Pojav membaca keduanya).
5. **C++ `axel_bridge.cpp`** (`libaxelbridge.so`):
   - `nativeStartGame` (thread ART): `ensurePojavRegistered()` → `dlopen
     libpojavexec.so` (RTLD_NOW|RTLD_GLOBAL) → panggil `JNI_OnLoad(vm ART)` →
     `dlsym` `VMLauncher_launchJVM`, `JREUtils_setupBridgeWindow/releaseBridgeWindow/
     setLdLibraryPath`, `critical_send_*` → simpan `winW/winH` dari `AXEL_WINDOW_*`.
     Kelas `org.lwjgl.glfw.CallbackBridge` (di Java app) wajib ada dan tidak boleh
     di-obfuscate. `FindClass` harus berjalan di thread Java pemanggil.
   - **MESIN AXEL (utama)** `runAxelLaunch`: thread game attach ART, `applyEnv`
     (semua env non-`AXEL_`), `LD_LIBRARY_PATH` = folder libjvm + `<jre>/lib` +
     lwjgl-bridge + env Kotlin, `setLdLibraryPath`, lalu `loadMinimalJreLibs`
     (hanya libjli/libjava/libverify + libjvm; BUKAN semua .so),
     `setupBridgeWindow(surface)`, `chdir(gameDir)`, susun opsi
     `JNI_CreateJavaVM` dari jvmArgs instance/Kotlin + `-Djava.class.path`
     (classpath dari `AXEL_CLASSPATH`; `-cp`/dup java.class.path dibuang; jamin
     java.home/java.library.path/os.name), `JNI_CreateJavaVM(ignoreUnrecognized)`,
     lalu `FindClass(mainClass)` + `main(String[])` lewat JNI (`invokeMain`).
     Tanpa lapisan VMLauncher/JLI_Launch. Sukses → `SELESAI: ... (mesin Axel)`.
     Gagal membuat JVM → fallback otomatis ke VMLauncher Pojav (di bawah).
   - **JALUR CADANGAN POJAV** `runPojavLaunch`/`launchViaPojav` (dipakai bila
     `JNI_CreateJavaVM` gagal atau `AXEL_ENGINE=pojav`): muat semua .so JRE
     (`loadJreNativeLibs`), argv `["java", jvmArgs..., "-cp", classpath,
     mainClass, gameArgs...]` → `VMLauncher.launchJVM` (`JLI_Launch`).
     `rc != 0` → `GAGAL: JVM Minecraft berhenti dengan kode N`.
     Stdout/stderr JVM dialihkan sekali ke logcat `AxelJvm` + file
     `logs/axel-jvm.log` (`redirectJvmOutput`, thread `jvmLogThread`).
     Setelah JVM berhenti: `releaseBridgeWindow` + GlobalRef surface dilepas.
   - JANGAN hapus jalur cadangan VMLauncher: itu jaring pengaman bila
     `JNI_CreateJavaVM` bermasalah di perangkat tertentu.
   - input `nativeSendInput(eventType, a, b, c)`: 1=KEY_DOWN, 2=KEY_UP (keycode
     GLFW, a; `sendChar` untuk 32..126 saat down), 3=TOUCH_MOVE (a,b 0..1 →
     piksel jendela), 4=TOUCH_DOWN (kursor + mouse kiri tekan), 5=TOUCH_UP,
     6=SCROLL (a=xoffset, b=yoffset). `sendScreenSize(winW, winH)` dikirim sekali
     sebelum event pertama. Semua lewat `critical_send_*` bila tersedia.
   - `nativeStatus()`: "Siap." / "MEMULAI:" / "MENYIAPKAN:" / "MEMUAT_JVM:" /
     "MEMBUAT_JVM:" / "MENJALANKAN:" / "SELESAI:" / "GAGAL:" / "BELUM_TERSEDIA:" /
     "SEDANG_BERJALAN:".
   - **JVM hanya bisa dijalankan sekali per proses**: percobaan kedua mengembalikan
     GAGAL "sudah pernah dijalankan… force stop". Ini disengaja.
   - **JANGAN memanggil `JREUtils.initializeHooks`/`setupExitMethod`** dari Axel:
     hook exit Pojav memanggil `nominal_exit` yang butuh state yang tidak kita isi
     (bisa SIGSEGV). Hook exit memang dilewati.
   - Saat JRE memuat `libpojavexec.so` lewat `System.loadLibrary("pojavexec")`,
     `JNI_OnLoad` dipanggil lagi dengan vm JRE (cabang yang mengisi `runtimeJavaVMPtr`);
     ini normal dan diandalkan GLFW Pojav.
6. **Kotlin `NativeBridge`**: `ensureLoaded()`, `startGame(surface, args, env)`,
   `status()`, `sendInput(eventType, a, b, c)`; konstanta di `InputEvent`.
   Nama simbol JNI harus cocok dengan `Java_com_axel_launcher_feature_launch_nativebridge_NativeBridge_*`
   di C++ (`nativeStartGame`, `nativeStatus`, `nativeSendInput`).
7. **`GameScreen`**: `SurfaceView` + `TouchOverlay`. Drag = TOUCH_DOWN/MOVE/UP.
   Tombol overlay → keycode GLFW: JUMP 32 (Space), SNEAK 340 (Left Shift),
   SPRINT 341 (Left Ctrl), INVENTORY 69 (E), HOTBAR 49 (1), CHAT 84 (T),
   DROP 81 (Q), PAUSE 256 (Esc), PERSPECTIVE 294 (F5). Status bridge
   dipoll tiap 500 ms; kegagalan ditampilkan jujur di kartu.

## 5. Aturan & Konvensi (WAJIB)

- **Jangan hapus fitur yang ada** dan jangan ganti implementasi nyata dengan
  placeholder/dummy. Jangan menghapus panggilan `NativeBridge` atau mengganti
  sistem peluncuran dengan tiruan. (Pengecualian: sistem AOE `core/optimal/*`
  dan tab Dashboard memang sudah dihapus atas permintaan pengguna di 0.9.24 -
  jangan dihidupkan lagi.)
- Pertahankan paket & arsitektur yang ada (`com.axel.launcher.feature.*`,
  `core.*`). Cek hubungan API antar-file sebelum mengubah tanda tangan.
- UI update hanya lewat ViewModel + `StateFlow`; jangan simpan `Context`/`Activity`
  di singleton; Context hanya `applicationContext` di repository/installer.
- Semua unduhan/ekstraksi besar wajib streaming (`BufferedInputStream`, buffer
  64 KB, `FileOutputStream`), tidak pernah `readBytes()` untuk file besar.
- Singletons hanya `object` tanpa Context (mis. `NativeBridge`, `PotatoMode`).
- Android 10+ tanpa root; `targetSdk = 28` **disengaja** agar `dlopen` kode native
  dari `filesDir` (JRE/bridge) diizinkan — jangan naikkan tanpa solusi lain.
- `ProGuard`: pertahankan `-keep` untuk `NativeBridge`, `org.lwjgl.glfw.CallbackBridge`,
  model serialisasi.
- **Komentar blok Kotlin bersarang**: jangan pernah menulis urutan `/*` di dalam
  KDoc/komentar blok (mis. glob `*.so` setelah garis miring).
- Teks UI dan pesan error dalam **bahasa Indonesia**, jujur apa adanya
  ("BELUM_TERSEDIA", "GAGAL", daftar kekurangan).
- JANGAN pakai `android.view.Surface` di tipe publik kecuali di parameter `Any?`
  pada `NativeBridge` (agar tidak bocor).
- Jangan mengklaim sudah dikompilasi/diuji bila belum; jika hanya cek statis,
  katakan begitu.
- Setelah mengubah kode: perbarui versi di `app/build.gradle.kts`
  (versionCode +1, versionName), perbarui `README.md`/`AGENTS.md` bila relevan,
  dan lakukan cek statis (keseimbangan kurung, grep pemanggil & simbol JNI).

## 6. Batasan & Hal yang Belum Selesai

- Runtime bawaan APK berisi JRE17 + JRE21 (arm64-v8a); ABI lain mengunduh JRE
  dari GitHub Pojav.
- Renderer: **OpenGL ES 3 via GL4ES** (`opengles3`) default, `opengles2`
  tersedia. Opsi Vulkan/Zink di Setting bersifat eksperimental dan belum ada
  library Zink yang dibundel.
- Pemutar musik memakai file audio lokal (SAF `OpenMultipleDocuments`, playlist
  + volume di prefs `axel_music`). `MusicStreamResolver` (stub lama) tidak
  dipakai UI; tidak ada streaming YouTube.
- Batas FPS ditulis ke options.txt instance (`maxFps`, 260 = tak terbatas)
  lewat `GameSettings.applyFpsLimit` saat game dimulai; resolusi & renderer
  diambil dari `LaunchSettings` (prefs `axel_settings`).
- AOE dihapus: tidak ada lagi `core/optimal`, `feature/dashboard`, tombol
  "Optimalkan", thermal/performance monitor, atau log `aoe-optimization.log`.
- Login online (Microsoft) belum ada — akun offline (`accessToken 0`).
- `dummyMemory()` di `GameLaunchPanel` hanya fallback pratinjau bila
  `deviceMemory` tidak diberikan.
- `lib/arm64-v8a` dll. TIDAK dibundel di APK Axel; JRE dan bridge diimpor saat
  runtime dari sumber resmi (lihat bagian 4).
- `importRuntimeZip`/`importLwjglZip` (jalur zip lama) masih ada untuk
  kompatibilitas; bridge dianggap siap hanya lewat `isPojavBridgeInstalled()`.

## 7. Langkah Berikutnya (ide, belum dikerjakan)

1. Verifikasi build CI v0.9.0 dan uji di HP; kumpulkan logcat `AxelBridge`/
   `AxelJvm` bila gagal, perbaiki argumen/env atau urutan inisialisasi.
2. Tangani restart setelah game ditutup tanpa force stop (mis. minta pengguna
   menutup aplikasi atau menampilkan instruksi jelas — saat ini kartu GAGAL
   sudah menyarankan force stop).
3. Dukungan JRE21 (unduh runtime kedua) untuk MC 1.20.5+ dan pemilihan otomatis
   berdasarkan `javaVersion.majorVersion`.
4. Dukungan mod loader (Forge/Fabric/Quilt) di `buildLaunchSpec` & unduhan.
5. Login Microsoft resmi (OAuth device code) untuk akun online.
6. Uji unit untuk `RuntimeManager` (rule linux, penyusunan argumen) dan
   `PojavRuntimeInstaller` (nama entry, pemilihan ABI).

## 8. Riwayat Singkat Versi

- 0.3.0–0.8.2: UI landscape, tema kontras, 7 tab, unduhan Mojang resmi, JRE17
  Pojav, impor LWJGL zip, `RuntimeManager`, NativeBridge, GameScreen.
- 0.9.0: jalur Pojav asli — impor APK PojavLauncher resmi (`importPojavApk`),
  kelas ART `org.lwjgl.glfw.CallbackBridge`, `axel_bridge.cpp` ditulis ulang
  (JNI_OnLoad ART, setupBridgeWindow, VMLauncher.launchJVM, `critical_send_*`,
  log JVM ke logcat `AxelJvm` + file), argumen/env gaya Pojav di
  `buildLaunchSpec`, keycode GLFW di overlay, status JNI memuat `libaxelbridge`,
  keep rule ProGuard, versi 0.9.0/11.


- 0.9.5: Sistem multi-instance lengkap (spec MULTI-INSTANCE) — menu/tab
  "Minecraft" DIHAPUS dari sidebar (rail kini scrollable); unduhan versi Mojang
  pindah ke wizard buat instance. InstanceModels diperluas (status, Java
  runtime, resolusi, argumen JVM tambahan); InstanceRepository: subfolder
  isolasi game/{mods,config,resourcepacks,shaderpacks,saves,screenshots},
  backupInstance/exportInstance/importInstance/inspect (repair), refreshModCount.
  File baru: ModLoaderClient (Fabric meta.fabricmc.net, Quilt
  meta.quiltmc.org, Forge files.minecraftforge.net, NeoForge
  maven.neoforged.net — kompatibilitas selalu dari metadata resmi; Forge/
  NeoForge: ekstrak version.json installer, prosesor installer tidak dijalankan),
  InstanceWizard (4 langkah: versi Mojang piston-meta v2 + cari/filter
  release/snapshot/old_beta/old_alpha → loader kompatibel → nama/RAM/resolusi →
  unduh client+assets+libraries SHA-1 (resume HTTP Range, .part dipertahankan
  saat batal) + loader, profil ditulis ke loader-profile.json), ManageInstanceCard
  (Play/Manage: RAM/Java/resolusi/argumen, Duplicate/Export/Backup/Repair,
  hitungan folder, Hapus dengan backup dulu). RuntimeManager.buildLaunchSpec:
  parameter opsional LoaderProfile + extraJvmArgs — classpath loader (cek
  kecocokan versi MC), mainClass loader, argumen game loader, dan
  game/mods/*.jar aktif per instance ditambahkan. MojangClient.fetchManifest
  kini piston-meta.mojang.com; downloadVerified/downloadClient mendukung resume
  Range (206; .part tidak dihapus saat cancel di downloadClient). MinecraftDownloadPanel.kt
  DIHAPUS (digantikan wizard). Download Mojang lama yang sudah terpasang tetap
  dipakai dari cache minecraftRoot bersama. SEPENUHNYA belum dikompilasi — cek
  statis saja (kurung seimbang, pemanggil & simbol JNI utuh).

- 0.9.6/17: fix compile CI — destructuring loop insertMavenLibraries ambigu, escape regex `\d`/`\s` tidak valid di string Kotlin.

- 0.9.7/18: fix compile CI lanjutan — regex forgeMinecraftVersions jadi raw string (escape `"` mengakhiri string), tambah import decodeFromString GameLaunchPanel; audit statis: string tak-tertutup 0, destructuring aneh 0.

- 0.9.8/19: fix 404 aset Mojang — URL object wajib format resources.../<2char pertama>/<hash>, sebelumnya hanya /<hash> sehingga selalu 404 (bug lama MojangClient.downloadAssets).

- 0.9.9/20: teks lebih kontras (AxelTheme: surface alpha .96/.97, onSurface/onSurfaceVariant solid, outline jelas, error kontras) + wizard buat instance jadi popup Dialog tengah layar (usePlatformDefaultWidth=false, 72% lebar, scrim). Cek keseimbangan kurung memakai stripper string/komentar yang benar (penghitung regex lama tertipu kurung di dalam string).

- 0.9.10/21: kontras UI mengikuti luminansi background — ExtractedPalette kini membawa meanLuminance+dominantLuminance (WCAG dari bitmap sampel); AxelTheme memilih sisi gelap/terang dari luminansi background (bukan tema sistem), surface di-tint dominan tapi pekat (alpha .97-.98), primary/secondary dipaksa kontras >=3.0, errorContainer/on* eksplisit di semua cabang; MainActivity: surface alpha .35-.92 dinormalkan ke .92-.98, scrim Hitam diganti surface gradien adaptif, Color.White hardcode & teks errorContainer -> onSurface/error; kartu fitur lain alpha .88-.94 -> .97-.98. Cek kurung stripper benar: semua file seimbang.

- 0.9.11/22: popup wizard instance lebih compact (lebar 72%->54%, tinggi 88%->80%, padding 16->10dp, spacer rapat, list versi max 300->190dp & loader 260->168dp, item padding 12x8->10x5dp) + teks versi Minecraft/loader dibuat tegas (selalu Bold bodyMedium onSurface, kartu terpilih memakai primaryContainer/onPrimaryContainer, info jumlah versi SemiBold onSurface) + warna dasar cabang gelap diganti hitam agak terang/abu-hitam (#0B0F14/#12181F -> #232A31/#272F38, surfaceVariant #39434F; fallback, ekstraksi, dynamic). Cek kurung stripper: seimbang.

- 0.9.12/23: struktur popup wizard instance diubah jadi form satu layar TIPE VERSI (release/snapshot/old_beta/old_alpha/semua) -> VERSION (cari + daftar pilihan, pilih langsung memuat loader kompatibel) -> LOADER (Vanilla/Fabric/Forge/NeoForge/Quilt + daftar versi kompatibel) -> MODPACK source Modrinth (ModrinthClient.searchModpacks facet project_type:modpack; CONFIRM mengunduh .mrpack kompatibel via downloadLatestModpackFile ke game/modpacks/, SHA-1 streaming, tidak diekstrak otomatis) -> nama/RAM/resolusi ringkas -> tombol CONFIRM penuh + ringkasan pilihan. Wizard kini menerima ModrinthClient (app.modrinthClient diteruskan MainActivity). Langkah unduh tetap di popup yang sama setelah CONFIRM.

- 0.9.13/24: fix compile CI 0.9.12 — `app` tidak ada di scope AxelHome, jadi ModrinthClient sekarang diteruskan sebagai parameter `modrinthClient` AxelHome (dari app.modrinthClient di pemanggil) lalu ke CreateInstanceWizard(modrinth = modrinthClient). Cek kurung MainActivity seimbang.

- 0.9.14/25: chip Background/Hapus BG di kanan atas area utama DIHAPUS (ganti background tetap ada di tab Setting: Ganti/Hapus Background); ikon sidebar emoji berwarna diganti RailIcon minimalis digambar Canvas garis 1 warna tema-aware (kubus Instance, grafik Dashboard, not Music, d-pad Kontrol, segitiga Mainkan, gear Setting; aktif = primaryContainer + garis lebih tebal) dan MainTab.icon dihapus; avatar lingkaran huruf diganti PlayerSkin: skin player bloky ala Minecraft digambar Canvas, warna kulit/rambut/baju/celana diturunkan stabil dari hash nama akun (tiap nama beda tampilan tanpa file skin eksternal).

- 0.9.15/26: PlayerSkin digambar ulang persis model pemain Minecraft 3D 1:1 — kotak kepala 8x8x8, badan 8x12x4, lengan/kaki 4x12x4 (total tinggi 32 piksel), proyeksi ortografik miring tetap (layarX=x+0.38z, layarY=y-0.22z) sehingga wajah depan + sisi kanan + atas terlihat; semua sisi digambar berurutan (sisi, atas, depan) dengan shading tetap, overlay rambut diperbesar 0.5 piksel seperti model asli, wajah Steve standar (rambut 2 baris, mata, hidung, mulut), lengan baju 5px lalu kulit, kaki celana lalu sepatu 2px. Menghapus @Composable yang salah pada data class McBox dari kode sebelumnya. Cek kurung stripper: seimbang.

- 0.9.16/27: PlayerSkin kini BISA DIGESER untuk memutar 3D — render diganti dari proyeksi miring tetap menjadi model kubus asli (kepala 8x8x8, badan 8x12x4, lengan/kaki 4x12x4) dengan rotasi yaw (geser horizontal) + pitch terbatas (geser vertikal, -0.45..0.55 rad) dan painter algorithm (semua wajah McFace diurutkan kedalaman kamera lalu digambar ulang terurut, drawPath langsung di quadFace dihapus) sehingga sisi yang menghadap kamera selalu benar; detail piksel wajah/lengan/sepatu/rambut digambar per-piksel 1x1 model pada bidang yang benar (wajah kepala z=-2 setelah kepala digeser z -2..6). Label petunjuk "geser untuk memutar" di bawah skin. Cek kurung stripper: seimbang.

- 0.9.17/28: fix compile CI 0.9.16 — tambah import detectDragGestures (androidx.compose.foundation.gestures) & pointerInput yang hilang sehingga error pointerInput/detectDragGestures/consume/x/y hilang; RailButton ditandai @Composable (memanggil RailIcon/Text). Cek kurung stripper: seimbang.

- 0.9.18/29: setelah unduh instance selesai di wizard, langsung main — AxelHome.onCreated (baru) memilih instance, meng-set autoPlayInstanceId, dan pindah ke tab Mainkan; GameLaunchPanel menerima autoPlay/onAutoPlayConsumed: showGame diinisialisasi dari autoPlay per instance dan LaunchedEffect membuka game begitu status playable terkonfirmasi (bila JRE/bridge belum ada, panel tetap di Mainkan menampilkan tombol unduh/impor yang kurang, lalu autoPlay dikonsumsi agar tidak terbuka diam-diam nanti). Cek kurung stripper: seimbang.

- 0.9.19/30: buat playable otomatis — PojavRuntimeInstaller.downloadAndInstallPojavBridge mengunduh APK PojavLauncher resmi rilis gladiolus dari GitHub (streaming+progres) lalu mengekstrak bridge (importPojavApkFile dipisah dari importPojavApk); GameLaunchPanel.autoPrepareRuntime memasang JRE17 + bridge otomatis bila file MC lengkap, autoPlay kini memicu pemasangan itu (bukan menyerah) lalu membuka GameScreen begitu playable, dan tombol ⚡ Pasang Otomatis & Mainkan tersedia manual. Cek kurung stripper: seimbang.

- 0.9.20/31: runtime Pojav DIBUNDEL di APK — assets/pojav-runtime/ berisi hasil ekstrak PojavLauncher.apk resmi gladiolus milik pengguna: lib/arm64-v8a/*.so (libpojavexec, libgl4es_114, LWJGL, OpenAL, freetype, OSMesa, dll; 21 file), jars/lwjgl-glfw-classes.jar, jre21/universal.tar.xz + bin-arm64.tar.xz. PojavRuntimeInstaller.installBundledRuntime(context) menyalin bridge + mengekstrak JRE21 ke runtime/ sekali (marker .bundled-pojav-v1), isJre21Installed() memeriksa lib/<arch>/server/libjvm.so; RuntimeManager memilih JVM sesuai javaVersion vs requiredJava (JRE21 untuk MC ≥1.20.5, JRE17 untuk lainnya) + LD_LIBRARY_PATH/java.library.path ikut lib/<arch>; axel_bridge.cpp: listSubDirs + loadJreNativeLibs memuat lib/<arch>/{,jli,server}, kandidat libjvm.so mencakup lib/aarch64|arm|amd64/server, jvmDir dari parent jvmLib; GameLaunchPanel.autoPrepareRuntime mencoba runtime bawaan dulu (offline) baru unduh GitHub bila kurang. Runtime bawaan hanya arm64-v8a; ABI lain jatuh ke unduhan APK penuh. Cek kurung stripper: seimbang.

- 0.9.21/32: bundel JRE17 juga — assets/pojav-runtime/jre17/ (universal.tar.xz + bin-arm64.tar.xz dari components/jre-new Pojav, Java 17.0.14). installBundledRuntime kini mengekstrak JRE17 ke runtime/jre17 DAN JRE21 ke runtime/jre21 (marker .bundled-pojav-v2), plus helper isJre17Installed; RuntimeManager memilih JRE17 untuk MC yang butuh ≤17 dan JRE21 untuk ≥21. Cek kurung stripper: seimbang.

- 0.9.22/33: fix compile CI 0.9.21 — jre17Dir (tidak ada) diganti jreDir pada ekstraksi JRE17 bawaan.

- 0.9.28/39: fix compile CI 0.9.27 — import `MojangClient` yang hilang di `GameLaunchPanel.kt` (anchor patch sebelumnya tidak cocok) ditambahkan; audit statis menyeluruh: semua import internal ter-resolve, tanda tangan `status`/`buildLaunchSpec` cocok semua pemanggil, simbol JNI utuh, kurung seimbang di 34 file.\n\n- 0.9.27/38: fix compile CI 0.9.26 (`getOrDefault(false)` di AccountSkinLoader) + fix bug nyata natives-linux: `MojangClient.downloadLibraries` kini mendukung library ber-classifier format Mojang modern (`group:artifact:version:natives-linux` disimpan sebagai `$artifact-$version-$classifier.jar`, tidak lagi dilewati/ditimpa) sehingga natives-linux ✓ untuk MC 1.20+; GameLaunchPanel menerima `mojangClient`, otomatis melengkapi file Mojang (client/assets/libraries/natives via `ensureMojangFiles`) + memasang runtime bawaan walau panel dibuka manual (tidak lagi bergantung `mojangFilesComplete`), tombol "🔧 Perbaiki file otomatis" di cabang file belum lengkap, autoPlay tidak dikonsumsi sebelum persiapan selesai.

- 0.9.26/37: avatar beranda jadi model 3D basic bertekstur skin Minecraft 64x64 (`feature/account/AccountSkinLoader.kt`): lookup publik Mojang berdasarkan nama player (api.mojang.com → sessionserver → textures.minecraft.net), cache `filesDir/skins/<nama>.png` 24 jam; nama kosong/Steve/gagal → skin Steve bawaan `assets/skins/steve.png` (dibuat prosedural, format skin 64x64, skin 64x32 dilengkapi). Render wajah bertekstur per-piksel + backface culling + RLE per baris, drag rotasi tetap. Tombol Setting kanan atas jadi `SettingsGearButton` 48dp tanpa ripple (respons langsung). Wizard instance: opsi RAM & resolusi dihapus dari popup — RAM otomatis lewat `MemoryGuard.recommendedHeapMb(inspect(context))`, resolusi default Instance (diatur di Setting/Manage).

- 0.9.25/36: fix compile CI 0.9.24 — SettingsPanel: `fun cardColors()` lokal (memanggil @Composable CardDefaults.cardColors di fungsi non-@Composable) diganti `val cardColors = CardDefaults.cardColors(...)`; TouchOverlay memakai `theme.layoutFor(OverlayFeature.HOTBAR)` (fungsi `layoutOf` tidak ada). Cek statis lolos.

- 0.9.24/35: permintaan pengguna — HAPUS TOTAL SISTEM AOE (`core/optimal/*` dan
  `feature/dashboard/PerformanceDashboard.kt` dihapus, OptimizationEngine keluar
  dari AxelApplication, LaunchProfile memakai MemoryGuard/RamPreset + argumen JVM
  dasar, keep rule ProGuard optimal dibuang); sidebar baru: Instance, Music,
  Kontrol, About di paling bawah; tab Mainkan & Dashboard dihapus, Setting pindah
  ke ikon gear kanan atas; kata-kata/kutipan dihapus; panel Mainkan dibuka dari
  PLAY instance/wizard (autoPlay menunggu status playable); Setting berisi
  Akun/Background, Resolusi Game (preset + W/H kustom), Batas FPS, Renderer
  Grafis (opengles3/opengles2/vulkan eksperimental), Kustomisasi Kontrol; music
  player nyata (ExoPlayer, pilih lagu lokal SAF, playlist+volume tersimpan,
  lanjut antar tab); kontrol sentuh bisa digeser di pratinjau + tambah/hapus
  tombol (CHAT/DROP/F5/ESC) dengan penyimpanan ControlPrefs; MinecraftProfiles
  dst. dihapus; README/AGENTS diperbarui. Cek statis string/brace/kurung lolos,
  belum dikompilasi di CI.

- 0.9.23/34: MESIN PELUNCUR AXEL SENDIRI (adopsi bridge Pojav, ganti mesin peluncur) — axel_bridge.cpp: runAxelLaunch jadi jalur utama: JNI_CreateJavaVM + panggil mainClass.main(String[]) lewat JNI (tanpa VMLauncher/JLI_Launch), pemuat minimal loadMinimalJreLibs (hanya libjli/libjava/libverify/libjvm), opsi dari AOE/Kotlin diteruskan dengan java.class.path dari AXEL_CLASSPATH, cleanup releaseBridgeWindow + GlobalRef surface; VMLauncher Pojav (runPojavLaunch/launchViaPojav) jadi fallback otomatis bila JNI_CreateJavaVM gagal atau AXEL_ENGINE=pojav; redirect log JVM sekali untuk kedua mesin (g_outputRedirected); penjaga g_vmCreated. RuntimeManager menambah env AXEL_ENGINE=axel. README/AGENTS diperbarui. Cek kurung stripper C++/Kotlin: seimbang.

## 9. Alur Update di Folder Lokal

- Folder proyek lokal: `Documents/AxelLauncher` (di perangkat pengguna).
- Setiap update: ubah file di folder ini/workspace, samakan dengan folder lokal
  (salin/timpa atau via git), lalu build lewat Android Studio atau push ke GitHub
  untuk CI. Jangan menyimpan kredensial (token GitHub, keystore, dll.) di repo.
