# HOTSPOT MASTER v0.0.1-beta.2 — Realme 3 (4/64) / Android 10, non-root

Package: `com.hotspotmaster.app` • minSdk 29 • targetSdk 29 • Java, tanpa library UI (APK kecil).

## Build APK
1. Buka folder ini di Android Studio (Giraffe atau lebih baru), pasang Android SDK Platform 35.
2. Sync Gradle (AGP 8.6.1 memakai Gradle 8.7 dari `gradle/wrapper/gradle-wrapper.properties`).
3. Debug: Build > Build APK(s) → `app/build/outputs/apk/debug/app-debug.apk`, atau `./gradlew assembleDebug`.
4. Release (R8 + shrink resources, ditandatangani keystore rilis): `./gradlew assembleRelease`
   - Lokal: sediakan `keystore.properties` di root repo (tidak ikut di-commit) berisi `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
   - CI: `.github/workflows/build.yml` memakai secret `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, dan `KEY_PASSWORD`, memverifikasi tanda tangan APK dengan `apksigner`, lalu menerbitkan GitHub Release untuk tag `v*` (tag dengan `-` menjadi pre-release).

## Fitur
- **Hotspot internet otomatis saat aplikasi dibuka**: setelah Layanan Aksesibilitas "Hotspot otomatis (HOTSPOT MASTER)" diaktifkan sekali, aplikasi membuka layar hotspot sistem sebentar, menyalakan Wi-Fi hotspot (tethering sistem yang tetap membagikan internet), membaca SSID dan sandi (termasuk membuka dialog sandi bila tersamar), lalu kembali sendiri ke aplikasi dan menampilkan QR Wi-Fi (format `WIFI:T:...`), SSID, dan sandi (tersembunyi, bisa ditampilkan). Ketuk QR untuk memperbesar. Tombol "Matikan Hotspot" mematikan hotspot lewat otomasi yang sama. Hotspot tetap aktif setelah aplikasi ditutup.
- Pintasan manual ke pengaturan hotspot sistem; indikator "antarmuka hotspot terdeteksi aktif" (perkiraan dari antarmuka jaringan AP, tidak pernah menyatakan "mati").
- Profil SSID/password hotspot tersimpan di perangkat sebagai cadangan; QR Wi-Fi manual (escape karakter sesuai standar, jaringan terbuka bila password kosong).
- Statistik data seluler (adaptif KB/MB/GB).
- Batas waktu dan batas kuota berbasis AlarmManager: tetap jalan walau aplikasi ditutup, bertahan setelah reboot/update. Notifikasi di 80% kuota, 100% kuota, dan saat waktu habis, dengan tombol "Buka pengaturan hotspot".

## Perubahan optimasi
- Tanpa service latar buatan sendiri dan tanpa polling di luar otomasi: pembaruan layar hanya saat aplikasi terlihat (10 dtk); kuota dicek lewat alarm (3 mnt, 1 mnt saat ≥70%) hanya selama pemantauan aktif. Layanan aksesibilitas hanya memproses layar Setelan saat otomasi hotspot dijalankan.
- QR dibuat dengan satu `setPixels` pada bitmap ~600 px (sebelumnya 409.600 panggilan `setPixel` di UI thread).
- Handler/Runnable tidak lagi bocor saat rotasi (layar dikunci portrait; state disimpan di SharedPreferences).
- Izin hanya yang dipakai: `RECEIVE_BOOT_COMPLETED` untuk alarm (tanpa `INTERNET`, lokasi, maupun Wi-Fi); otomasi hotspot memakai layanan aksesibilitas yang diaktifkan pengguna. `allowBackup=false`; password bawaan dihapus.
- Release: R8 + shrinkResources, Gradle parallel + build cache.

