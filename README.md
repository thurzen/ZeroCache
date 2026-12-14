# ⚡ ZeroCache

Pembersih cache satu tap untuk Android 11 sampai 15+. Gratis, tanpa iklan, open source (MIT), **berjalan offline**:
semua fitur jalan tanpa internet, tanpa analitik atau pelacak. Izin `INTERNET` hanya dipakai `data/Updater.kt`,
dan hanya saat kamu menekan **Cek update** (ambil info rilis GitHub + download APK). Tidak ada koneksi di latar belakang.

## Fitur
- **Turbo**: skor kesehatan HP, tombol FASTEST PHONE, animasi kilat, app jarang dipakai, file besar.
- **Aplikasi**: urut cache/data/total, BERSIH CEPAT harian (hanya app yang dibuka 3 hari terakhir dengan cache ≥20 MB, maks 20 app) dan BERSIH TOTAL semua app (disarankan seminggu sekali, ada pengingat) lewat Aksesibilitas, paksa berhenti opsional.
- **Sampah**: .cache, .tmp, .log, .exo, thumbnail, folder kosong, isi tempat sampah, installer .apk yang app-nya sudah terpasang,
  sisa app yang sudah di-uninstall (Android/data|obb|media kalau bisa dibaca, dan folder bernama paket di root).
- **Alat**: duplikat persis (4 lapis sampai byte-per-byte), kompres foto JPEG (kualitas 90/80/70, batas resolusi opsional, EXIF & tanggal dipertahankan, tidak bisa dibatalkan), analisis penyimpanan per jenis & folder, kontrol aplikasi
  (urut, ekspor APK, uninstall), jadwal bersih otomatis (WorkManager, saat dicas), pengecualian folder, aplikasi default.
- **Riwayat**: total yang dibersihkan per sesi.

## Struktur
```
app/src/main/
├── AndroidManifest.xml                 izin: usage stats, query packages, all-files, internet khusus Cek update
├── res/xml/harsh_cleaner_accessibility.xml
└── java/id/zerocache/
    ├── MainActivity.kt                 onboarding ↔ layar utama, cek ulang izin tiap onResume
    ├── MainViewModel.kt                state UI + alur sesi Harsh Clean + catat riwayat
    ├── data/
    │   ├── StorageScanner.kt           ukuran app (StorageStatsManager) + pemindai file sampah
    │   └── CleanHistory.kt             riwayat pembersihan (DataStore)
    ├── service/
    │   ├── HarshCleanerAccessibilityService.kt   otomatisasi Paksa berhenti + Hapus cache, overlay STOP
    │   └── CleanController.kt          progres bersama (StateFlow) antara service dan UI
    └── ui/
        ├── MainScreen.kt               tab Aplikasi / Sampah / Alat / Riwayat, Bersih Cepat & Total
        ├── OnboardingScreen.kt         panduan izin + penjelasan privasi
        ├── DefaultAppsTab.kt           aplikasi default per jenis aksi + tombol reset
        ├── PermissionIntents.kt
        └── theme/Theme.kt              Material 3, gelap/terang otomatis, warna dinamis
```

## Build di Android Studio
1. **File → Open** → pilih folder `ZeroCache`. Tunggu Gradle sync (butuh internet di PC sekali untuk unduh library).
2. Jalankan ke HP: colokkan HP (USB debugging aktif) → tombol ▶ Run.
3. APK rilis: **Build → Build Bundle(s) / APK(s) → Build APK(s)**, atau di terminal:
   ```
   ./gradlew assembleRelease
   ```
   Hasil: `app/build/outputs/apk/release/app-release.apk`.
4. Sebelum dibagikan ke publik, buat keystore sendiri (**Build → Generate Signed Bundle / APK**), lalu ganti
   `signingConfig = signingConfigs.getByName("debug")` di `app/build.gradle.kts`.

Cek izin APK (INTERNET hanya untuk Cek update, ACCESS_NETWORK_STATE tidak ada):
```
aapt dump permissions app/build/outputs/apk/release/app-release.apk
```

## Pasang di HP
1. Instal APK (izinkan "sumber tidak dikenal").
2. Ikuti layar onboarding: Akses penggunaan → Aksesibilitas → (opsional) Akses semua file.
   Android 13+: kalau Aksesibilitas abu-abu ("Setelan terbatas"), buka Info Aplikasi ZeroCache → ⋮ → *Izinkan setelan terbatas*.

## Batasan yang perlu diketahui
- Teks tombol berbeda tiap vendor/versi. Daftar label ada di `HarshCleanerAccessibilityService.kt` (`STORAGE`, `CLEAR_CACHE`, `FORCE_STOP`, `CONFIRM`). Kalau di HP-mu ada app yang "tombol tidak ditemukan", tambahkan teks persisnya di sana.
- `Android/data` dan `Android/obb` milik app lain tidak bisa dibaca di Android 11+ (diblokir total di 13+), jadi sisa app di sana hanya terdeteksi kalau sistem mengizinkan.
- Google Play membatasi app yang memakai Aksesibilitas untuk otomatisasi; distribusikan lewat GitHub Releases atau F-Droid.
