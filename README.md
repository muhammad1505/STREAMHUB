# STREAMHUB Android

Starter project Android native (Kotlin + Jetpack Compose) untuk Android 10+.

## Implementasi saat ini
- Dashboard Dark AMOLED dan navigasi Home / Explore / Downloads / Library / Settings.
- Pemilih dokumen Android untuk membuka file audio/video lokal.
- Playback file lokal dan URL media yang kompatibel menggunakan AndroidX Media3 ExoPlayer.
- YouTube melalui halaman embed resmi `youtube-nocookie.com` di WebView. Iklan dan pembatasan YouTube tetap berlaku.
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

## Rilis 0.0.1

- Rilis beta pertama STREAMHUB: dashboard AMOLED dengan navigasi Home, Explore, Downloads, Library, dan Settings.
- Pemutar audio/video lokal dan tautan HTTPS langsung dengan AndroidX Media3 ExoPlayer, serta YouTube melalui pemutar embed resmi.
- Unduhan tautan media HTTPS yang diizinkan melalui Download Manager Android.
- Versi aplikasi di layar Settings kini mengikuti versi build.