## Batasan Android 10 (tidak dapat dilewati tanpa root)
- Aplikasi biasa tetap tidak bisa menyalakan/mematikan tethering sistem lewat API langsung tanpa root. HOTSPOT MASTER memakai `AccessibilityService` untuk menekan sakelar di layar pengaturan hotspot sistem, lalu membaca SSID/sandi dari layar tersebut. Hotspot yang dihasilkan adalah hotspot sistem sehingga tetap membagikan internet.
- Layanan aksesibilitas harus diaktifkan sekali oleh pengguna di Setelan > Aksesibilitas. Jika tampilan ColorOS/versi Android berbeda dan label tidak dikenali, otomasi akan menampilkan alasan gagal; pengguna bisa memakai tombol "Buka Pengaturan Hotspot (Manual)" dan mengisi profil manual untuk QR.
- Sandi hotspot di Android 10 AOSP tersamar di halaman ringkasan; otomasi membuka dialog sandi untuk membacanya lalu menutupnya kembali. Jika sandi tetap tidak terbaca, QR tidak ditampilkan dan aplikasi meminta profil manual.
- Hotspot sistem tetap menyala setelah aplikasi ditutup; matikan lewat tombol "Matikan Hotspot" atau pengaturan hotspot/notifikasi.
- Kuota = total data seluler perangkat sejak pemantauan dimulai, bukan meter tethering per klien.
- Di ColorOS, aktifkan izin latar belakang/auto-launch untuk aplikasi ini (tombol di aplikasi membuka pengaturan baterai).

Belum diuji di perangkat. Uji di Realme 3 sebelum diandalkan; terutama otomasi hotspot internet + pembacaan sandi + QR, tombol Matikan Hotspot, deteksi status hotspot, dan ketepatan alarm di ColorOS.

## Rilis 0.0.1-beta.1

Rilis beta pertama HOTSPOT MASTER untuk uji coba di perangkat Realme 3 (Android 10, non-root).

- Pintasan ke pengaturan tethering dan indikator perkiraan hotspot aktif dari antarmuka jaringan AP.
- Profil SSID/password tersimpan di perangkat dan QR Wi-Fi yang mengikuti standar (termasuk jaringan terbuka).
- Statistik data seluler adaptif KB/MB/GB.
- Batas waktu dan batas kuota berbasis AlarmManager yang bertahan setelah aplikasi ditutup, reboot, dan update; notifikasi 80% kuota, 100% kuota, dan saat waktu habis.
- Optimasi: tanpa service permanen, QR dibuat dengan satu `setPixels`, state aman dari rotasi, izin hanya `RECEIVE_BOOT_COMPLETED`, R8 + shrink resources.
- APK rilis ditandatangani dengan keystore rilis dan dipublikasikan sebagai pre-release beta.
- Catatan jujur: build ini belum diuji di perangkat. Status hotspot hanya perkiraan dari antarmuka AP, kuota adalah total data seluler perangkat, dan di ColorOS izin latar belakang/auto-launch perlu diaktifkan agar alarm berjalan andal.

## Rilis 0.0.1-beta.2

Rilis beta kedua HOTSPOT MASTER untuk uji coba di perangkat Realme 3 (Android 10, non-root).

- Hotspot internet otomatis saat aplikasi dibuka lewat Layanan Aksesibilitas "Hotspot otomatis (HOTSPOT MASTER)": aplikasi membuka layar hotspot sistem, menyalakan Wi-Fi hotspot (tethering sistem yang tetap membagikan internet), membaca SSID dan sandi, lalu kembali sendiri ke aplikasi.
- QR Wi-Fi, SSID, dan sandi hotspot aktif langsung ditampilkan; ketuk QR untuk memperbesar. Tombol "Matikan Hotspot" dan "Nyalakan Hotspot" memakai otomasi yang sama.
- Jika layanan aksesibilitas belum aktif, aplikasi menyediakan tombol untuk membukanya di Setelan; tersedia juga pengaturan hotspot manual dan profil QR cadangan bila tampilan ColorOS tidak dikenali.
- Izin aplikasi dikurangi menjadi hanya `RECEIVE_BOOT_COMPLETED` (tanpa izin lokasi, Wi-Fi, maupun `INTERNET`); otomasi memakai layanan aksesibilitas yang diaktifkan pengguna.
- Tetap mendukung statistik data seluler, batas waktu/kuota berbasis AlarmManager, dan optimasi APK kecil (R8 + shrink resources).
- Catatan jujur: build ini belum diuji di perangkat. Tampilan ColorOS dapat berbeda dari acuan Android 10 AOSP; jika otomasi gagal, aplikasi menampilkan alasannya dan pengguna dapat memakai alur manual. Sandi hotspot yang tersamar dibaca lewat dialog sandi sementara.
