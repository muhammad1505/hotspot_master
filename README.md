# HOTSPOT MASTER v0.0.1-beta.1 — Realme 3 (4/64) / Android 10, non-root

Package: `com.hotspotmaster.app` • minSdk 29 • targetSdk 29 • Java, tanpa library UI (APK kecil).

## Build APK
1. Buka folder ini di Android Studio (Giraffe atau lebih baru), pasang Android SDK Platform 35.
2. Sync Gradle (AGP 8.6.1 memakai Gradle 8.7 dari `gradle/wrapper/gradle-wrapper.properties`).
3. Debug: Build > Build APK(s) → `app/build/outputs/apk/debug/app-debug.apk`, atau `./gradlew assembleDebug`.
4. Release (R8 + shrink resources, ditandatangani keystore rilis): `./gradlew assembleRelease`
   - Lokal: sediakan `keystore.properties` di root repo (tidak ikut di-commit) berisi `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
   - CI: `.github/workflows/build.yml` memakai secret `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, dan `KEY_PASSWORD`, memverifikasi tanda tangan APK dengan `apksigner`, lalu menerbitkan GitHub Release untuk tag `v*` (tag dengan `-` menjadi pre-release).

## Fitur
- **Hotspot lokal otomatis saat aplikasi dibuka**: aplikasi meminta izin Lokasi sekali, menyalakan hotspot lewat `WifiManager.startLocalOnlyHotspot()`, lalu langsung menampilkan QR Wi-Fi (format `WIFI:T:...`), SSID, dan password (tersembunyi, bisa ditampilkan). Ketuk QR untuk memperbesar. Tombol "Matikan Hotspot" menutup hotspot; hotspot juga berhenti saat aplikasi ditutup.
- Pintasan ke pengaturan hotspot sistem untuk tethering internet; indikator "antarmuka hotspot terdeteksi aktif" (perkiraan dari antarmuka jaringan AP, tidak pernah menyatakan "mati").
- Profil SSID/password hotspot sistem tersimpan di perangkat; QR Wi-Fi manual (escape karakter sesuai standar, jaringan terbuka bila password kosong).
- Statistik data seluler (adaptif KB/MB/GB).
- Batas waktu dan batas kuota berbasis AlarmManager: tetap jalan walau aplikasi ditutup, bertahan setelah reboot/update. Notifikasi di 80% kuota, 100% kuota, dan saat waktu habis, dengan tombol "Buka pengaturan hotspot".

## Perubahan optimasi
- Tanpa service permanen dan tanpa polling latar: pembaruan layar hanya saat aplikasi terlihat (10 dtk); kuota dicek lewat alarm (3 mnt, 1 mnt saat ≥70%) hanya selama pemantauan aktif.
- QR dibuat dengan satu `setPixels` pada bitmap ~600 px (sebelumnya 409.600 panggilan `setPixel` di UI thread).
- Handler/Runnable tidak lagi bocor saat rotasi (layar dikunci portrait; state disimpan di SharedPreferences).
- Izin hanya yang dipakai: `RECEIVE_BOOT_COMPLETED` untuk alarm, serta `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `ACCESS_FINE_LOCATION`, dan `ACCESS_COARSE_LOCATION` untuk hotspot lokal otomatis + QR (tanpa `INTERNET`); `allowBackup=false`; password bawaan dihapus.
- Release: R8 + shrinkResources, Gradle parallel + build cache.

## Batasan Android 10 (tidak dapat dilewati tanpa root)
- Aplikasi tidak bisa menyalakan/mematikan hotspot sistem (tethering internet) atau mengubah SSID/password sistem. Yang bisa dilakukan tanpa root adalah hotspot lokal lewat `startLocalOnlyHotspot()`: butuh izin Lokasi + GPS aktif, SSID/password acak dari sistem dan bisa berbeda tiap kali dinyalakan, serta **tidak meneruskan internet** ke perangkat yang tersambung. Untuk tethering internet, gunakan tombol "Buka Pengaturan Hotspot Sistem".
- Jika hotspot lokal gagal (misalnya mode Wi-Fi tidak kompatibel atau tethering dibatasi perangkat/operator), aplikasi menampilkan alasannya; hotspot sistem tetap bisa dinyalakan manual dari Pengaturan.
- Kuota = total data seluler perangkat sejak pemantauan dimulai, bukan meter tethering per klien.
- Di ColorOS, aktifkan izin latar belakang/auto-launch untuk aplikasi ini (tombol di aplikasi membuka pengaturan baterai).

Belum diuji di perangkat. Uji di Realme 3 sebelum diandalkan; terutama hotspot lokal otomatis + QR, deteksi status hotspot, dan ketepatan alarm di ColorOS.

## Rilis 0.0.1-beta.1

Rilis beta pertama HOTSPOT MASTER untuk uji coba di perangkat Realme 3 (Android 10, non-root).

- Pintasan ke pengaturan tethering dan indikator perkiraan hotspot aktif dari antarmuka jaringan AP.
- Profil SSID/password tersimpan di perangkat dan QR Wi-Fi yang mengikuti standar (termasuk jaringan terbuka).
- Statistik data seluler adaptif KB/MB/GB.
- Batas waktu dan batas kuota berbasis AlarmManager yang bertahan setelah aplikasi ditutup, reboot, dan update; notifikasi 80% kuota, 100% kuota, dan saat waktu habis.
- Optimasi: tanpa service permanen, QR dibuat dengan satu `setPixels`, state aman dari rotasi, izin hanya `RECEIVE_BOOT_COMPLETED`, R8 + shrink resources.
- APK rilis ditandatangani dengan keystore rilis dan dipublikasikan sebagai pre-release beta.
- Catatan jujur: build ini belum diuji di perangkat. Status hotspot hanya perkiraan dari antarmuka AP, kuota adalah total data seluler perangkat, dan di ColorOS izin latar belakang/auto-launch perlu diaktifkan agar alarm berjalan andal.
