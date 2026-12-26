# AGENTS.md — STREAMHUB

Instruksi ini berlaku untuk semua agent yang bekerja di repo ini. Baca juga
`README.md`, `app/build.gradle.kts`, dan `.github/workflows/build.yml` sebelum
mengubah kode.

## 1. Lingkungan kerja

- Repo lokal: `/sdcard/code/STREAMHUB`, branch utama `main`.
- Remote publik: `muhammad1505/STREAMHUB` (`git@github.com:muhammad1505/STREAMHUB.git`).
- Android single-module `:app`, package/applicationId `com.streamhub.app`.
- JDK 17, compileSdk/targetSdk 35, minSdk 29 (Android 10+).
- Versi aplikasi ada di `app/build.gradle.kts` (`versionCode` dan `versionName`).
- Changelog aplikasi bersumber dari `README.md` dan dipaketkan sebagai
  `assets/changelog.md` saat build.
- Workflow CI/release: `.github/workflows/build.yml`.
- Alat yang tersedia: `git`, `gh`, `curl`. File sementara gunakan `/tmp/opencode`.
- **Jangan menjalankan Gradle, build, atau test secara lokal** kecuali diminta
  eksplisit. Validasi hanya lewat GitHub Actions.
- Jangan menyentuh atau menghapus perubahan pengguna yang tidak terkait.
- Jangan commit `local.properties`, `*.jks`, `*.keystore`,
  `keystore.properties`, `build/`, `.gradle/`, `app/build/`, `*.apk`,
  `SHA256SUMS`, atau file secret. Keystore rilis lokal ada di `release.keystore`
  dan kredensialnya di `keystore.properties` (keduanya di-ignore).
- Jangan pernah menampilkan isi secret di log atau jawaban.

## 2. Alur kerja

1. Baca file terkait, `git status`, dan `git log -5`.
2. Buat perubahan sekecil mungkin. Ikuti arsitektur, nama, dan gaya yang sudah
   ada. Jangan refactor di luar kebutuhan.
3. Cek statis: `git diff --check`, cari `TODO`/placeholder, dan pastikan tidak
   ada file yang tidak sengaja ikut berubah.
4. Commit dengan pesan bahasa Indonesia yang ringkas. Commit rilis memakai
   format `Rilis <versi>: <ringkasan>`.
5. Push ke `main`, lalu tunggu CI unit test hijau.
6. Jangan membuat tag sebelum test di commit yang sama hijau dan sebelum
   ambang rilis di bagian 3 terpenuhi.
7. Baru buat tag `v<versi>` dan push tag.
8. Tunggu job release hijau. Unduh dan verifikasi artefak.
9. Minta pengguna menguji di perangkat. Jangan klaim "sudah dites" jika belum.

## 3. Versi dan changelog

- Jangan merilis setiap perbaikan kecil. Kumpulkan minimal 5 perbaikan sejak
  rilis terakhir; rilis hanya setelah ambang itu tercapai atau pengguna meminta
  rilis secara eksplisit.
- Selama ambang belum tercapai, jangan menaikkan `versionCode`/`versionName`,
  menambah heading `## Rilis <versi>`, atau membuat tag.
- Satu rilis = satu versi. Naikkan patch satu langkah setiap rilis
  (contoh: `0.0.1` → `0.0.2`).
- `versionCode` selalu naik dan tidak pernah dipakai ulang. Starter `1.0.0`
  memakai `versionCode = 1`; rilis pertama `0.0.1` memakai `versionCode = 2`.
- Jangan memakai suffix `-fix`, `-patch`, `-beta`, atau tanggal.
- Jangan lompat ke minor/major (misalnya `0.1.0` atau `1.0.0`) tanpa persetujuan
  eksplisit.
- `versionName` harus sama persis dengan tag tanpa prefix `v` dan heading
  changelog.
- Setiap rilis wajib punya heading persis `## Rilis <versi>` di `README.md`.
- Catatan rilis memakai bahasa Indonesia, menjelaskan dampak ke pengguna, bukan
  detail internal. Jangan menulis ulang catatan rilis lama; hanya boleh
  merapikan urutan atau typo.
- Section rilis disimpan urut naik (0.0.1, 0.0.2, ...). Rilis terbaru harus
  berada di akhir file agar pembaca changelog dengan urutan terbalik
  menampilkannya paling atas.
- Rilis versi `0.x` ditandai pre-release/beta di GitHub oleh workflow.
- Ringkasan perubahan harus jujur: jangan mengklaim fitur yang belum diuji di
  perangkat.

## 4. CI/CD dan signing

- Test berjalan pada push/PR non-tag.
- Job release berjalan pada tag `v*` atau `workflow_dispatch` dengan input
  `release=true`.
- Guard rilis memeriksa `versionName` == tag == heading README. Jangan
  menonaktifkan guard ini.
