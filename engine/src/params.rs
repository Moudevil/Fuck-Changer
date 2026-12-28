//! Voice settings and the built-in voices.

/// Centre frequencies of the equaliser bands.
pub const EQ_HZ: [f32; 8] = [150.0, 300.0, 600.0, 1200.0, 2400.0, 4000.0, 6500.0, 10000.0];

macro_rules! params {
    ($($(#[$doc:meta])* $name:ident = $neutral:expr, $lo:expr, $hi:expr;)*) => {
        #[derive(Clone, Copy, Debug, PartialEq)]
        pub struct Params {
            $($(#[$doc])* pub $name: f32,)*
            /// Equaliser gains in dB at [`EQ_HZ`].
            pub eq: [f32; EQ_HZ.len()],
        }

        /// Order of the flat array that Kotlin sees; the equaliser comes last.
        const NAMES: &[&str] = &[$(stringify!($name)),*];
        pub const PARAM_COUNT: usize = NAMES.len() + EQ_HZ.len();

        impl Params {
            /// Leaves the voice as it is.
            pub const NEUTRAL: Params = Params { $($name: $neutral,)* eq: [0.0; EQ_HZ.len()] };

            pub fn to_array(self) -> [f32; PARAM_COUNT] {
                let mut a = [0.0; PARAM_COUNT];
                let head = [$(self.$name),*];
                a[..head.len()].copy_from_slice(&head);
                a[head.len()..].copy_from_slice(&self.eq);
                a
            }

            /// Missing or non-finite values become neutral; the rest is clamped.
            pub fn from_slice(v: &[f32]) -> Params {
                let mut it = v.iter().copied().chain(std::iter::repeat(f32::NAN));
                let mut next = |neutral: f32, lo: f32, hi: f32| match it.next() {
                    Some(x) if x.is_finite() => x.clamp(lo, hi),
                    _ => neutral,
                };
                let mut p = Params {
                    $($name: next($neutral, $lo, $hi),)*
                    eq: std::array::from_fn(|_| next(0.0, -12.0, 12.0)),
                };
                // No voice is this low; the bottom of these sliders means off.
                if p.target_hz < 60.0 {
                    p.target_hz = 0.0;
                }
                if p.robot_hz < 40.0 {
                    p.robot_hz = 0.0;
                }
                p
            }
        }
    };
}

params! {
    /// Pitch shift in semitones, on top of `target_hz` if that is set.
    pitch = 0.0, -12.0, 12.0;
    /// Formant (vocal tract) shift in semitones, independent of pitch.
    formant = 0.0, -8.0, 8.0;
    /// Typical pitch the voice should end up at, whoever is speaking; 0 = off.
    target_hz = 0.0, 0.0, 400.0;
    /// Intonation: below 1 flatter, above 1 livelier. Used with `target_hz`.
    range = 1.0, 0.0, 2.0;
    /// Replaces part of the voice, mostly the highs, with breath, 0..1.
    breath = 0.0, 0.0, 1.0;
    /// Fixed pitch in Hz for the robot voice; 0 follows the speaker.
    robot_hz = 0.0, 0.0, 400.0;
    /// 0 = normal voice, 1 = fully whispered.
    whisper = 0.0, 0.0, 1.0;
    /// Ring modulator frequency in Hz; 0 = off.
    ring_hz = 0.0, 0.0, 2000.0;
    ring_mix = 0.0, 0.0, 1.0;
    /// High-pass and low-pass corner in Hz; 0 = off.
    low_cut = 0.0, 0.0, 4000.0;
    high_cut = 0.0, 0.0, 20000.0;
    /// Saturation, 0..1.
    drive = 0.0, 0.0, 1.0;
    chorus = 0.0, 0.0, 1.0;
    echo_ms = 0.0, 0.0, 900.0;
    echo_mix = 0.0, 0.0, 0.8;
    reverb_mix = 0.0, 0.0, 1.0;
    reverb_size = 0.5, 0.0, 1.0;
    /// Background noise removal before anything else; on from 0.5.
    denoise = 0.0, 0.0, 1.0;
    /// Evens out loud and quiet speech, 0..1.
    level = 0.0, 0.0, 1.0;
    gain_db = 0.0, -24.0, 24.0;
    /// Rough, doubled voice of a beast or a demon, 0..1.
    growl = 0.0, 0.0, 1.0;
    /// Trembling pitch, in semitones to either side.
    vibrato = 0.0, 0.0, 3.0;
    /// Heavy breathing through a helmet, 0..1.
    helmet = 0.0, 0.0, 1.0;
    // Add new ones here: saved AI voices rely on the order above.
}

/// Names in array order, e.g. `pitch`, …, `eq0`, `eq1`, ….
pub fn param_names() -> Vec<String> {
    let eq = (0..EQ_HZ.len()).map(|i| format!("eq{i}"));
    NAMES.iter().map(|s| s.to_string()).chain(eq).collect()
}

pub struct Preset {
    pub id: &'static str,
    pub group: &'static str,
    pub name: &'static str,
    pub hint: &'static str,
    pub params: Params,
}

const N: Params = Params::NEUTRAL;
/// Shared by the voices that should pass for a person.
const HUMAN: Params = Params { level: 0.5, ..N };

const fn preset(
    group: &'static str,
    id: &'static str,
    name: &'static str,
    hint: &'static str,
    params: Params,
) -> Preset {
    Preset { id, group, name, hint, params }
}

pub const PRESETS: &[Preset] = &[
    preset("Perempuan", "cewek", "Cewek", "Natural", Params {
        target_hz: 205.0,
        formant: 2.8,
        range: 0.95,
        breath: 0.2,
        eq: [1.5, 1.5, 0.0, 1.0, -2.5, -5.0, -1.0, 0.0],
        ..HUMAN
    }),
    preset("Perempuan", "imut", "Imut", "Tinggi, ceria", Params {
        target_hz: 250.0,
        formant: 3.8,
        range: 1.15,
        breath: 0.15,
        eq: [0.0, 1.0, 0.0, 1.0, -1.5, -4.5, 0.0, 1.0],
        ..HUMAN
    }),
    preset("Perempuan", "dewasa", "Dewasa", "Rendah, lembut", Params {
        target_hz: 180.0,
        formant: 2.2,
        range: 0.85,
        breath: 0.25,
        eq: [2.0, 1.5, 0.0, 1.5, -2.5, -5.5, -1.0, 0.0],
        ..HUMAN
    }),
    preset("Laki-laki", "cowok", "Cowok", "Natural", Params {
        target_hz: 115.0,
        formant: -2.8,
        range: 1.15,
        eq: [0.0, 0.0, 0.0, 0.0, 1.5, 5.0, 2.0, 0.0],
        ..HUMAN
    }),
    preset("Laki-laki", "berat", "Berat", "Dalam, tebal", Params {
        target_hz: 88.0,
        formant: -4.0,
        range: 1.05,
        eq: [2.0, 1.0, 0.0, 0.0, 1.5, 4.0, 1.0, 0.0],
        ..HUMAN
    }),
    preset("Laki-laki", "muda", "Muda", "Ringan", Params {
        target_hz: 140.0,
        formant: -1.6,
        range: 1.2,
        eq: [0.0, 0.0, 0.0, 0.0, 1.0, 3.5, 1.5, 0.0],
        ..HUMAN
    }),
    preset("Horor", "ghostface", "Ghostface", "Penelepon misterius", Params {
        target_hz: 98.0,
        formant: -1.5,
        range: 0.9,
        growl: 0.18,
        breath: 0.1,
        low_cut: 280.0,
        high_cut: 3600.0,
        drive: 0.35,
        level: 0.8,
        gain_db: 2.0,
        ..HUMAN
    }),
    preset("Horor", "boneka", "Boneka Maut", "Pelan, serak", Params {
        target_hz: 72.0,
        formant: -4.0,
        range: 0.5,
        growl: 0.35,
        breath: 0.2,
        low_cut: 120.0,
        high_cut: 4200.0,
        drive: 0.3,
        level: 0.7,
        gain_db: 2.0,
        reverb_mix: 0.08,
        reverb_size: 0.5,
        ..HUMAN
    }),
    preset("Horor", "kerasukan", "Kerasukan", "Dua suara sekaligus", Params {
        target_hz: 80.0,
        formant: -3.5,
        growl: 0.9,
        chorus: 0.6,
        drive: 0.3,
        gain_db: 1.5,
        reverb_mix: 0.1,
        reverb_size: 0.7,
        ..HUMAN
    }),
    preset("Horor", "monster", "Monster", "Raksasa", Params {
        pitch: -10.0,
        formant: -5.5,
        growl: 0.45,
        drive: 0.2,
        reverb_mix: 0.08,
        reverb_size: 0.5,
        ..N
    }),
    preset("Horor", "gaib", "Bisikan Gaib", "Dari segala arah", Params {
        whisper: 1.0,
        formant: -2.0,
        low_cut: 200.0,
        echo_ms: 320.0,
        echo_mix: 0.35,
        gain_db: 1.0,
        reverb_mix: 0.14,
        reverb_size: 0.75,
        ..HUMAN
    }),
    preset("Hantu", "kuntilanak", "Kuntilanak", "Tinggi, bergema", Params {
        target_hz: 290.0,
        formant: 3.2,
        range: 1.5,
        breath: 0.35,
        vibrato: 0.7,
        echo_ms: 280.0,
        echo_mix: 0.25,
        reverb_mix: 0.18,
        reverb_size: 0.75,
        ..HUMAN
    }),
    preset("Hantu", "genderuwo", "Genderuwo", "Besar, menggeram", Params {
        target_hz: 65.0,
        formant: -6.0,
        range: 1.1,
        growl: 0.7,
        drive: 0.25,
        gain_db: 1.5,
        reverb_mix: 0.1,
        reverb_size: 0.6,
        ..HUMAN
    }),
    preset("Hantu", "pocong", "Pocong", "Teredam kain", Params {
        target_hz: 105.0,
        formant: -1.0,
        range: 0.6,
        breath: 0.3,
        vibrato: 0.3,
        low_cut: 100.0,
        high_cut: 900.0,
        gain_db: 4.0,
        reverb_mix: 0.12,
        reverb_size: 0.5,
        ..HUMAN
    }),
    preset("Hantu", "tuyul", "Tuyul", "Bocah usil", Params {
        target_hz: 330.0,
        formant: 6.5,
        range: 1.5,
        growl: 0.12,
        chorus: 0.15,
        eq: [-8.0, -3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
        reverb_mix: 0.07,
        reverb_size: 0.5,
        ..HUMAN
    }),
    preset("Hantu", "lampir", "Nenek Lampir", "Tua, melengking", Params {
        target_hz: 235.0,
        formant: 1.5,
        range: 1.6,
        growl: 0.4,
        vibrato: 0.9,
        breath: 0.2,
        eq: [-4.0, -2.0, 0.0, 5.0, 4.0, 0.0, 0.0, 0.0],
        reverb_mix: 0.08,
        reverb_size: 0.5,
        ..HUMAN
    }),
    preset("Jagoan", "topeng", "Topeng Hitam", "Napas berat di balik helm", Params {
        target_hz: 78.0,
        formant: -4.0,
        range: 0.6,
        helmet: 0.8,
        low_cut: 90.0,
        high_cut: 5000.0,
        drive: 0.15,
        chorus: 0.25,
        eq: [0.0, 3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
        gain_db: 2.0,
        reverb_mix: 0.07,
        reverb_size: 0.3,
        ..HUMAN
    }),
    preset("Jagoan", "ksatria", "Ksatria Malam", "Serak, mengancam", Params {
        target_hz: 85.0,
        formant: -2.8,
        range: 0.7,
        growl: 0.5,
        breath: 0.35,
        drive: 0.25,
        level: 0.7,
        ..HUMAN
    }),
    preset("Jagoan", "pahlawan", "Pahlawan", "Tegas, hangat", Params {
        target_hz: 108.0,
        formant: -3.2,
        range: 1.25,
        level: 0.7,
        eq: [2.0, 1.0, 0.0, 0.0, 1.5, 4.0, 1.0, 0.0],
        ..HUMAN
    }),
    preset("Jagoan", "dewa", "Dewa Petir", "Menggelegar", Params {
        target_hz: 92.0,
        formant: -3.5,
        range: 1.3,
        drive: 0.1,
        eq: [4.0, 3.0, 0.0, 0.0, 1.0, 3.0, 0.0, 0.0],
        reverb_mix: 0.14,
        reverb_size: 0.75,
        ..HUMAN
    }),
    preset("Jagoan", "raja", "Raja Iblis", "Jahat, berwibawa", Params {
        target_hz: 75.0,
        formant: -5.0,
        range: 1.1,
        growl: 0.25,
        chorus: 0.4,
        echo_ms: 160.0,
        echo_mix: 0.12,
        gain_db: 2.0,
        reverb_mix: 0.12,
        reverb_size: 0.8,
        ..HUMAN
    }),
    preset("Anime & game", "anime", "Gadis Anime", "Manis, manja", Params {
        target_hz: 300.0,
        formant: 4.2,
        range: 1.45,
        breath: 0.3,
        eq: [-4.0, 0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0],
        ..HUMAN
    }),
    preset("Anime & game", "dingin", "Gadis Dingin", "Tenang, datar", Params {
        target_hz: 225.0,
        formant: 3.2,
        range: 0.55,
        breath: 0.35,
        eq: [0.0, 1.0, 0.0, 0.0, -1.0, -3.0, 0.0, 1.0],
        ..HUMAN
    }),
    preset("Anime & game", "pangeran", "Pangeran", "Cowok anime, lembut", Params {
        target_hz: 150.0,
        formant: -0.5,
        range: 1.2,
        breath: 0.25,
        ..HUMAN
    }),
    preset("Anime & game", "goblin", "Goblin", "Licik, sengau", Params {
        target_hz: 190.0,
        formant: 4.5,
        range: 1.6,
        growl: 0.45,
        drive: 0.15,
        eq: [-6.0, -3.0, 0.0, 5.0, 4.0, 0.0, 0.0, 0.0],
        ..HUMAN
    }),
    preset("Anime & game", "perang", "Robot Perang", "Logam, besar", Params {
        robot_hz: 70.0,
        formant: -4.0,
        ring_hz: 45.0,
        ring_mix: 0.35,
        drive: 0.35,
        chorus: 0.4,
        gain_db: 3.0,
        reverb_mix: 0.08,
        reverb_size: 0.5,
        ..N
    }),
    preset("Anime & game", "komentator", "Komentator", "Pertandingan di arena", Params {
        target_hz: 130.0,
        formant: -1.5,
        range: 1.5,
        low_cut: 200.0,
        high_cut: 6500.0,
        drive: 0.2,
        level: 1.0,
        echo_ms: 180.0,
        echo_mix: 0.2,
        gain_db: 2.5,
        reverb_mix: 0.1,
        reverb_size: 0.7,
        ..HUMAN
    }),
    preset("Karakter", "bocil", "Bocil", "Anak kecil", Params {
        target_hz: 300.0,
        formant: 5.5,
        range: 1.3,
        breath: 0.1,
        eq: [-8.0, -3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
        ..HUMAN
    }),
    preset("Karakter", "tupai", "Tupai", "Kartun", Params { pitch: 12.0, formant: 8.0, ..N }),
    preset("Karakter", "mbah", "Mbah Sakti", "Sesepuh di pengeras suara", Params {
        target_hz: 92.0,
        formant: -1.5,
        range: 0.9,
        growl: 0.35,
        vibrato: 0.5,
        breath: 0.25,
        low_cut: 250.0,
        high_cut: 4500.0,
        drive: 0.2,
        echo_ms: 230.0,
        echo_mix: 0.3,
        gain_db: 3.0,
        reverb_mix: 0.12,
        reverb_size: 0.65,
        ..HUMAN
    }),
    preset("Karakter", "samaran", "Samaran", "Sulit dikenali", Params {
        target_hz: 100.0,
        formant: 2.5,
        range: 0.5,
        ..HUMAN
    }),
    preset("Karakter", "robot", "Robot", "Datar, mesin", Params {
        robot_hz: 110.0,
        chorus: 0.3,
        ..N
    }),
    preset("Karakter", "alien", "Alien", "Bergetar", Params {
        pitch: 4.0,
        formant: 5.0,
        ring_hz: 70.0,
        ring_mix: 0.6,
        chorus: 0.5,
        ..N
    }),
    preset("Karakter", "bisikan", "Bisikan", "Tanpa nada", Params {
        whisper: 1.0,
        low_cut: 250.0,
        ..N
    }),
    preset("Suasana", "asli", "Asli", "Tanpa efek", N),
    preset("Suasana", "ht", "Radio HT", "Sempit, kasar", Params {
        low_cut: 500.0,
        high_cut: 2800.0,
        drive: 0.7,
        ..N
    }),
    preset("Suasana", "telepon", "Telepon", "Jadul", Params {
        low_cut: 300.0,
        high_cut: 3400.0,
        drive: 0.15,
        ..N
    }),
    preset("Suasana", "gua", "Gua", "Bergema", Params {
        echo_ms: 210.0,
        echo_mix: 0.35,
        reverb_mix: 0.4,
        reverb_size: 0.85,
        ..N
    }),
    preset("Suasana", "stadion", "Stadion", "Pengeras suara", Params {
        low_cut: 180.0,
        high_cut: 6000.0,
        echo_ms: 340.0,
        echo_mix: 0.45,
        reverb_mix: 0.25,
        reverb_size: 0.7,
        ..N
    }),
];
