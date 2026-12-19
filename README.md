# CarLink Dashboard

Aplikasi Android **Custom Car Dashboard & Projection Companion** bergaya gelap otomotif, dibangun 100% bersih dari nol (Kotlin + AndroidX Media3/ExoPlayer + `VirtualDisplay` + `Presentation` + Standard RFB 3.8 / RFC 6143 + Standard USB AOA), **tanpa telemetri** dan **tanpa aset/lisensi proprietari pihak ketiga**.

## Fitur Utama

- **Phone Companion UI (`MainActivity`)**:
  - Kartu status koneksi real-time (Standard RFB Server, Local IP, Resolusi Virtual Display, USB AOA).
  - Pengaturan resolusi VirtualDisplay (`800×480`, `1024×600`, `1280×720`) & Auto Night Dimmer.
  - Log diagnostik 100% lokal (`LocalLogBuffer`) — tidak pernah mengirim data ke server luar.
- **Car Dashboard UI (`CarDashboardController` / `CarDashboardActivity` / `CarPresentation`)**:
  - **Jam, Tanggal & Cuaca Lokal** (Open-Meteo, gratis tanpa API key).
  - **Speedometer GPS (KM/H)** real-time.
  - **YouTube** (WebView ramah layar sentuh + tombol besar + pencarian suara).
  - **Radio Indonesia** (daftar stasiun langsung dari `radio-browser.info` + fallback offline, diputar via Media3 ExoPlayer).
  - **TV / IPTV (M3U8 / HLS)** dengan editor playlist M3U langsung di aplikasi.
  - **Media Offline** (scan & putar audio/video lokal di perangkat via `MediaStore` + ExoPlayer).
  - **Auto Day/Night Dimmer** (otomatis redup 18:00–05:30 atau manual toggle).
- **Projection & Transport Engine**:
  - `VirtualDisplayCapture` + `CarPresentation` (dengan injeksi sentuhan balik `injectTouch`).
  - `H264SurfaceEncoder` (`MediaCodec` hardware AVC) siap dipakai untuk transport video latensi rendah.
  - `StandardRfbServer` (RFC 6143 / `RFB 003.008` di port `5900`) sehingga bisa langsung diuji coba dari PC/Tablet memakai VNC Viewer standar (TigerVNC / RealVNC Viewer).
  - `UsbAoaManager` (Android Open Accessory standar) dengan hook modular untuk transport eksternal.

> **Catatan Penting soal Toyota T-Link Bawaan**:
> Proyek ini sengaja hanya mengimplementasikan protokol terbuka (**RFC 6143 / RFB 3.8** & **USB AOA standar Android**) dan **tidak** menyertakan kunci, biner, atau handshake lisensi proprietari VNC Automotive / RealVNC / JVCKenwood. Untuk proyeksi langsung ke head unit Toyota T-Link murni, diperlukan adapter SDK VNC Automotive berlisensi resmi; sementara itu aplikasi ini dapat langsung berjalan penuh di **HP/Tablet mode dashboard**, **Head Unit Android**, atau **layar sekunder / VNC viewer standar**.

## Cara Build APK Tanpa Android Studio (via GitHub Actions — Cloud Gratis)

Proyek ini sudah dilengkapi workflow `.github/workflows/build-apk.yml` (JDK 17 + Gradle 8.9 + Android SDK otomatis di server GitHub).

1. Buat repository baru (boleh **Private**) di [github.com/new](https://github.com/new), tanpa README/gitignore.
2. Di folder proyek `CarLinkDashboard`, hubungkan lalu push ke GitHub:
   ```powershell
   git remote add origin https://github.com/<USERNAME>/<NAMA-REPO>.git
   git push -u origin main
   ```
3. Buka tab **Actions** di repository GitHub Anda → tunggu workflow **Build Android APK** selesai (~2–3 menit).
4. Scroll ke bagian **Artifacts** di halaman workflow tersebut → unduh **`CarLinkDashboard-debug-apk`**, ekstrak ZIP-nya, lalu instal `app-debug.apk` di HP Android Anda.

## Cara Build di Android Studio (Opsional)

1. Buka folder proyek ini di **Android Studio** (disarankan versi Ladybug / Meerkat atau lebih baru dengan JDK 17).
2. Tunggu **Gradle Sync** selesai mengunduh dependensi (`androidx.media3`, `material`, `coroutines`).
3. Jalankan ke HP Android (`minSdk 26` / Android 8.0+) melalui tombol **Run ▶** atau via terminal:
   ```bash
   ./gradlew assembleDebug
   ```
4. File APK hasil build akan berada di `app/build/outputs/apk/debug/app-debug.apk`.

## Cara Uji Coba Cepat

1. **Mode Langsung (HP / Tablet / Head Unit Android)**:
   - Buka aplikasi → tekan **Buka Dashboard Mobil (Full Screen)**.
2. **Mode VirtualDisplay + VNC Viewer (Simulasi Head Unit di PC)**:
   - Pastikan HP dan PC di Wi-Fi yang sama (atau gunakan `adb forward tcp:5900 tcp:5900`).
   - Tekan **Mulai Projection Session (VirtualDisplay + RFB)**.
   - Buka VNC Viewer standar di PC → sambungkan ke `<Local IP>:5900` (atau `127.0.0.1:5900` jika via ADB).
   - Layar Car Dashboard akan tampil di PC dan klik/sentuhan dari PC langsung mengontrol dashboard di VirtualDisplay.
