# Axel Launcher — Minecraft Java Edition di Android

Launcher ringan Kotlin + Jetpack Compose. Dokumen ini titik masuknya:
arsitektur, struktur, cara menjalankan kode inti, dan batasan teknis jujur.

---

## 1. Ringkasan Arsitektur & Alur Anti-Memory-Leak

### Layer (monorepo modul tunggal `app` dulu, split saat modul tumbuh)

```
UI (Compose, lifecycle-aware)
  └─ ViewModel (StateFlow<T> immutable) — tidak pernah simpan Context
       └─ Repository / UseCase (coroutine, Dispatchers.IO/Default)
            ├─ InstanceStore   (file JSON per instance di filesDir/instances/<id>/)
            ├─ ModrinthClient  (OkHttp streaming, pagination)
            ├─ DownloadQueue   (1 worker, progress per item, bisa cancel)
            ├─ RuntimeManager  (shared Java runtime di-cache, symlink/ref-count)
            └─ MusicController (Media3, MediaSession dilepas via DisposableEffect)
Native (opsional, fase lanjut)
  └─ JNI bridge: hashing SHA-1 & ekstraksi ZIP besar (streaming, buffer 8–64KB)
```

### Aturan anti-leak yang ditegakkan di kode (bukan sekadar niat)

| Risiko | Pencegahan di Axel |
|---|---|
| `Context`/`Activity` di singleton/ViewModel | ViewModel & repository hanya terima `applicationContext` sekali, atau lebih baik path `File` hasil resolve di `Application`. Callback UI selalu lewat `StateFlow`. |
| Listener / player bocor | `DisposableEffect` di Compose: `onDispose { player.release(); exoPlayer.stop() }`. Service musik `onDestroy` wajib `release()`. |
| Coroutine liar | Semua kerja di `viewModelScope` / scope milik Queue yang di-`cancel()` saat manager destroy. `ON_STOP` lifecycle → pause video & throttle animasi. |
| Heap meledak saat unduh | OkHttp `ResponseBody.byteStream()` + `BufferedInputStream`, tulis per-chunk 8KB ke file, update progress per-chunk (throttle 100ms). Tidak pernah `readBytes()` untuk file besar. |
| Bitmap raksasa | Coil `size(screenPx)`, `memoryCachePolicy` dibatasi di Potato Mode. Palette diekstrak dari bitmap yang sudah di-downscale (max 112px sisi terpanjang). |
| Daftar panjang | `LazyColumn`/`LazyGrid` + pagination Modrinth (`offset`/`limit`), bukan load semua. |
| LMK (Low Memory Killer) | Alokasi RAM JVM per instance divalidasi terhadap `ActivityManager.memoryClass` / total RAM device (lihat `MemoryGuard`). Potato Mode menolak alokasi > 50% RAM fisik. |

### Alur data tipikal
`MainActivity` → `AxelAppNav` (Compose Navigation) → Screen (collect `StateFlow`
via `collectAsStateWithLifecycle`) → ViewModel → Repository → DISK/JARINGAN.
Tidak ada global `var` yang menahan referensi layar.

---

## 2. Struktur Folder Proyek

```
AxelLauncher/
├─ settings.gradle.kts / build.gradle.kts          # root build, plugin versions
├─ gradle/libs.versions.toml                       # katalog versi (satu sumber)
├─ gradle/wrapper/
├─ app/
│  ├─ build.gradle.kts                             # Compose, Media3, Coil, OkHttp
│  ├─ src/main/
│  │  ├─ AndroidManifest.xml
│  │  ├─ java/com/axel/launcher/
│  │  │  ├─ MainActivity.kt                        # entry, tidak simpan Context global
│  │  │  ├─ AxelApplication.kt                     # inisialisasi store (applicationContext saja)
│  │  │  ├─ core/
│  │  │  │  ├─ theme/DynamicColorExtractor.kt     # Palette ringan → aksen UI
│  │  │  │  ├─ theme/AxelTheme.kt                 # Material You + fallback dinamis
│  │  │  │  ├─ memory/MemoryGuard.kt              # deteksi RAM, validasi alokasi JVM
│  │  │  │  └─ perf/PotatoMode.kt                 # profil Ultra Low-End (cache, blur, animasi)
│  │  │  ├─ feature/instance/
│  │  │  │  ├─ InstanceModels.kt                  # Instance, LoaderType, status
│  │  │  │  ├─ InstanceRepository.kt              # CRUD + duplikasi + playtime
│  │  │  │  └─ InstanceViewModel.kt
│  │  │  ├─ feature/modrinth/
│  │  │  │  ├─ ModrinthClient.kt                  # API v2: search, versions (streaming)
│  │  │  │  ├─ DownloadQueue.kt                  # queue, progress, cancel
│  │  │  │  └─ ModManagerViewModel.kt
│  │  │  ├─ feature/background/
│  │  │  │  └─ DynamicBackground.kt               # gambar/video, pause ON_STOP, throttled
│  │  │  ├─ feature/music/
│  │  │  │  ├─ MusicStreamResolver.kt            # interface extractor (modular, bisa diganti)
│  │  │  │  └─ MusicPlayerController.kt           # Media3 session lifecycle-safe
│  │  │  ├─ feature/touchcontrol/
│  │  │  │  ├─ OverlayConfig.kt                   # tema Nebula/Kosmik/Minimal + layout
│  │  │  │  └─ TouchOverlay.kt                    # D-pad, tombol, hotbar (Compose)
│  │  │  └─ feature/launch/
│  │  │     └─ LaunchProfile.kt                   # argumen JVM, validasi LMK sebelum play
│  │  └─ res/ (mipmap, values, xml/file_paths.xml)
│  └─ cpp/ (fase 2, opsional) CMakeLists.txt + hashing JNI streaming
└─ docs/ARCHITECTURE.md                            # versi panjang dokumen ini
```

