//! Voice settings and the built-in presets.

/// Number of values in the flat array used to hand [`Params`] to Kotlin.
pub const PARAM_COUNT: usize = 15;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Params {
    /// Pitch shift in semitones.
    pub pitch: f32,
    /// Formant (vocal tract) shift in semitones, independent of pitch.
    pub formant: f32,
    /// Fixed pitch in Hz for the robot voice; 0 follows the speaker.
    pub robot_hz: f32,
    /// 0 = normal voice, 1 = fully whispered.
    pub whisper: f32,
    /// Ring modulator frequency in Hz; 0 = off.
    pub ring_hz: f32,
    pub ring_mix: f32,
    /// High-pass and low-pass corner in Hz; 0 = off.
    pub low_cut: f32,
    pub high_cut: f32,
    /// Saturation, 0..1.
    pub drive: f32,
    /// Chorus depth, 0..1.
    pub chorus: f32,
    pub echo_ms: f32,
    pub echo_mix: f32,
    pub reverb_mix: f32,
    pub reverb_size: f32,
    pub gain_db: f32,
}

impl Params {
    pub const NEUTRAL: Params = Params {
        pitch: 0.0,
        formant: 0.0,
        robot_hz: 0.0,
        whisper: 0.0,
        ring_hz: 0.0,
        ring_mix: 0.0,
        low_cut: 0.0,
        high_cut: 0.0,
        drive: 0.0,
        chorus: 0.0,
        echo_ms: 0.0,
        echo_mix: 0.0,
        reverb_mix: 0.0,
        reverb_size: 0.5,
        gain_db: 0.0,
    };

    pub fn to_array(self) -> [f32; PARAM_COUNT] {
        [
            self.pitch,
            self.formant,
            self.robot_hz,
            self.whisper,
            self.ring_hz,
            self.ring_mix,
            self.low_cut,
            self.high_cut,
            self.drive,
            self.chorus,
            self.echo_ms,
            self.echo_mix,
            self.reverb_mix,
            self.reverb_size,
            self.gain_db,
        ]
    }

    /// Missing or non-finite values fall back to neutral; everything is clamped.
    pub fn from_slice(v: &[f32]) -> Params {
        let n = Params::NEUTRAL.to_array();
        let g = |i: usize, lo: f32, hi: f32| {
            let x = v.get(i).copied().filter(|x| x.is_finite()).unwrap_or(n[i]);
            x.clamp(lo, hi)
        };
        Params {
            pitch: g(0, -12.0, 12.0),
            formant: g(1, -8.0, 8.0),
            robot_hz: match g(2, 0.0, 400.0) {
                x if x < 40.0 => 0.0,
                x => x,
            },
            whisper: g(3, 0.0, 1.0),
            ring_hz: g(4, 0.0, 2000.0),
            ring_mix: g(5, 0.0, 1.0),
            low_cut: g(6, 0.0, 4000.0),
            high_cut: g(7, 0.0, 20000.0),
            drive: g(8, 0.0, 1.0),
            chorus: g(9, 0.0, 1.0),
            echo_ms: g(10, 0.0, 900.0),
            echo_mix: g(11, 0.0, 0.8),
            reverb_mix: g(12, 0.0, 1.0),
            reverb_size: g(13, 0.0, 1.0),
            gain_db: g(14, -24.0, 24.0),
        }
    }
}

pub struct Preset {
    pub id: &'static str,
    pub name: &'static str,
    pub params: Params,
}

const N: Params = Params::NEUTRAL;

pub const PRESETS: &[Preset] = &[
    Preset { id: "asli", name: "Asli", params: N },
    Preset { id: "cewek", name: "Cewek", params: Params { pitch: 7.0, formant: 2.5, ..N } },
    Preset { id: "cowok", name: "Cowok", params: Params { pitch: -7.0, formant: -2.5, ..N } },
    Preset { id: "bocil", name: "Bocil", params: Params { pitch: 10.0, formant: 4.5, ..N } },
    Preset { id: "tupai", name: "Tupai", params: Params { pitch: 12.0, formant: 8.0, ..N } },
    Preset { id: "samaran", name: "Samaran", params: Params { pitch: -5.0, formant: 2.0, ..N } },
    Preset {
        id: "monster",
        name: "Monster",
        params: Params { pitch: -10.0, formant: -5.5, drive: 0.25, reverb_mix: 0.12, ..N },
    },
    Preset {
        id: "robot",
        name: "Robot",
        params: Params { robot_hz: 110.0, chorus: 0.3, ..N },
    },
    Preset {
        id: "alien",
        name: "Alien",
        params: Params { pitch: 4.0, formant: 5.0, ring_hz: 70.0, ring_mix: 0.6, chorus: 0.5, ..N },
    },
    Preset { id: "bisikan", name: "Bisikan", params: Params { whisper: 1.0, low_cut: 250.0, ..N } },
    Preset {
        id: "ht",
        name: "Radio HT",
        params: Params { low_cut: 500.0, high_cut: 2800.0, drive: 0.7, ..N },
    },
    Preset {
        id: "telepon",
        name: "Telepon",
        params: Params { low_cut: 300.0, high_cut: 3400.0, drive: 0.15, ..N },
    },
    Preset {
        id: "gua",
        name: "Gua",
        params: Params { echo_ms: 210.0, echo_mix: 0.35, reverb_mix: 0.4, reverb_size: 0.85, ..N },
    },
    Preset {
        id: "stadion",
        name: "Stadion",
        params: Params {
            low_cut: 180.0,
            high_cut: 6000.0,
            echo_ms: 340.0,
            echo_mix: 0.45,
            reverb_mix: 0.25,
            reverb_size: 0.7,
            ..N
        },
    },
];
