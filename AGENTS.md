# AGENTS.md — HOTSPOT MASTER

Instruksi ini berlaku untuk semua agent yang bekerja di repo ini. Baca juga
`README.md`, `app/build.gradle`, dan `.github/workflows/build.yml` sebelum
mengubah kode.

## 1. Lingkungan kerja

- Repo: `/sdcard/code/hotspot_master`, branch utama `main`.
- Android single-module `:app`, package `com.hotspotmaster.app`, Java murni
  tanpa AndroidX/Compose; UI programatik di `MainActivity.java`.
- JDK 17, compileSdk 35, minSdk/targetSdk 29 (Realme 3 / Android 10, non-root).
- Versi aplikasi ada di `app/build.gradle` (`versionCode` dan `versionName`).
- Changelog pengguna bersumber dari `README.md` (heading `## Rilis <versi>`).
- Workflow CI/release: `.github/workflows/build.yml` (job `Debug build` dan
  `Build signed release APK`).
- Alat yang tersedia: `git`, `gh`, `curl`. File sementara gunakan `/tmp/opencode`.
- **Jangan menjalankan Gradle, build, atau test secara lokal** kecuali diminta
  eksplisit. Validasi hanya lewat GitHub Actions.
- Jangan menyentuh atau menghapus perubahan pengguna yang tidak terkait.
- Jangan commit `local.properties`, `*.jks`, `*.keystore`,
  `keystore.properties`, `release.keystore`, `build/`, `.gradle/`,
  `app/build/`, atau file secret.
- Jangan pernah menampilkan isi secret di log atau jawaban.

## 2. Alur kerja

1. Baca file terkait, `git status`, dan `git log -5`.
2. Buat perubahan sekecil mungkin. Ikuti arsitektur, nama, dan gaya yang sudah
   ada. Jangan refactor di luar kebutuhan.
3. Cek statis: `git diff --check`, cari `TODO`/placeholder, dan pastikan tidak
   ada file yang tidak sengaja ikut berubah.
4. Commit dengan pesan bahasa Indonesia yang ringkas. Commit rilis memakai
   format `Rilis <versi>: <ringkasan>`.
5. Push ke `main`, lalu tunggu CI `Debug build` hijau.
6. Jangan membuat tag sebelum build di commit yang sama hijau dan sebelum
   ambang rilis di bagian 3 terpenuhi.
7. Baru buat tag `v<versi>` dan push tag.
8. Tunggu job release hijau. Unduh dan verifikasi artefak.
9. Minta pengguna menguji di perangkat. Jangan klaim "sudah dites" jika belum.

## 3. Versi dan changelog

- Jangan merilis setiap perbaikan kecil. Kumpulkan minimal 5 perbaikan sejak
  rilis terakhir; rilis hanya setelah ambang itu tercapai atau pengguna meminta
  rilis secara eksplisit.
- Selama ambang belum tercapai, jangan menaikkan `versionCode`/`versionName`,
  menambah heading `## Rilis <versi>` baru, atau membuat tag.
- Satu rilis = satu versi. `versionCode` selalu naik dan tidak pernah dipakai
  ulang.
- Rilis stabil menaikkan patch satu langkah. Rilis beta memakai suffix
  `-beta.N` (misalnya `0.0.1-beta.1`, `0.0.1-beta.2`) dan ditandai
  `--prerelease` di GitHub.
- Jangan memakai suffix `-fix`, `-patch`, atau tanggal.
- Jangan lompat ke minor/major tanpa persetujuan eksplisit.
- `versionName` harus sama persis dengan tag tanpa prefix `v` dan heading
  changelog.
- Setiap rilis wajib punya heading persis `## Rilis <versi>` di `README.md`.
- Catatan rilis memakai bahasa Indonesia, menjelaskan dampak ke pengguna, bukan
  detail internal. Jangan menulis ulang catatan rilis lama; hanya boleh
  merapikan urutan atau typo.
- Section rilis disimpan urut naik; rilis terbaru berada di akhir file.
- Ringkasan perubahan harus jujur: jangan mengklaim fitur yang belum diuji di
  perangkat.

## 4. CI/CD dan signing

- Build debug berjalan pada push/PR non-tag.
- Job release berjalan pada tag `v*` atau `workflow_dispatch` dengan input
  `release=true`.
- Guard rilis memeriksa `versionName` == tag == heading README. Jangan
  menonaktifkan guard ini.
- Build release ditandatangani dengan secret:
  - `KEYSTORE_BASE64`
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`
- Build lokal membaca `keystore.properties` (tidak di-commit); CI memakai env
  `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
- Artefak rilis: `hotspot-master-${TAG}.apk` dan `SHA256SUMS`.
- Jangan publikasikan APK unsigned. Job release wajib memverifikasi signature
  dengan `apksigner` sebelum membuat GitHub Release.
- Verifikasi rilis dengan `sha256sum -c SHA256SUMS`, cek signature, dan catat
  ukuran byte APK.
- Tag push melewati job debug, jadi build harus hijau di `main` sebelum tag
  dibuat.
