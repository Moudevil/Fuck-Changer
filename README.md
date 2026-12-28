# Fuck Changer

Voice changer untuk Android. Tampilan ditulis dengan Kotlin, mesin suara dengan
Rust. Dibuat untuk dipakai sendiri di Infinix Note 30 (Helio G99, Android 13/14),
tanpa root dan tanpa izin internet.

## Tiga mode

| Mode | Fungsi | Syarat |
|---|---|---|
| **Rekam** | Rekam atau impor audio, coba semua suara, lalu simpan atau bagikan sebagai `.m4a` | Tidak ada |
| **Live** | Dengar suaramu yang sudah diubah | Headset, sebaiknya kabel |
| **Mic virtual** | Discord, WhatsApp, Telegram, live streaming, dan game menerima suara yang sudah diubah | [Shizuku](https://shizuku.rikka.app/) |

### Suara

- **AI** (Rani, Sari, Bram, Dika) mengganti suara rekaman dengan suara orang lain.
  Semua dihitung di HP, tanpa internet. Hanya untuk **Rekam**, karena terlalu berat
  untuk dipakai langsung. Di Live dan Mic virtual, suara ini memakai versi ringan.
- **Tiru suara** membuat suara AI baru dari rekaman seseorang, 5 detik atau
  lebih. Warna suaranya ditiru, sedangkan logat dan gaya bicaramu tetap. Pakai
  suaramu sendiri atau orang yang sudah mengizinkan.
- **Cewek, Imut, Dewasa, Cowok, Berat, Muda** dibuat supaya terdengar seperti orang
  biasa. Mesin mengukur nada bicaramu, lalu menggesernya sejauh yang perlu, jadi
  hasilnya sama untuk suara berat maupun tinggi. Jalan di ketiga mode.
- **Karakter** jalan di ketiga mode juga:
  - Horor: Ghostface, Boneka Maut, Kerasukan, Monster, Bisikan Gaib
  - Hantu: Kuntilanak, Genderuwo, Pocong, Tuyul, Nenek Lampir
  - Jagoan: Topeng Hitam, Ksatria Malam, Pahlawan, Dewa Petir, Raja Iblis
  - Anime & game: Gadis Anime, Gadis Dingin, Pangeran, Goblin, Robot Perang, Komentator
  - Karakter: Bocil, Tupai, Mbah Sakti, Samaran, Robot, Alien, Bisikan

  Semuanya racikan efek dari suaramu sendiri. Tidak ada rekaman aktor atau tokoh
  yang ditiru.
- **Racik** membuka semua pengaturan. Hasilnya bisa disimpan di bagian **Punyaku**.
- **Impor** menerima file audio atau video. Voice note dari aplikasi lain bisa
  dikirim lewat Bagikan, lalu pilih *Ubah suara*.
- **Peredam bising**, di dalam Racik, membersihkan suara kipas dan ruangan, dengan
  tambahan jeda 20 ms.

### Menyiapkan mic virtual

1. Pasang Shizuku.
2. Aktifkan Opsi pengembang, lalu Debugging nirkabel.
3. Di Shizuku, pilih mulai lewat Debugging nirkabel. Ulangi setiap HP di-restart.
4. Buka tab **Mic virtual**, beri izin, lalu **Nyalakan mic virtual** sebelum masuk ke telepon atau voice chat.

Tab itu menampilkan aplikasi yang sedang memakai mic dan apakah suaranya sudah
diubah. Mic virtual tetap menyala walau aplikasi ini ditutup, sampai dimatikan.

### Batasan

- Kecepatan AI di Note 30 belum diukur. Perkiraannya 1,5 sampai 2 detik kerja untuk
  tiap detik rekaman. Aplikasi menampilkan sisa waktunya.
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

**Mesin suara.** `vocoder.rs` mengurai suara menjadi nada, bentuk mulut, dan napas,
lalu menyusunnya lagi dengan nada dan bentuk mulut yang lain. Cara mengukur bentuk
mulutnya mengikuti CheapTrick (M. Morise, 2015), dan porsi napasnya diukur dari beda
satu getaran pita suara dengan getaran berikutnya. Konsonan tetap memakai gelombang
aslinya. Jeda mesin 30 ms, atau 50 ms dengan peredam bising.
`speaker.rs` mempelajari nada bicara pemakai, `matching.rs` membandingkan dua
suara, dan `denoise.rs` memakai RNNoise lewat crate `nnnoiseless` (BSD-3-Clause).
Efek lain ada di `fx.rs`, dan daftar suara ada di `params.rs`.

**Suara AI.** `ai/Cloner.kt` menjalankan pengubah warna suara
[OpenVoice V2](https://huggingface.co/myshell-ai/OpenVoiceV2) (MIT) lewat ONNX
Runtime (MIT). Mesin Rust lebih dulu menggeser nada ke nada orangnya, lalu AI
mengganti warna suaranya. Rekaman panjang dikerjakan sepotong-sepotong, dan setiap
potongan ikut melihat sekitarnya supaya sambungannya tidak terdengar. Tanda suara
bawaan di `ai_voices.json` dihitung dari pembicara slt, clb, rms, dan bdl di
[CMU Arctic](http://www.festvox.org/cmu_arctic/).

**Mic virtual.** Shizuku menjalankan `VirtualMicService` sebagai user `shell`,
yang punya izin `MODIFY_AUDIO_ROUTING`. `MicInjector` memasang audio policy yang
mengalihkan semua perekaman, kecuali milik `shell`, ke jalur yang kita isi.

**Tampilan.** Biru tua dan abu-abu, selalu gelap. Alasan tiap pilihan:

- *Atas untuk memilih suara, panel bawah untuk memakainya.* Panel itu diam di
  tempat, jadi tombol rekam selalu ada di bawah jempol.
- *Semua suara dalam satu daftar.* Baris jenis di atas ikut bergerak dan bisa diketuk
  untuk melompat. Tiap petak berisi nama dan keterangan, jadi tidak perlu mencoba
  satu per satu.
- *Satu warna terang* menandai yang terpilih dan tombol utama. *Merah* hanya berarti
  mic sedang terbuka atau ada masalah.
- *Gelombang* digambar dari suara yang sebenarnya.
- *Kaca* hanya ada di penanda mode, yang membesar jadi lensa saat digeser.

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

Build pertama mengunduh model AI (33 MB) dari Hugging Face dan mencocokkan SHA-256-nya.

## Menguji

```sh
cargo test --release -p engine
# dengarkan semua suara di PC, tanpa HP
cargo run --release -p engine --bin wavchange -- rekaman.wav hasil/
# sekaligus meniru contoh suara (hasil/contoh.wav)
cargo run --release -p engine --bin wavchange -- rekaman.wav hasil/ contoh.wav
```

`InjectTest` di `app/src/debug` menguji mic virtual lewat `adb` tanpa Shizuku.
