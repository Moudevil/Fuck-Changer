//! Pitch-synchronous overlap-add. Each grain holds roughly one glottal pulse.
//! Changing how far apart grains are placed moves the pitch; changing how fast
//! a grain is read moves the formants, so the two are independent.

use crate::params::Params;
use crate::pitch::{PitchDetector, MIN_HZ};
use crate::speaker::Speaker;
use std::collections::VecDeque;

const SIZE: usize = 1 << 14;
const MASK: usize = SIZE - 1;

#[derive(Clone, Copy)]
struct Mark {
    pos: f64,
    period: f32,
    voiced: bool,
}

/// Share of the formant setting to apply. The setting suits a speaker about an
/// octave from the target; someone who already sounds close needs less of it.
pub fn formant_part(base_hz: f32, target_hz: f32, formant: f32) -> f32 {
    let distance = 12.0 * (target_hz / base_hz).log2() * formant.signum();
    (0.35 + 0.065 * distance).clamp(0.2, 1.1)
}

pub struct Psola {
    sr: f32,
    input: Vec<f32>,
    out: Vec<f32>,
    /// Samples received so far; `out` lags behind by `latency`.
    n: i64,
    latency: i64,
    lookahead: i64,
    max_period: f32,
    unvoiced_period: f32,
    max_half_out: f32,
    marks: VecDeque<Mark>,
    next_grain: f64,
    detector: PitchDetector,
    pub speaker: Speaker,
    rng: u32,
}

impl Psola {
    pub fn new(sr: f32) -> Self {
        let max_period = (sr / MIN_HZ).ceil();
        let max_half_out = (max_period * 1.35).ceil();
        let lookahead = max_period as i64 + 4;
        let unvoiced_period = sr * 0.006;
        let mut marks = VecDeque::with_capacity(256);
        marks.push_back(Mark { pos: 0.0, period: unvoiced_period, voiced: false });
        Self {
            sr,
            input: vec![0.0; SIZE],
            out: vec![0.0; SIZE],
            n: 0,
            latency: lookahead + max_half_out as i64 + 4,
            lookahead,
            max_period,
            unvoiced_period,
            max_half_out,
            marks,
            next_grain: 0.0,
            detector: PitchDetector::new(sr),
            speaker: Speaker::default(),
            rng: 0x9E37_79B9,
        }
    }

    pub fn latency(&self) -> usize {
        self.latency as usize
    }

    pub fn detected_hz(&self) -> Option<f32> {
        self.detector.hz()
    }

    /// Uniform in 0..1.
    fn rand(&mut self) -> f32 {
        self.rng ^= self.rng << 13;
        self.rng ^= self.rng >> 17;
        self.rng ^= self.rng << 5;
        (self.rng >> 8) as f32 / (1u32 << 24) as f32
    }

    fn at(&self, i: i64) -> f32 {
        if i < 0 || i >= self.n {
            0.0
        } else {
            self.input[i as usize & MASK]
        }
    }

    /// 4-point Hermite interpolation.
    fn read(&self, pos: f64) -> f32 {
        let i = pos.floor();
        let t = (pos - i) as f32;
        let i = i as i64;
        let (a, b, c, d) = (self.at(i - 1), self.at(i), self.at(i + 1), self.at(i + 2));
        let c1 = 0.5 * (c - a);
        let c2 = a - 2.5 * b + 2.0 * c - 0.5 * d;
        let c3 = 0.5 * (d - a) + 1.5 * (b - c);
        ((c3 * t + c2) * t + c1) * t + b
    }

    pub fn run(&mut self, x: f32, p: &Params) -> f32 {
        self.input[self.n as usize & MASK] = x;
        self.n += 1;
        self.detector.push(x);
        if self.detector.take_frame() {
            if let Some(hz) = self.detector.hz() {
                self.speaker.hear(hz);
            }
        }
        self.extend_marks();
        while self.next_grain + self.lookahead as f64 <= self.n as f64 {
            self.place_grain(p);
        }
        let o = self.n - 1 - self.latency;
        if o < 0 {
            return 0.0;
        }
        std::mem::take(&mut self.out[o as usize & MASK])
    }

    fn extend_marks(&mut self) {
        loop {
            let last = *self.marks.back().unwrap();
            let voiced = self.detector.period;
            let t = voiced.unwrap_or(self.unvoiced_period);
            // Waiting a full window puts the mark at the centre of the pitch
            // analysis, so the first pulses of a word already count as voiced.
            if last.pos + 1.2 * t as f64 + self.max_period as f64 > self.n as f64 {
                return;
            }
            let pos = match voiced {
                Some(t) if last.voiced => self.align(last.pos, t),
                Some(t) => self.strongest(last.pos + 0.5 * t as f64, t),
                None => last.pos + t as f64,
            };
            self.marks.push_back(Mark { pos, period: t, voiced: voiced.is_some() });
            if self.marks.len() > 240 {
                self.marks.pop_front();
            }
        }
    }

