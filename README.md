# STREAMHUB Android

Aplikasi Android native (Kotlin + Jetpack Compose) untuk menjelajah, memutar, dan mengunduh media dengan antarmuka flat dark yang ringan untuk perangkat low-end hingga high-end.

## Implementasi saat ini
- Beranda ala YouTube: feed rekomendasi video dari kategori kurasi dan pencarian berdasarkan judul, dengan kartu thumbnail, judul, channel, jumlah tayangan, dan durasi.
- Daftar video diambil dari halaman hasil pencarian publik YouTube (`m.youtube.com`) tanpa login atau API key, lalu URL stream diambil lewat extractor pihak ketiga (NewPipeExtractor v0.27.1) dan diputar dengan Media3 ExoPlayer tanpa iklan.
- Kategori cepat: Rekomendasi, Musik, Gaming, Berita, Film, Teknologi, Olahraga, Komedi, dan Edukasi. Tab Explore menampilkan pintasan kategori.
- UI flat dark AMOLED: warna solid, tanpa shadow atau gradient berat, thumbnail 320px dimuat bertahap dengan cache memori.
- Aset aplikasi lengkap: ikon adaptive (termasuk ikon monokrom Android 13+), splash screen gelap, logo di Beranda/Settings, dan placeholder thumbnail flat.
- Pemilih dokumen Android untuk membuka file audio/video lokal.
- Playback file lokal dan URL media langsung menggunakan AndroidX Media3 ExoPlayer.
- Download URL HTTPS langsung menggunakan Android DownloadManager. Hanya gunakan URL media yang kamu miliki atau yang secara eksplisit mengizinkan pengunduhan.
- Tidak melakukan bypass DRM. Pemutaran YouTube memakai extractor pihak ketiga: tidak resmi, dapat melanggar ketentuan YouTube, tidak cocok untuk Play Store, dan rawan rusak bila YouTube berubah.

## Build APK
1. Install Android Studio terbaru dengan Android SDK Platform 35 dan JDK 17.
2. Buka folder `STREAMHUB` di Android Studio.
3. Tunggu Gradle Sync selesai (perlu internet untuk mengunduh dependency).
4. Pilih Build > Build Bundle(s) / APK(s) > Build APK(s).
5. APK debug biasanya berada di `app/build/outputs/apk/debug/app-debug.apk`.
6. Untuk APK release bertanda tangan, jalankan workflow CI lewat tag `v*` (memakai secret repositori). Build lokal membutuhkan `keystore.properties` dan berkas keystore yang tidak boleh di-commit.

## Catatan penting
- `minSdk = 29` (Android 10).
- `targetSdk = 35`.
- Project ini adalah fondasi MVP yang dapat dibangun dan dikembangkan, bukan aplikasi produksi final.
- Download manager saat ini memakai unduhan langsung satu file; belum ada daftar antrean/progress dalam UI, resume khusus, konversi format, katalog API pihak ketiga, atau sinkronisasi library otomatis.
- Playback background penuh memerlukan implementasi MediaSessionService dan notifikasi media; belum termasuk dalam starter ini.
- Untuk YouTube, pemutaran memakai extractor pihak ketiga tanpa iklan. Gunakan sesuai ketentuan yang berlaku di wilayahmu.
- Pemutaran YouTube memakai NewPipeExtractor + Media3 ExoPlayer. Tombol "Buka di YouTube" tersedia sebagai fallback. Video dengan pembatasan (umur, wilayah, berbayar, pribadi) dapat gagal diputar.
- Feed, pencarian, dan stream YouTube bergantung pada struktur dan API publik YouTube; jika YouTube mengubahnya, feed atau pemutaran dapat gagal sampai parser/extractor diperbarui.

## Rilis 0.0.1

- Rilis beta pertama STREAMHUB: dashboard AMOLED dengan navigasi Home, Explore, Downloads, Library, dan Settings.
- Pemutar audio/video lokal dan tautan HTTPS langsung dengan AndroidX Media3 ExoPlayer, serta YouTube melalui pemutar embed resmi.
- Unduhan tautan media HTTPS yang diizinkan melalui Download Manager Android.
- Versi aplikasi di layar Settings kini mengikuti versi build.
