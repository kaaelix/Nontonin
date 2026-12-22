# Nontonin

Aplikasi nonton film, series, dan anime buat Desktop, Android TV, dan HP Android.

## Desktop Home
![Desktop Home](docs/screenshots/desktop_home.png)

## Android TV Home
![TV Home](docs/screenshots/tv_home.png)

## HP Android Home
<img src="docs/screenshots/mobile_home.jpg" width="320" alt="Mobile Home">

## Install

Download installer dari halaman [Releases](https://github.com/kaaelix/Nontonin/releases/tag/v1.0.0).

**HP Android**
Install file `.apk` lalu izinkan sumber tidak dikenal kalau diminta. Ikon langsung muncul di layar home.

**Android TV**
Kirim file `.apk` ke TV (pakai Send Files to TV atau flashdisk), install lewat file manager. Bisa juga lewat ADB:
```bash
adb connect <IP_TV>:5555
adb install -r Nontonin-1.0.0.apk
```
Kalau belum tampil di depan, geser ke menu Aplikasi lalu pindahkan ke favorit.

**Windows**
Jalankan file `.msi` lalu ikuti proses install. Nontonin muncul di Start Menu, klik kanan lalu Pin to taskbar atau tarik ke Desktop.

**macOS**
Buka file `.dmg` lalu tarik Nontonin ke folder Applications. Setelah itu muncul di Launchpad (klik kanan di Dock lalu Keep in Dock). Kalau ditolak karena belum ditandatangani, klik kanan lalu Open.

**Linux**
```bash
sudo dpkg -i nontonin_1.0.0_amd64.deb
```
Shortcut otomatis masuk ke menu aplikasi.
