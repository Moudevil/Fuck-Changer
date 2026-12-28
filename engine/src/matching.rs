//! Builds voice settings that move one speaker towards another.
//!
//! This compares pitch, liveliness and average spectrum. It gets the register
//! and colour close; it does not copy a person's identity or accent.

use crate::fx::Biquad;
use crate::params::{Params, EQ_HZ};
use crate::pitch::PitchDetector;
use crate::vocoder::formant_part;

const BANDS: usize = 36;
const LOWEST: f32 = 200.0;
const PER_OCTAVE: f32 = 6.0;
/// Bands between about 400 Hz and 5 kHz, where formants show.
const FORMANTS: std::ops::Range<usize> = 6..28;
pub const PRINT_LEN: usize = 2 + BANDS;

/// Summary of a voice.
#[derive(Clone, Debug)]
pub struct Print {
    pub hz: f32,
    /// Median distance from `hz` in semitones.
    pub spread: f32,
    /// Average spectrum in dB, sixth-octave bands from 200 Hz.
    bands: [f32; BANDS],
}

fn median(v: &mut [f32]) -> f32 {
    v.sort_by(f32::total_cmp);
    v[v.len() / 2]
}

/// Median pitch of a recording, if there is enough voice in it.
pub fn usual_pitch(sr: u32, x: &[f32]) -> Option<f32> {
    let mut d = PitchDetector::new(sr as f32);
    let mut hz = Vec::new();
    for &v in x {
        d.push(v);
        if d.take_frame() {
            hz.extend(d.hz());
        }
    }
    (hz.len() >= 20).then(|| median(&mut hz))
}

impl Print {
    /// Needs at least a second of voiced speech.
    pub fn of(sr: u32, x: &[f32]) -> Option<Print> {
        let sr = sr as f32;
        let mut d = PitchDetector::new(sr);
        let mut hz = Vec::new();
        let mut voiced = Vec::with_capacity(x.len());
        for &v in x {
            d.push(v);
            if d.take_frame() {
                hz.extend(d.hz());
            }
            if d.period.is_some() {
                voiced.push(v);
            }
        }
        if hz.len() < 200 {
            return None;
        }
        let mid = median(&mut hz);
        let mut off: Vec<f32> = hz.iter().map(|h| (12.0 * (h / mid).log2()).abs()).collect();
        let bands = std::array::from_fn(|i| {
            let f = LOWEST * 2f32.powf(i as f32 / PER_OCTAVE);
            if f > sr * 0.45 {
                return -100.0;
            }
            let mut bp = Biquad::bandpass(sr, f, 6.0);
            let e: f64 = voiced.iter().map(|&v| (bp.run(v) as f64).powi(2)).sum();
            10.0 * (e / voiced.len() as f64 + 1e-12).log10() as f32
        });
        Some(Print { hz: mid, spread: median(&mut off), bands })
    }

    pub fn to_vec(&self) -> Vec<f32> {
        [self.hz, self.spread].into_iter().chain(self.bands).collect()
    }

    pub fn from_slice(v: &[f32]) -> Option<Print> {
        if v.len() != PRINT_LEN || v.iter().any(|x| !x.is_finite()) || v[0] <= 0.0 {
            return None;
        }
        Some(Print { hz: v[0], spread: v[1], bands: v[2..].try_into().ok()? })
    }

    /// Half-octave smoothing hides single harmonics.
    fn smooth(&self) -> [f32; BANDS] {
        std::array::from_fn(|i| {
            let (mut sum, mut w) = (0.0, 0.0);
            for k in -3i32..=3 {
                let j = (i as i32 + k).clamp(0, BANDS as i32 - 1) as usize;
                let g = 4.0 - k.abs() as f32;
                sum += self.bands[j] * g;
                w += g;
            }
            sum / w
        })
    }
}

fn at(b: &[f32; BANDS], i: f32) -> f32 {
    let i = i.clamp(0.0, (BANDS - 1) as f32);
    let k = (i as usize).min(BANDS - 2);
    b[k] + (b[k + 1] - b[k]) * (i - k as f32)
}

/// Settings that make `from` sound closer to `to`.
pub fn match_voice(from: &Print, to: &Print) -> Params {
    let (a, b) = (from.smooth(), to.smooth());
    let semitones = 12.0 * (to.hz / from.hz).log2();

    // Slide one spectrum along the other. Different sentences blur the answer,
    // so lean on what is typical: about 1 st of formant per 4 st of pitch.
    let typical = (semitones * 0.25).clamp(-4.0, 4.0);
    let cost = |st: f32| {
        let shift = st / 12.0 * PER_OCTAVE;
        let n = FORMANTS.len() as f32;
        let d: Vec<f32> = FORMANTS.map(|i| at(&a, i as f32 - shift) - b[i]).collect();
        // Remove level and tilt; the equaliser takes care of those.
        let mean = d.iter().sum::<f32>() / n;
        let mid = (n - 1.0) / 2.0;
        let (mut xy, mut xx) = (0.0, 0.0);
        for (i, v) in d.iter().enumerate() {
            let x = i as f32 - mid;
            xy += x * (v - mean);
            xx += x * x;
        }
        let tilt = xy / xx;
        let err = d.iter().enumerate().map(|(i, v)| (v - mean - tilt * (i as f32 - mid)).powi(2));
        err.sum::<f32>() / n + 0.4 * (st - typical).powi(2)
    };
    let formant = (-24..=24)
        .map(|i| i as f32 * 0.25)
        .min_by(|x, y| cost(*x).total_cmp(&cost(*y)))
        .unwrap_or(0.0);

    let shift = formant / 12.0 * PER_OCTAVE;
    let mut eq = EQ_HZ.map(|f| {
        let i = (f / LOWEST).log2() * PER_OCTAVE;
        let (x, y) = (at(&a, i - shift), at(&b, i));
        // A band one recording does not contain says nothing about the voice.
        (x > -75.0 && y > -75.0).then_some(y - x)
    });
    let known: Vec<f32> = eq.iter().flatten().copied().collect();
    let mean = known.iter().sum::<f32>() / known.len().max(1) as f32;
    for v in eq.iter_mut().flatten() {
        *v = ((*v - mean) * 0.7).clamp(-8.0, 8.0);
    }

    let part = formant_part(from.hz, to.hz, formant);
    let mut p = Params {
        target_hz: to.hz,
        range: (to.spread / from.spread.max(0.3)).clamp(0.6, 1.6),
        formant: formant / part,
        breath: if to.hz > 160.0 { 0.2 } else { 0.0 },
        level: 0.5,
        eq: eq.map(|v| v.unwrap_or(0.0)),
        ..Params::NEUTRAL
    };
    p = Params::from_slice(&p.to_array());
    p
}
