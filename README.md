# AdaptiveMemGuard (Shizuku • GitHub Actions Ready)

Aplikasi Android **Kotlin + Jetpack Compose + Shizuku** (non-root) yang secara otomatis membaca kondisi memori sistem dan memilih mode **AMAN**, **SEIMBANG**, atau **AGRESIF**.

## Cara Build APK Otomatis di GitHub (Tanpa Android Studio)
1. Buat repositori baru di GitHub (misalnya `AdaptiveMemGuard`).
2. Ekstrak seluruh isi folder ini ke repositori tersebut, lalu push ke branch `main`:
   ```bash
   git init
   git add .
   git commit -m "Initial commit AdaptiveMemGuard Shizuku"
   git branch -M main
   git remote add origin https://github.com/<username>/AdaptiveMemGuard.git
   git push -u origin main
   ```
3. Buka tab **Actions** di repositori GitHub → workflow **Build Android APK** akan berjalan otomatis.
4. Setelah centang hijau, buka hasil run tersebut → bagian **Artifacts** → unduh **`AdaptiveMemGuard-debug-apk`**.
5. Ekstrak zip tersebut untuk mendapatkan `app-debug.apk` lalu pasang di HP!

## Fitur Utama
- **Mode Otomatis Berbasis Telemetri Sistem**: membaca `/proc/meminfo` (`MemTotal`, `MemAvailable`, `SwapTotal`/`SwapFree` untuk zRAM) dan `/proc/pressure/memory` (PSI).
  - **AMAN**: RAM sisa ≥ 35% & zRAM < 65% → *idle trim* ringan (`UI_HIDDEN`).
  - **SEIMBANG**: RAM sisa 20–35% atau zRAM 65–82% → *standby bucket* `rare` + `am send-trim-memory BACKGROUND`.
  - **AGRESIF**: RAM sisa < 20% atau zRAM ≥ 82% → *standby bucket* `restricted` + `am send-trim-memory COMPLETE` (mendorong ART garbage collection).
- **Daftar Whitelist Langsung di UI**: sakelar per aplikasi untuk melindungi aplikasi penting agar tidak dibatasi.
- **Force-Stop Darurat Opsional**: hanya berjalan jika diaktifkan manual dan RAM sisa kritis `< 12%`.
