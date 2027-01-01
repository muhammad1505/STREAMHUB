<div align="center">

<img src="docs/logo.svg" width="96" height="96" alt="Logo STREAMHUB">

# STREAMHUB

**Jelajah, putar, dan unduh media di Android.**<br>
Native Kotlin, tanpa login, antarmuka flat yang ringan.

[![CI](https://github.com/muhammad1505/STREAMHUB/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/muhammad1505/STREAMHUB/actions/workflows/build.yml)
[![Rilis](https://img.shields.io/github/v/release/muhammad1505/STREAMHUB?include_prereleases&label=rilis&color=FF3341)](https://github.com/muhammad1505/STREAMHUB/releases)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![Kotlin 2.0](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)

[Fitur](#fitur) · [Format unduhan](#format-unduhan) · [Instalasi](#instalasi) · [Build](#build-dari-sumber) · [Batasan](#batasan)

</div>

## Fitur

| Area | Kemampuan |
|---|---|
| **Beranda** | Rekomendasi harian, 9 kategori, pencarian video dan playlist, rak Mix playlist dan Album |
| **Pemutar** | Kualitas hingga 1080p, kecepatan 0,25×–2×, teks (CC), layar penuh, kunci layar, timer tidur, ulang video |
| **Detail & playlist** | Deskripsi, jumlah suka, komentar; putar semua, acak, atau unduh playlist |
| **Unduhan** | Video dan playlist YouTube atau tautan HTTPS langsung; 1–5 unduhan YouTube paralel dengan progres dan notifikasi |
| **Library** | Hasil unduhan dengan filter video/audio, bagikan, hapus, dan buka file lokal |
| **Pengaturan** | Tema Gelap/AMOLED/Terang, kualitas cepat, hanya Wi-Fi, nama folder, hapus riwayat pencarian |

## Format unduhan

Daftar pilihan hanya berisi format dan resolusi yang disediakan video tersebut.

| Jenis | Format | Kualitas |
|---|---|---|
| **Video + audio** | MP4 (H.264 + AAC), WebM (VP9 + Opus) | 144p sampai 4K atau lebih |
| **Audio** | M4A (AAC), WebM (Opus) | Per bitrate yang tersedia |
| **Video saja** | MP4 (H.264, AV1), WebM (VP9) | 144p sampai 4K atau lebih |

- Video dan audio terpisah digabung di perangkat tanpa FFmpeg. MP4 AV1 + AAC hanya ditawarkan bila tidak ada format lain di resolusi itu (Android 14+).
- **Kualitas cepat** (tautan dan playlist) adalah batas atas; bila tidak tersedia, dipakai kualitas terdekat. *Otomatis* memilih yang terbaik hingga 1080p.
- File tersimpan di `Download/STREAMHUB/` (nama folder bisa diubah).

## Instalasi

Butuh Android 10 atau lebih baru (`arm64-v8a` atau `armeabi-v7a`).

1. Unduh `streamhub-v<versi>.apk` dan `SHA256SUMS` dari [Releases](https://github.com/muhammad1505/STREAMHUB/releases).
2. Verifikasi berkas: `sha256sum -c SHA256SUMS`
3. Buka APK, lalu izinkan pemasangan dari sumber tersebut.

> Versi `0.x` berstatus beta. README ini mengikuti kode di `main`, sehingga APK rilis terakhir bisa belum memuat semua fitur.

## Build dari sumber

Butuh JDK 17 dan Android SDK Platform 35 (atau Android Studio terbaru).

```bash
git clone https://github.com/muhammad1505/STREAMHUB.git
cd STREAMHUB
./gradlew testDebugUnitTest   # unit test
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

**Rilis bertanda tangan** dibuat CI saat tag `v*` didorong, memakai secret `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, dan `KEY_PASSWORD`. Tag harus sama dengan `versionName` dan heading `## Rilis <versi>` di file ini. Untuk build lokal, siapkan `keystore.properties` (jangan di-commit).

## Teknologi

| Komponen | Peran | Lisensi |
|---|---|---|
| Jetpack Compose (BOM 2024.12.01) | Antarmuka | Apache-2.0 |
| AndroidX Media3 1.5.1 | Pemutar | Apache-2.0 |
| [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) 0.27.1 | Feed, pencarian, stream, unduhan cadangan | GPL-3.0 |
| [yt-dlp](https://github.com/yt-dlp/yt-dlp) 2026.10.21 | Mesin unduhan utama, diverifikasi SHA-256 | Unlicense |
| [youtubedl-android](https://github.com/yausername/youtubedl-android) 0.18.1 | Runtime Python untuk yt-dlp | GPL-3.0 |

<details>
<summary><b>Peta kode</b> (<code>app/src/main/java/com/streamhub/app</code>)</summary>

| File | Isi |
|---|---|
| `MainActivity.kt` | Navigasi, Beranda, pemutar, lembar unduhan |
| `Screens.kt`, `Settings.kt` | Downloads, Library, dan pengaturan |
| `YouTubeHome.kt`, `YouTubeComments.kt` | Feed, pencarian, komentar, playlist |
| `YouTubePlayback.kt`, `YouTubePlayer.kt`, `YouTubeFallback.kt` | Resolusi stream dan sumber pemutaran |
| `YouTubeDownload.kt`, `Downloads.kt`, `YouTubeQueueMux.kt` | Format, antrean unduhan, penggabung, antrean pemutar |

</details>

## Batasan

- Akses YouTube bersifat **tidak resmi**: dapat melanggar ketentuan YouTube, tidak cocok untuk Play Store, dan bisa rusak bila YouTube berubah.
- Video berbatas umur atau wilayah, berbayar, dan pribadi dapat gagal. Video anak memakai jalur cadangan (tanpa CC, maksimal 1080p).
- Belum ada pemutaran latar belakang dan konversi MP3. Unduhan tautan langsung ditangani DownloadManager Android.
- Tidak melakukan bypass DRM. Unduh hanya media milikmu atau yang diizinkan.

**Privasi:** tanpa akun, API key, maupun SDK iklan/analitik. Enam pencarian terakhir disimpan di perangkat untuk rekomendasi dan bisa dihapus di Settings.

---

## Rilis 0.0.1

- Rilis beta pertama STREAMHUB: dashboard AMOLED dengan navigasi Home, Explore, Downloads, Library, dan Settings.
- Pemutar audio/video lokal dan tautan HTTPS langsung dengan AndroidX Media3 ExoPlayer, serta YouTube melalui pemutar embed resmi.
- Unduhan tautan media HTTPS yang diizinkan melalui Download Manager Android.
- Versi aplikasi di layar Settings kini mengikuti versi build.