    /// Start of voicing: centre the first grain on the largest peak.
    fn strongest(&self, from: f64, t: f32) -> f64 {
        let start = from as i64;
        (start..start + t as i64)
            .max_by(|&a, &b| self.at(a).abs().total_cmp(&self.at(b).abs()))
            .unwrap_or(start) as f64
    }

    /// The next mark sits one period on, where the wave best matches the last one.
    fn align(&self, last: f64, t: f32) -> f64 {
        let base = last.round() as i64;
        let half = (t * 0.5) as i64;
        let score = |c: i64| {
            let (mut ab, mut bb) = (0.0f32, 1e-9f32);
            let mut k = -half;
            while k <= half {
                let (a, b) = (self.at(base + k), self.at(c + k));
                ab += a * b;
                bb += b * b;
                k += 3;
            }
            ab / bb.sqrt()
        };
        let centre = base + t.round() as i64;
        let reach = (t * 0.2) as i64;
        let mut best = (centre, score(centre));
        for c in centre - reach..=centre + reach {
            let s = score(c);
            if s > best.1 {
                best = (c, s);
            }
        }
        best.0 as f64
    }

    /// Pitch and formant ratios for a grain spoken at `hz`.
    fn plan(&self, hz: f32, p: &Params) -> (f32, f32) {
        let shift = 2f32.powf(p.pitch / 12.0);
        let (Some(base), true) = (self.speaker.hz(), p.target_hz > 0.0) else {
            return (hz * shift, 2f32.powf(p.formant / 12.0));
        };
        // Move the speaker's usual pitch to the target, and scale how far they
        // stray from it.
        let stray = (hz / base).clamp(0.5, 2.0);
        let out = p.target_hz * stray.powf(p.range) * shift;
        let part = formant_part(base, p.target_hz, p.formant);
        (out, 2f32.powf(p.formant * part / 12.0))
    }

    fn place_grain(&mut self, p: &Params) {
        let t = self.next_grain;
        let at = self.marks.iter().rposition(|m| m.pos <= t).unwrap_or(0);
        let m = self.marks[at];
        let (out_hz, formant) = self.plan(self.sr / m.period, p);
        let whispering = p.whisper > 0.0 && (p.whisper >= 1.0 || self.rand() < p.whisper);

        let (spacing, half_out, gain);
        // Second grain to blend in, and its share.
        let mut blend: Option<(f64, f32)> = None;
        if whispering {
            // The same grains at random times and signs: a noise source that
            // keeps the spectral shape of the voice.
            let src = m.period.min(self.max_period);
            half_out = (src / formant).min(self.max_half_out);
            spacing = self.sr * 0.0025 * (0.4 + 1.2 * self.rand());
            let sign = if self.rand() < 0.5 { -1.0 } else { 1.0 };
            gain = sign * (self.sr * 0.0025 / half_out).sqrt() * 0.9;
        } else if m.voiced {
            half_out = (m.period / formant).min(self.max_half_out);
            spacing = self.sr / if p.robot_hz > 0.0 { p.robot_hz } else { out_hz };
            gain = (spacing / half_out).sqrt().clamp(0.5, 1.6);
            // Raising the pitch uses each pulse more than once. Gliding from
            // the previous pulse to this one keeps the copies from being
            // identical, which would sound metallic.
            if at > 0 && self.marks[at - 1].voiced {
                let a = ((t - m.pos) / m.period as f64).clamp(0.0, 1.0) as f32;
                blend = Some((self.marks[at - 1].pos, 1.0 - a));
            }
        } else {
            half_out = self.unvoiced_period;
            spacing = self.unvoiced_period;
            gain = 1.0;
        }

        let rate = formant.min(self.max_period / half_out) as f64;
        let h = half_out as f64;
        let first = (t - h).ceil() as i64;
        let last = (t + h).floor() as i64;
        for k in first..=last {
            if k < 0 {
                continue;
            }
            let tau = k as f64 - t;
            let w = 0.5 + 0.5 * (std::f64::consts::PI * tau / h).cos();
            let mut v = self.read(m.pos + tau * rate);
            if let Some((other, share)) = blend {
                v += (self.read(other + tau * rate) - v) * share;
            }
            self.out[k as usize & MASK] += v * w as f32 * gain;
        }
        self.next_grain = t + spacing.max(16.0) as f64;
    }
}
