# STREAMHUB Android

Aplikasi Android native (Kotlin + Jetpack Compose) untuk menjelajah, memutar, dan mengunduh media dengan antarmuka flat dark yang ringan untuk perangkat low-end hingga high-end.

## Implementasi saat ini
- Beranda ala YouTube: bagian "Rekomendasi video harian" mencampur video dari beberapa topik (hiburan, teknologi, olahraga, film, komedi) dengan durasi normal. Rak "Mix playlist" dan "Album" tampil di bagian atas Beranda. Pencarian menampilkan rak "Playlist" lalu daftar "Video" sesuai judul. Kartu video menampilkan avatar channel asli (atau inisial bila avatar tidak tersedia).
- Daftar video dan playlist diambil lewat pencarian publik NewPipeExtractor v0.27.1 tanpa login atau API key, lalu URL stream diambil lewat extractor yang sama dan diputar dengan Media3 ExoPlayer tanpa iklan.
- Kategori cepat: Rekomendasi, Musik, Gaming, Berita, Film, Teknologi, Olahraga, Komedi, dan Edukasi. Tab Explore menampilkan pintasan kategori.
- UI flat dark AMOLED: warna solid, tanpa shadow atau gradient berat, thumbnail 320px dimuat bertahap dengan cache memori.
- Aset aplikasi lengkap: ikon adaptive (termasuk ikon monokrom Android 13+), splash screen gelap, logo di Beranda/Settings, dan placeholder thumbnail flat.
- Pemilih dokumen Android untuk membuka file audio/video lokal.
- Playback file lokal dan URL media langsung menggunakan AndroidX Media3 ExoPlayer.
- Detail video YouTube: judul, channel, jumlah suka, deskripsi video yang bisa dibuka-tutup, lalu komentar dengan avatar asli (atau inisial berwarna) dan tombol muat lebih banyak. Ikon gear di pojok kanan atas pemutar membuka menu: Kualitas video, Kecepatan pemutaran (0,25x-2x), Teks (CC) bila tersedia, Layar penuh, Kunci layar, Timer tidur (5-60 menit), dan Ulang video. Tombol layar penuh juga tersedia langsung di pojok kanan atas video; layar penuh memutar video dalam orientasi mendatar dan menyembunyikan bilah sistem. Teks (CC) diambil terpisah dan ditampilkan sebagai teks di atas video, sehingga kegagalan memuat teks tidak menghentikan video. Ikon gear bawaan ExoPlayer di pojok kanan bawah disembunyikan agar tidak ganda. Tombol unduh membuka tiga kelompok pilihan yang hanya berisi format milik video tersebut: Video + audio (MP4 H.264, WebM VP9 sampai 4K bila tersedia), Audio (M4A dan WebM Opus per bitrate), serta Video saja tanpa suara (H.264, VP9, AV1). Kualitas cepat di Settings adalah batas atas; bila video tidak menyediakannya, dipakai kualitas terdekat yang ada. Jumlah dislike disembunyikan oleh YouTube sehingga ditampilkan sebagai keterangan.
- Halaman playlist menampilkan tombol aksi "Putar semua", "Acak", dan "Unduh". Video diputar berurutan dari daftar; mengetuk satu video memulai urutan dari video tersebut.
- Unduh video YouTube lewat tombol ikon unduh di pojok kanan atas pemutar atau ikon unduh cepat di kartu Beranda. Mesin unduhan utama memakai yt-dlp versi 2026.10.21 yang dipaketkan sebagai aset aplikasi (checksum SHA-256 diverifikasi saat pemasangan dan oleh CI, menggantikan yt-dlp lama bawaan `youtubedl-android`) dengan runtime Python bawaan library; bila yt-dlp gagal disiapkan atau gagal mengunduh, aplikasi kembali memakai pengunduh stream NewPipeExtractor. Tab Downloads dan halaman playlist juga menerima unduhan playlist YouTube secara berurutan ke folder Downloads/STREAMHUB dengan progres di layar.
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
- Video dan audio terpisah digabung di perangkat tanpa FFmpeg; konversi ke MP3 belum tersedia. Unduhan YouTube menampilkan progres teks; unduhan tautan langsung lewat DownloadManager belum punya antrean/progress di UI, resume khusus, konversi format, katalog API pihak ketiga, atau sinkronisasi library otomatis.
- Playback background penuh memerlukan implementasi MediaSessionService dan notifikasi media; belum termasuk dalam starter ini.
- Untuk YouTube, pemutaran memakai extractor pihak ketiga tanpa iklan. Gunakan sesuai ketentuan yang berlaku di wilayahmu.
- Pemutaran YouTube memakai NewPipeExtractor + Media3 ExoPlayer. Video made-for-kids (misalnya lagu anak) diputar lewat fallback client IOS_PRODUCER tanpa login; client ini tidak memberi teks/CC dan hanya H.264/AAC sampai 1080p. Video dengan pembatasan lain (umur, wilayah, berbayar, pribadi) dapat tetap gagal diputar. Unduhan YouTube memakai yt-dlp 2026.10.21 (aset `app/src/main/assets/yt-dlp` dengan manifest `engine.json`) sebagai mesin utama dengan fallback ke pengunduh stream NewPipeExtractor. Integrasi yt-dlp membawa runtime Python untuk ABI `arm64-v8a` dan `armeabi-v7a` sehingga ukuran APK naik signifikan. FFmpeg tidak dipasang agar ukuran tidak membengkak lebih jauh: Video + audio memakai stream muxed atau digabung dengan MediaMuxer Android, sedangkan Video saja dan Audio saja disimpan sebagai file terpisah berformat asli (MP4, WebM, M4A). Unduhan playlist mengikuti Kualitas cepat untuk tiap video; bila penggabungan gagal, dipakai stream gabungan bawaan.
- Feed, pencarian, dan stream YouTube bergantung pada struktur dan API publik YouTube; jika YouTube mengubahnya, feed atau pemutaran dapat gagal sampai parser/extractor diperbarui.

## Rilis 0.0.1

- Rilis beta pertama STREAMHUB: dashboard AMOLED dengan navigasi Home, Explore, Downloads, Library, dan Settings.
- Pemutar audio/video lokal dan tautan HTTPS langsung dengan AndroidX Media3 ExoPlayer, serta YouTube melalui pemutar embed resmi.
- Unduhan tautan media HTTPS yang diizinkan melalui Download Manager Android.
- Versi aplikasi di layar Settings kini mengikuti versi build.