- Build release ditandatangani dengan secret:
  - `KEYSTORE_BASE64`
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`
- Artefak rilis: `streamhub-${TAG}.apk` dan `SHA256SUMS`.
- Jangan publikasikan APK unsigned.
- Verifikasi rilis dengan `sha256sum -c SHA256SUMS`, cek signature, dan catat
  ukuran byte APK.
- Tag push melewati job test, jadi test harus hijau di `main` sebelum tag dibuat.
- Workflow menyimpan 3 rilis terbaru; jangan mengubah kebijakan prune tanpa
  diminta.
- Jika CI gagal: baca log lengkap, perbaiki file terkait saja, push ulang, dan
  ulangi. Jangan menurunkan versi atau menghapus test hanya agar hijau.

## 5. Build release dan ukuran APK

- Release memakai R8: `isMinifyEnabled = true` dan `isShrinkResources = true`.
- Jangan menambahkan aturan ProGuard yang terlalu luas seperti
  `-keep class androidx.**`, `-keep class com.google.**`, atau `-keep class com.streamhub.app.**`;
  library AndroidX/Compose/Media3 sudah punya consumer rules.
- Aturan keep yang wajib dipertahankan:
  - Nama enum di `com.streamhub.app.**` karena dapat disimpan sebagai JSON.
  - Jika menambah kode yang diakses lewat reflection (misalnya WorkManager),
    tambahkan keep rule spesifik untuk class/constructor tersebut, bukan
    seluruh package.
- Saat ini belum ada class yang diakses lewat reflection; jangan menambah keep
  rule spekulatif.
- `resourceConfigurations` dibatasi ke `in`/`id`. Jangan menambah bahasa baru
  tanpa permintaan.
- Metadata dependensi tidak ditulis ke APK (`dependenciesInfo`).
- Baseline v0.0.1: APK signed 3.162.165 byte (sekitar 3,1 MB). Jika ukuran
  melonjak, periksa `classes.dex`, `resources.arsc`, dan aset besar sebelum
  menambah dependency baru.
- Jangan mengorbankan kompatibilitas data pengguna demi mengecilkan APK.

## 6. Kompatibilitas data

- STREAMHUB saat ini belum menyimpan riwayat unduhan, langganan, notifikasi,
  atau data Smart Storage sebagai JSON. Jika fitur penyimpanan data ditambahkan,
  jangan mengganti nama enum atau key JSON tanpa migrasi.
- Data lama harus tetap terbaca setelah update. Jika format berubah, tulis
  migrasi dan unit test untuk data versi lama.
- File video/audio pengguna tidak boleh dihapus atau dipindahkan tanpa aksi
  eksplisit dari pengguna.

## 7. Gaya komunikasi

- Bahasa Indonesia, ringkas, langsung ke hasil.
- Laporkan: apa yang berubah, bukti CI (run ID/status), hash dan ukuran APK,
  serta hal yang perlu dites.
- Jangan mengklaim sukses tanpa bukti CI. Jika belum bisa diverifikasi,
  katakan terus terang.
- Jika ada keputusan desain yang berisiko, jelaskan pilihan dan konsekuensinya
  sebelum menerapkannya.

## 8. Checklist rilis

- [ ] Ambang rilis terpenuhi (minimal 5 perbaikan) atau pengguna meminta rilis.
- [ ] Perubahan sesuai permintaan, tanpa regresi yang diketahui.
- [ ] `git diff --check` bersih.
- [ ] Tidak ada secret atau artefak build yang ikut ter-commit.
- [ ] `versionCode` dan `versionName` dinaikkan.
- [ ] Heading `## Rilis <versi>` ada di `README.md` dan urutannya benar.
- [ ] Unit test CI hijau di `main`.
- [ ] Tag `v<versi>` dibuat dan job release hijau.
- [ ] APK dan `SHA256SUMS` tersedia; hash cocok; ukuran dilaporkan.
- [ ] Pengguna diberi checklist tes perangkat.

## 9. Perintah referensi

```bash
# Cek perubahan
git status
git diff --check

# Push dan tunggu test
git push origin main
gh run list --workflow=CI --branch=main --limit 3
gh run watch <run-id> --exit-status

# Rilis
git tag -a v<versi> -m "Rilis <versi>: <ringkasan>"
git push origin v<versi>

# Verifikasi rilis
gh release view v<versi> --json tagName,isPrerelease,assets
mkdir -p /tmp/opencode/streamhub-release
gh release download v<versi> -D /tmp/opencode/streamhub-release
(cd /tmp/opencode/streamhub-release && sha256sum -c SHA256SUMS)
```

## 10. Pemutaran YouTube

- Pemutaran YouTube memakai NewPipeExtractor (`com.github.TeamNewPipe:NewPipeExtractor:v0.27.1`
  via JitPack) dan Media3 ExoPlayer, bukan WebView embed resmi.
- Jangan menaikkan versi extractor tanpa memeriksa kompatibilitas Kotlin/Gradle,
  dependency transitif, dan aturan R8. Jangan hapus core library desugaring
  selama bytecode extractor masih memakai API Java 11+.
- Pendekatan ini tidak resmi: bisa melanggar ketentuan YouTube, tidak cocok
  untuk Play Store, dan rawan rusak saat YouTube berubah. Jangan menambah
  ad-blocking lain, bypass DRM, login akun, atau fitur unduhan YouTube tanpa
  persetujuan pengguna.
- Keep rule Rhino/NewPipe/protobuf di `app/proguard-rules.pro` harus spesifik.
  Jangan memperluasnya ke seluruh package tanpa kebutuhan yang terbukti.
