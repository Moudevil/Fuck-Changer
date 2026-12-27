# Fuck Changer

Voice changer untuk Android. Tampilan ditulis dengan Kotlin, mesin suara dengan
Rust. Dibuat untuk dipakai sendiri di Infinix Note 30 (Helio G99, Android 13/14),
tanpa root dan tanpa izin internet.

## Tiga mode

| Mode | Fungsi | Syarat |
|---|---|---|
| **Rekam** | Rekam sekali, coba semua suara, lalu simpan atau bagikan sebagai `.m4a` | – |
| **Live** | Dengar suaramu yang sudah diubah | Headset, sebaiknya kabel |
| **Mic virtual** | Telepon internet, Discord, dan voice game menerima suara yang sudah diubah | [Shizuku](https://shizuku.rikka.app/) |

### Menyiapkan mic virtual

1. Pasang Shizuku.
2. Aktifkan Opsi pengembang, lalu Debugging nirkabel.
3. Di Shizuku, pilih mulai lewat Debugging nirkabel. Ulangi setiap HP di-restart.
4. Buka tab **Mic virtual**, beri izin, lalu **Nyalakan** sebelum masuk ke telepon atau voice chat.

Tab itu menampilkan aplikasi yang sedang memakai mic dan apakah suaranya sudah
diubah. Mic virtual tetap menyala walau aplikasi ini ditutup, sampai dimatikan.

### Batasan

- Aplikasi yang merekam dengan cara biasa, misalnya voice note di dalam aplikasi
  chat, bisa berebut mic dengan mic virtual. Android membisukan salah satunya.
  Pakai mode Rekam untuk itu.
- Telepon seluler biasa tidak didukung.
- Kalau Shizuku sering mati sendiri, keluarkan dari penghemat baterai HP.
- Produsen HP bisa mengubah sistem audio. Kalau XOS menolak, aplikasi
  menampilkan pesan errornya.

## Cara kerja

```
engine/   mesin suara Rust, tanpa kode Android
jni/      jembatan Rust ke Kotlin
app/      aplikasi Kotlin
```

**Mesin suara.** `psola.rs` memotong suara menjadi butiran seukuran satu getaran
pita suara. Jarak antarbutiran menentukan nada, dan kecepatan membaca butiran
menentukan formant (warna suara), jadi keduanya bisa diatur terpisah. Efek lain
ada di `fx.rs`, dan daftar suara ada di `params.rs`.

**Mic virtual.** Shizuku menjalankan `VirtualMicService` sebagai user `shell`,
yang punya izin `MODIFY_AUDIO_ROUTING`. `MicInjector` memasang audio policy yang
mengalihkan semua perekaman, kecuali milik `shell`, ke jalur yang kita isi.

## Build

Perlu Rust, JDK 17+, serta Android SDK 36 dan NDK 28.2.13676358.

```sh
rustup target add aarch64-linux-android
./gradlew assembleRelease
# hasil: app/build/outputs/apk/release/app-release.apk
```

APK ditandatangani dengan debug key komputer yang mem-build. Kalau build
berikutnya dibuat di komputer lain, hapus dulu aplikasi lama sebelum memasang.

## Menguji

```sh
cargo test --release -p engine
# dengarkan semua suara di PC, tanpa HP
cargo run --release -p engine --bin wavchange -- rekaman.wav hasil/
```

`InjectTest` di `app/src/debug` menguji mic virtual lewat `adb` tanpa Shizuku.