> Modul Gradle terpisah (`:core`, `:feature-*`) sengaja **belum** dibuat:
> satu modul `app` lebih cepat dirawat untuk proyek solo, dan paket-paket di
> atas sudah memetakan batas modul agar split nanti tinggal pindah folder.

---

## 3. Kode Inti (di dalam `app/src/main/java/com/axel/launcher/`)

- **`core/theme/DynamicColorExtractor.kt`** — ekstrak warna dominan dari
  gambar/frame video di background thread, bitmap di-downscale dulu, hasil
  jadi `ColorScheme` aksen. Tidak menahan `Context` (bitmap diteruskan).
- **`core/theme/AxelTheme.kt`** — tema minimalis Material You; memakai hasil
  ekstraksi bila tersedia, fallback ke skema statis.
- **`feature/instance/*`** — model instance (versi MC, loader
  Fabric/Forge/NeoForge/Quilt, RAM khusus, folder terisolasi), CRUD,
  duplikasi, playtime, jumlah mod.
- **`feature/modrinth/ModrinthClient.kt`** — Modrinth API v2: pencarian
  terpaginasi, daftar versi yang cocok (game version + loader), unduhan
  streaming dengan progress + cancel lewat `DownloadQueue`.
- **`feature/background/DynamicBackground.kt`** — gambar (Coil, ukuran
  layar) atau video pendek looped+mute (Media3 `ExoPlayer`), auto-pause
  saat `ON_STOP` / saat game berjalan.
- **`feature/music/*`** — pemutar ringan berbasis *stream resolver* modular:
  UI hanya tahu `resolve(query/id) -> audioStreamUrl`. Implementasi
  resolver YouTube Music adalah **stub berantarmuka jelas** (lihat catatan
  teknis §4 — endpoint YouTube sering berubah & sensitif ToS).
  Kontrol: play/pause, next/prev, seek, volume, ducking opsional.
- **`feature/touchcontrol/*`** — overlay ala Bedrock: joystick/D-pad, jump,
  sneak, sprint, hotbar, gesture kamera. Tema **Nebula** (ungu-biru galaksi,
  glow lembut), **Kosmik** (hitam-bintang, aksen sian), dan Minimal.
  Posisi/ukuran/transparansi per-tombol bisa dikustomisasi & disimpan.
- **`core/perf/PotatoMode.kt` + `core/memory/MemoryGuard.kt`** — profil HP
  kentang: batasi cache UI, matikan blur real-time & animasi berat, batasi
  resolusi background, pause throttle saat unduh/battery saver, dan
  peringatan realistis alokasi RAM JVM.

---

## 4. Catatan Jujur & Teknis: Minecraft Java di Android

Ini bagian terpenting — jangan lewati sebelum menulis kode launch.