- Workflow menyimpan 3 rilis terbaru; jangan mengubah kebijakan prune tanpa
  diminta.
- Jika CI gagal: baca log lengkap, perbaiki file terkait saja, push ulang, dan
  ulangi. Jangan menurunkan versi atau menghapus pengecekan hanya agar hijau.
- Keystore rilis disimpan di luar repo (`/sdcard/code/hotspot-master-signing`).
  Jangan menyalin atau menampilkan isinya di commit, log, atau jawaban.

## 5. Build release dan ukuran APK

- Release memakai R8: `minifyEnabled true` dan `shrinkResources true`.
- Jangan menambah aturan ProGuard yang terlalu luas. `com.google.zxing:core`
  adalah Java murni dan tidak butuh keep rule; untuk kode baru yang diakses
  lewat reflection, tambahkan keep rule spesifik.
- Otomasi hotspot memakai `AccessibilityService` publik untuk menekan sakelar
  dan membaca layar pengaturan hotspot sistem; jangan memakai hidden API,
  reflection, root, atau `startLocalOnlyHotspot()` (tanpa internet) untuk alur
  utama hotspot internet.
- Baseline v0.0.1-beta.1: APK signed 65.216 byte. Jika ukuran melonjak, periksa
  `classes.dex`, `resources.arsc`, dan aset besar sebelum menambah dependency
  baru.
- Jangan mengorbankan kompatibilitas data pengguna demi mengecilkan APK.

## 6. Kompatibilitas data

- Profil Wi-Fi, batas waktu/kuota, dan status pemantauan disimpan di
  SharedPreferences `hm`: key `ssid`, `pass`, `hours`, `quota`, `endAt`,
  `quotaBytes`, `usedBytes`, `lastTotal`, `lastBoot`, `warned80`, `quotaDone`.
  Jangan mengganti nama key tanpa migrasi; data lama harus tetap terbaca.
- Batas waktu/kuota memakai AlarmManager (`LimitReceiver`); jangan menghapus
  penjadwalan ulang saat boot/update.
- Aplikasi tidak boleh mengumpulkan data pengguna atau menambah analytics.

## 7. Batasan Android 10 yang wajib dijaga

- Aplikasi biasa tidak bisa menyalakan/mematikan tethering sistem lewat API
  langsung di Android 10 non-root. Jangan mengklaim API publik bisa; alur
  hotspot internet memakai otomasi layanan aksesibilitas yang diaktifkan
  pengguna di layar Setelan hotspot sistem.
- Hotspot otomatis saat start harus mempertahankan internet (hotspot sistem),
  bukan `startLocalOnlyHotspot()` yang tanpa internet. Toleransi perbedaan
  tampilan ColorOS/Android: laporkan error dengan jujur dan sediakan fallback
  pengaturan manual + QR profil.
- Jangan menambah izin yang tidak dipakai (misalnya `INTERNET`, lokasi, atau
  Wi-Fi) bila otomasi aksesibilitas tidak membutuhkannya.

## 8. Gaya komunikasi

- Bahasa Indonesia, ringkas, langsung ke hasil.
- Laporkan: apa yang berubah, bukti CI (run ID/status), hash dan ukuran APK,
  serta hal yang perlu dites.
- Jangan mengklaim sukses tanpa bukti CI. Jika belum bisa diverifikasi, katakan
  terus terang.
- Jika ada keputusan desain yang berisiko, jelaskan pilihan dan konsekuensinya
  sebelum menerapkannya.

## 9. Checklist rilis

- [ ] Ambang rilis terpenuhi (minimal 5 perbaikan) atau pengguna meminta rilis.
- [ ] Perubahan sesuai permintaan, tanpa regresi yang diketahui.
- [ ] `git diff --check` bersih.
- [ ] Tidak ada secret atau artefak build yang ikut ter-commit.
- [ ] `versionCode` dan `versionName` dinaikkan.
- [ ] Heading `## Rilis <versi>` ada di `README.md` dan urutannya benar.
- [ ] CI `Debug build` hijau di `main`.
- [ ] Tag `v<versi>` dibuat dan job release hijau.
- [ ] APK dan `SHA256SUMS` tersedia; hash cocok; signature valid; ukuran
      dilaporkan.
- [ ] Pengguna diberi checklist tes perangkat.

## 10. Perintah referensi

```bash
# Cek perubahan
git status
git diff --check

# Push dan tunggu build
git push origin main
gh run list --repo muhammad1505/hotspot_master --workflow=CI --branch=main --limit 3
gh run watch <run-id> --repo muhammad1505/hotspot_master --exit-status

# Rilis
git tag -a v<versi> -m "Rilis <versi>: <ringkasan>"
git push origin v<versi>

# Verifikasi rilis
gh release view v<versi> -R muhammad1505/hotspot_master --json tagName,isPrerelease,assets
gh release download v<versi> -R muhammad1505/hotspot_master --dir /tmp/opencode/release-check
sha256sum -c /tmp/opencode/release-check/SHA256SUMS
```
