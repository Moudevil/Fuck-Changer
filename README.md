# Fuck Changer

Voice changer untuk Android. Tampilan ditulis dengan Kotlin, mesin suara dengan
Rust. Dibuat untuk dipakai sendiri di Infinix Note 30 (Helio G99, Android 13/14),
tanpa root dan tanpa izin internet.

## Tiga mode

| Mode | Fungsi | Syarat |
|---|---|---|
| **Rekam** | Rekam atau impor audio, coba semua suara, lalu simpan atau bagikan sebagai `.m4a` | – |
| **Live** | Dengar suaramu yang sudah diubah | Headset, sebaiknya kabel |
| **Mic virtual** | Discord, WhatsApp, Telegram, live streaming, dan game menerima suara yang sudah diubah | [Shizuku](https://shizuku.rikka.app/) |

### Suara

- **Cewek** dan **Cowok** punya nada tujuan. Mesin mengukur nada bicaramu, lalu
  menggesernya sejauh yang perlu, jadi hasilnya sama untuk suara berat maupun tinggi.
- **Racik** membuka semua pengaturan. Hasilnya bisa disimpan di tab **Punyaku**.
- **Tiru dari contoh suara** mendekatkan nada, intonasi, dan warna suaramu ke
  sebuah rekaman. Ini bukan kloning AI: logat dan ciri khas orangnya tidak ikut.
  Rekam suaramu sendiri dulu, dan pakai contoh milik sendiri atau yang diizinkan.
- **Impor** menerima file audio atau video. Voice note dari aplikasi lain bisa
  dikirim lewat Bagikan, lalu pilih *Ubah suara*.
- **Peredam bising** membersihkan suara kipas dan ruangan, dengan tambahan jeda 20 ms.

### Menyiapkan mic virtual

1. Pasang Shizuku.
2. Aktifkan Opsi pengembang, lalu Debugging nirkabel.
3. Di Shizuku, pilih mulai lewat Debugging nirkabel. Ulangi setiap HP di-restart.
4. Buka tab **Mic virtual**, beri izin, lalu **Nyalakan** sebelum masuk ke telepon atau voice chat.

Tab itu menampilkan aplikasi yang sedang memakai mic dan apakah suaranya sudah
diubah. Mic virtual tetap menyala walau aplikasi ini ditutup, sampai dimatikan.

### Batasan

- Untuk live streaming dan voice note, mic virtual memakai jalur mic kedua, karena
  Android hanya memberi mic ke satu perekam biasa. Jalur ini sudah jalan di
  emulator Android 14, tapi belum dicoba di Note 30. Kalau aplikasi menulis bahwa
  mic dibisukan, pakai Rekam lalu Bagikan.
- Jalur kedua itu tanpa peredam gema, jadi pakai headset saat live streaming.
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
menentukan formant (warna suara), jadi keduanya bisa diatur terpisah.
`speaker.rs` mempelajari nada bicara pemakai, `matching.rs` membandingkan dua
suara, dan `denoise.rs` memakai RNNoise lewat crate `nnnoiseless` (BSD-3-Clause).
Efek lain ada di `fx.rs`, dan daftar suara ada di `params.rs`.

**Mic virtual.** Shizuku menjalankan `VirtualMicService` sebagai user `shell`,
yang punya izin `MODIFY_AUDIO_ROUTING`. `MicInjector` memasang audio policy yang
mengalihkan semua perekaman, kecuali milik `shell`, ke jalur yang kita isi.

**Tampilan.** Hitam dan kuning seperti poster konser, mengikuti nama aplikasinya,
dengan mode terang yang ikut setelan HP. Alasan tiap pilihan:

- *Lensa rekam* membengkokkan gelombang suara di bawahnya, karena itulah yang
  dilakukan aplikasi ini. Gelombangnya digambar dari rekaman yang sebenarnya.
- *Kaca* hanya ada di lensa itu dan di bar navigasi, supaya tetap berarti.
- *Merah* hanya berarti mic sedang terbuka atau ada masalah.
- *Daftar suara* berupa kata besar, supaya semua suara terlihat dan cukup sekali ketuk.
- *Bricolage Grotesque* dipilih karena bentuknya kasar dan tetap terbaca saat besar.

Aturannya mengikuti [anti-slop](https://github.com/miqdadbadjuber/anti-slop), dan
optik kacanya mengikuti [Liquid Glass](https://github.com/zakisheriff/Liquid-Glass).
Liquid Glass dibuat untuk web, jadi `ui/Glass.kt` menulisnya ulang sebagai shader
Android. Lisensi pihak ketiga ada di folder `licenses/`.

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
# sekaligus meniru contoh suara (hasil/contoh.wav)
cargo run --release -p engine --bin wavchange -- rekaman.wav hasil/ contoh.wav
```

`InjectTest` di `app/src/debug` menguji mic virtual lewat `adb` tanpa Shizuku.