1. **Tidak ada JVM desktop di Android.** Android memakai ART (bukan
   OpenJDK desktop), dan Minecraft Java dibangun untuk JVM + LWJGL +
   OpenGL desktop. Axel (sejak v0.9.0) memakai metode PojavLauncher
   secara konkret, bukan tiruan:
   - **JRE17 OpenJDK-Android** resmi PojavLauncherTeam diunduh otomatis
     dari GitHub release ke `filesDir/runtime/jre17/`.
   - **Bridge Pojav** diimpor dari APK PojavLauncher resmi lewat SAF:
     `lib/<abi>/*.so` (termasuk `libpojavexec.so`, `libgl4es_114.so`,
     LWJGL Pojav) diratakan ke `filesDir/runtime/lwjgl-bridge/` dan
     `lwjgl-glfw-classes.jar` ke `runtime/lwjgl-bridge/jars/`.
   - **Mesin peluncur Axel** (`libaxelbridge.so`, C++ di
     `app/src/main/cpp/axel_bridge.cpp`) mengadopsi bridge Pojav untuk
     rendering/input, tetapi mengganti `VMLauncher.launchJVM`/`JLI_Launch`
     dengan mesin sendiri yang lebih ringan: memuat `libpojavexec.so`
     dari thread ART (`JNI_OnLoad` + kelas `org.lwjgl.glfw.CallbackBridge`
     di APK Axel), memuat hanya library inti JRE (libjli/libjava/libverify/
     libjvm), memasang surface lewat `setupBridgeWindow`, lalu membuat JVM
     langsung dengan `JNI_CreateJavaVM` dan memanggil
     `mainClass.main(String[])` lewat JNI — tanpa lapisan java launcher.
     Bila gagal, otomatis jatuh ke VMLauncher Pojav (cadangan setia).
   - Input overlay sentuh dikirim lewat `critical_send_key` /
     `critical_send_cursor_pos` / `critical_send_mouse_button` milik
     `libpojavexec.so`; stdout/stderr JVM masuk logcat `AxelJvm` dan
     `<gameDir>/logs/axel-jvm.log`.
   Yang belum ada di repo ini: uji di perangkat nyata (build lewat GitHub
   Actions, diuji di HP pengguna). Runtime bawaan berisi JRE17 (untuk
   MC ≤ 1.20.4) dan JRE21 (untuk MC ≥ 1.20.5), hanya arm64-v8a.
2. **Performa & kompatibilitas rendahan.** Banyak mod/loader berat,
   shader, dan versi MC terbaru tidak akan jalan mulus di HP low-end;
   beberapa tidak jalan sama sekali (butuh OpenGL 3.2+/4.x murni,
   ekstensi GPU tertentu). Potato Mode mengurangi beban UI launcher,
   tapi tidak mengubah hukum fisika GPU HP kentang.
3. **RAM adalah batas keras.** Alokasi JVM (`-Xmx`) yang terlalu besar
   justru memicu LMK. `MemoryGuard` memvalidasi: alokasi disarankan
   ≤ 50% RAM fisik (dan melihat `memoryClass` bila device membatasi
   heap per-proses). Di HP 3–4 GB, 1–1.5 GB per instance realistis.
4. **YouTube Music / extractor rapuh.** Endpoint & format stream
   YouTube berubah berkala, dibatasi bot-detection, dan penggunaan
   untuk audio-only di luar aplikasi resminya berisiko melanggar
   Ketentuan Layanan YouTube. Karena itu arsitekturnya modular:
   `MusicStreamResolver` adalah interface — implementasi konkret
   bisa diganti/diperbarui tanpa menyentuh UI/player, dan repo ini
   hanya menyediakan stub-nya. Jangan meng-hardcode URL stream.
5. **Keamanan & integritas file.** Selalu verifikasi SHA-1 file dari
   Modrinth sebelum dipakai (`files[].hashes.sha1`), unduh via
   streaming ke file temp lalu rename atomik, jangan pernah
   `readBytes()` seluruh JAR mod ke RAM.
6. **Lisensi.** Minecraft adalah milik Mojang/Microsoft; launcher
   pihak ketiga tidak boleh mendistribusikan aset/game-nya. Axel
   mengunduh dari sumber resmi (Mojang launcher CDN / Modrinth)
   atas aksi pengguna.
7. **Native C++/Rust via JNI** hanya untuk hashing/ekstraksi arsip
   besar bila profiling menunjukkan perlu — Kotlin murni dengan
   streaming I/O biasanya sudah cukup dan jauh lebih mudah dirawat.

## Cara menjalankan (Android Studio)

1. Buka folder ini di Android Studio (Hedgehog ke atas), Gradle sync.
2. Pilih device/emulator API 26+ (disarankan 30+), tekan Run `app`.
3. Kode inti di atas terkompilasi mandiri; fitur launch Minecraft
   nyata & resolver YouTube adalah titik ekstensi yang ditandai
   jelas di `RuntimeManager`/`MusicStreamResolver` (stub).


