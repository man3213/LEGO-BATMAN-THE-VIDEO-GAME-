# Lego Batman The Video Game (PS2 → Android ARM64)

Port khusus **Lego Batman: The Videogame (PS2)** berbasis **Jetpack Compose + Material 3 + Libretro PS2 (`PCEE2` / `Play!`)** dalam tampilan **Horizontal (Landscape)** yang dioptimalkan untuk perangkat **Android ARM64-bit (`arm64-v8a`)**.

## Fitur Utama
- **Orientasi Horizontal (Landscape)** — Langsung terbuka dalam rasio landscape dengan `NavigationRail` ramping di sisi kiri.
- **Kunci Khusus LEGO Batman PS2** — Memvalidasi header asli `SYSTEM.CNF` (`BOOT2 = cdrom0:\SLUS_217.85;1`) pada file `.iso`, `.bin`, `.chd` (`SLUS-21785` / `SLES-55135` / `SLPS-25908`). Game PS2 lain, game PSP, dan sekuel otomatis diblokir.
- **Manajer BIOS PS2** — Import, deteksi region, pilih BIOS aktif, dan hapus file BIOS PS2 (`.bin` / `.rom` / `.nvm` / `.mec`) langsung di folder `system/pcsx2/bios/`.
- **Audio 48 kHz Low-Latency Bebas Gremesek** — Callback *ring buffer* AAudio dengan *dynamic drift resampling* dan *crossfade* halus untuk mengurangi delay dan menghilangkan suara pecah/gremesek.
- **Kontrol DualShock 2 & Bluetooth Gamepad** — Mendukung tombol virtual `L1/L2/R1/R2`, D-Pad silang 8 arah, Analog Kiri/Kanan, `L3/R3`, serta Live Gamepad Tester.

## Hasil Build GitHub Actions
Workflow **Build Lego Batman The Video Game PS2 APK** menjalankan unit test otomatis, mengunduh core PS2 ARM64 (`libpcee2_libretro.so` & `libplay_libretro.so`) serta aset sistem (`LRPS2.zip`), lalu menghasilkan artifact **`Lego Batman The Video Game PS2 (arm64-v8a)`**.
