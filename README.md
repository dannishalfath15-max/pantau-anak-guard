# PantauAnak Guard (Android Native Kotlin)

Aplikasi Parental Control berbasis **Kotlin + Jetpack Compose (Material 3)** dengan arsitektur **MVVM + Repository + StateFlow + Navigation Compose**.

## Prasyarat Setup

1. **Android Studio Ladybug (2024.2+)** dengan JDK 17 dan Android SDK 35.
2. **Proyek Firebase**:
   - Aktifkan **Authentication** -> Sign-in method: **Email/Password** dan **Anonymous** (dipakai otomatis oleh perangkat anak saat pairing agar koneksi Firestore aman).
   - Aktifkan **Cloud Firestore** dan deploy aturan dari `firestore.rules`.
   - Aktifkan **Firebase Cloud Messaging (FCM)**.
   - Unduh file `google-services.json` lalu letakkan di direktori `app/google-services.json`.
3. **Google Maps SDK for Android**:
   - Aktifkan *Maps SDK for Android* di Google Cloud Console.
   - Tambahkan API Key ke file `local.properties` di root proyek:
     ```properties
     MAPS_API_KEY=AIzaSy_MASUKKAN_API_KEY_ANDA
     ```

## Alur Pengujian Dua Perangkat

1. **HP Orang Tua**: Pilih *Saya Orang Tua* -> Daftar/Masuk -> Buat Profil Anak -> Catat **Kode Pairing 6 Digit**.
2. **HP Anak**: Pilih *Ini HP Anak* -> Masukkan **Kode Pairing 6 Digit** -> Aktifkan seluruh 4 izin wajib (*Usage Access*, *Lokasi Latar Belakang*, *Notifikasi*, *Tampil di Atas Aplikasi Lain*) -> Tekan **Mulai Pemantauan**.
3. Pantau aplikasi aktif & durasi *screen time* real-time di tab **Aktivitas**, lacak titik GPS & alamat lengkap di tab **Lokasi**, serta uji pengiriman peringatan layar penuh di tab **Warning**.
