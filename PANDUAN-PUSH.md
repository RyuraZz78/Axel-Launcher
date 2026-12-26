# Panduan push Axel Launcher dari PC Anda sendiri (token tetap di PC Anda)

Tujuan: perubahan dari Freecode bisa langsung masuk ke repo
`RyuraZz78/Axel-Launcher` dari komputer Anda, tanpa upload manual
berulang — dan GitHub Actions tetap yang membangun APK-nya.

> JANGAN PERNAH membagikan token/password Anda ke chat, AI, atau siapa pun.
> Token hanya hidup di komputer Anda sendiri.

## Langkah 1 — Unduh & ekstrak source terbaru
1. Di chat Freecode, klik tombol download source → ekstrak ZIP-nya.
2. Buka folder hasil ekstrak di File Explorer/Terminal.

## Langkah 2 — Hubungkan folder ke repo (sekali saja)
Di folder hasil ekstrak, jalankan di Terminal/PowerShell:

```bash
git init
git branch -M main
git remote add origin https://github.com/RyuraZz78/Axel-Launcher.git
git add .
git commit -m "Axel Launcher v0.2.0 - AOE + background dinamis + fix crash instance"
git push -u origin main
```

Saat diminta username/password:
- Username: `RyuraZz78`
- Password: **tempel token** dari Langkah 3 (BUKAN password akun GitHub).

> Catatan: remote Anda saat ini kemungkinan memakai SSH. Bila SSH sudah
> jalan di PC Anda, pakai itu saja (`git@github.com:RyuraZz78/Axel-Launcher.git`)
> dan lewati token sama sekali — lebih aman.

## Langkah 3 — (Opsional, hanya bila pakai HTTPS) Buat token khusus-repo
1. Buka https://github.com/settings/tokens → **Generate new token (fine-grained)**
2. Repository access: **Only select repositories** → centang `Axel-Launcher`
3. Permissions → Contents: **Read and write**; Workflows: **Read and write**
4. Generate → **salin tokennya ke clipboard Anda saja** (jangan kirim ke siapa pun)
5. Tempel sebagai "password" saat `git push` pertama. Git Credential Manager
   biasanya menyimpannya agar push berikutnya tidak ditanya lagi.

## Langkah 4 — Workflow membangun APK otomatis
Setelah push berhasil, GitHub Actions (`.github/workflows/build-apk.yml`)
jalan sendiri dari commit tersebut:
- Actions → **Build Android APK** → tunggu hijau
- Artifact `axel-launcher-debug-apk` berisi APK debug siap install.

## Siklus berikutnya (perubahan dari Freecode)
1. Unduh ZIP terbaru dari Freecode lagi, ekstrak menimpa folder yang sama
   (folder `.git` jangan ditimpa/dihapus).
2. `git add . && git commit -m "pesan perubahan" && git push`
3. Actions build ulang otomatis. Selesai.

## Bila push ditolak
- `403`/`401`: token salah/kedaluwarsa atau izin Contents kurang — buat ulang fine-grained token sesuai Langkah 3.
- `non-fast-forward`: repo di GitHub lebih baru — jalankan `git pull --rebase origin main` dulu, lalu push lagi.
- `remote: Permission to ... denied`: pastikan URL remote menunjuk repo yang benar dan akun Anda pemiliknya.