## 0.9.5 — Multi-instance
- Menu/tab Minecraft dihapus; sidebar navigasi kini bisa di-scroll vertikal.
- Unduhan versi Mojang (piston-meta v2) pindah ke wizard pembuatan instance (InstanceWizard): pilih versi (cari + filter release/snapshot/old_beta/old_alpha) -> loader kompatibel dari metadata resmi (Fabric/Quilt/Forge/NeoForge via ModLoaderClient) -> nama/RAM/resolusi -> unduh client+assets+libraries terverifikasi SHA-1 dengan resume HTTP Range.
- Tiap instance terisolasi: game/{mods,config,resourcepacks,shaderpacks,saves,screenshots}, loader-profile.json; kelola lewat MANAGE (RAM/Java/resolusi/argumen JVM, Duplicate/Export/Backup/Repair, hapus dengan backup dulu). Launch memakai profil loader + jar mods per-instance.
- Belum dikompilasi/diuji di perangkat pada sesi ini — verifikasi lewat CI GitHub Actions.

## 0.9.24 — Tanpa AOE, UI baru, pemutar musik lokal & Setting
- **Sistem AOE dihapus total**: `core/optimal/*`, `feature/dashboard/*`, `OptimizationEngine` di `AxelApplication`, tombol "Optimalkan (AOE)", thermal/performance monitor, dan log `aoe-optimization.log` sudah tidak ada. `LaunchProfile` kini hanya memvalidasi heap lewat `MemoryGuard` + argumen JVM dasar.
- **Sidebar baru**: Instance, Music, Kontrol, About di paling bawah. Tab Mainkan & Dashboard hilang; Setting pindah ke ikon gear kanan atas. Kata-kata/kutipan dihapus.
- **Panel Mainkan** dibuka dari tombol PLAY instance atau setelah wizard selesai; game baru terbuka setelah status playable (runtime bawaan JRE17/JRE21 + bridge Pojav dipasang otomatis).
- **Setting** berisi Akun/Background, Resolusi Game (preset + lebar/tinggi kustom), Batas FPS (ditulis ke `maxFps` options.txt saat game dimulai), Renderer Grafis (OpenGL ES 3, OpenGL ES 2, Vulkan/Zink eksperimental), dan Kustomisasi Kontrol Sentuh.
- **Kontrol sentuh**: geser tombol di pratinjau untuk memindahkan posisi, tambah/hapus tombol (termasuk CHAT/DROP/F5/ESC), tema/ukuran/transparansi; semua tersimpan di prefs `axel_touch` (ControlPrefs).
- **Music player nyata** (Media3 ExoPlayer): pilih file audio lokal dari perangkat (SAF), playlist + volume tersimpan di prefs `axel_music`, kontrol play/pause/next/prev/seek/volume; musik tetap jalan saat pindah tab.
- **PlayerSkin**: diperbaiki agar menghadap depan dan muat dalam kartu; arah geser diputar (kanan = putar kanan, bawah = menunduk).
- Catatan jujur: perubahan ini hanya lolos cek statis (keseimbangan kurung/string, grep simbol); kompilasi lewat GitHub Actions dan pengujian di HP tetap diperlukan.

## 0.9.26 — Avatar skin akun 3D, tombol Setting responsif, wizard lebih ringkas
- Avatar beranda memakai model 3D basic bertekstur skin Minecraft 64x64. Skin diambil dari skin publik akun bernama player (lookup Mojang, cache 24 jam); bila belum login, nama default Steve, atau lookup gagal → skin Steve bawaan (`assets/skins/steve.png`).
- Tombol gear Setting di kanan atas punya area sentuh 48dp dan respons langsung tanpa delay ripple.
- Popup buat instance tidak lagi meminta RAM & resolusi: RAM dipilih otomatis dari kapasitas perangkat, resolusi/FPS/renderer diatur di Setting.

## 0.9.27 — Perbaikan natives-linux & persiapan runtime otomatis
- Unduhan libraries Mojang kini mengenali library ber-classifier (`natives-linux`) format version.json modern, jadi status “natives linux” ✓ untuk MC 1.20+.
- Panel Mainkan otomatis melengkapi file Mojang yang hilang (client/assets/libraries/natives) dan memasang runtime bawaan walau dibuka manual; tombol “🔧 Perbaiki file otomatis” tersedia bila file belum lengkap.
- Fix kompilasi `AccountSkinLoader`.

## 0.9.28 — Fix import MojangClient di panel Mainkan
- Menambahkan import `MojangClient` yang hilang di `GameLaunchPanel.kt` (penyebab gagal kompilasi CI 0.9.27). Audit statis internal: import, tanda tangan fungsi, simbol JNI, dan keseimbangan kurung semua diverifikasi.
