# STREAMHUB Android

Aplikasi Android native (Kotlin + Jetpack Compose) untuk menjelajah, memutar, dan mengunduh media dengan antarmuka flat dark yang ringan untuk perangkat low-end hingga high-end.

## Implementasi saat ini
- Beranda ala YouTube: feed rekomendasi video dari kategori kurasi dan pencarian berdasarkan judul, dengan kartu thumbnail, judul, channel, jumlah tayangan, dan durasi.
- Daftar video diambil dari halaman hasil pencarian publik YouTube (`m.youtube.com`) tanpa login atau API key, lalu diputar melalui halaman embed resmi `youtube-nocookie.com` di WebView. Iklan dan pembatasan YouTube tetap berlaku.
- Kategori cepat: Rekomendasi, Musik, Gaming, Berita, Film, Teknologi, Olahraga, Komedi, dan Edukasi. Tab Explore menampilkan pintasan kategori.
- UI flat dark AMOLED: warna solid, tanpa shadow atau gradient berat, thumbnail 320px dimuat bertahap dengan cache memori.
- Aset aplikasi lengkap: ikon adaptive (termasuk ikon monokrom Android 13+), splash screen gelap, logo di Beranda/Settings, dan placeholder thumbnail flat.
- Pemilih dokumen Android untuk membuka file audio/video lokal.
- Playback file lokal dan URL media langsung menggunakan AndroidX Media3 ExoPlayer.
- Download URL HTTPS langsung menggunakan Android DownloadManager. Hanya gunakan URL media yang kamu miliki atau yang secara eksplisit mengizinkan pengunduhan.
- Tidak melakukan ad-blocking YouTube, bypass DRM, ekstraksi stream tersembunyi, atau pengambilan konten tanpa izin.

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
- Untuk YouTube, gunakan pemutar embed resmi dan patuhi ketentuan YouTube. Tidak ada fitur menghapus iklan.
- Pemutar embed diminta dengan header HTTP `Referer: https://com.streamhub.app/` (domain sesuai applicationId) agar WebView mengirim identitas klien sesuai ketentuan YouTube dan tidak terkena error 153. Tersedia juga tombol "Buka di YouTube" sebagai fallback.
- Feed dan pencarian YouTube bergantung pada struktur halaman publik YouTube; jika YouTube mengubah strukturnya, feed dapat gagal dimuat sampai parser diperbarui.

## Rilis 0.0.1

- Rilis beta pertama STREAMHUB: dashboard AMOLED dengan navigasi Home, Explore, Downloads, Library, dan Settings.
- Pemutar audio/video lokal dan tautan HTTPS langsung dengan AndroidX Media3 ExoPlayer, serta YouTube melalui pemutar embed resmi.
- Unduhan tautan media HTTPS yang diizinkan melalui Download Manager Android.
- Versi aplikasi di layar Settings kini mengikuti versi build.
