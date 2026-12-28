//! Takes speech apart into melody, mouth shape and breath, and puts it together
//! again with a different melody and mouth. Unlike copying pieces of the wave
//! this keeps sounding human when the pitch moves by an octave.
//!
//! The mouth shape is measured the way CheapTrick does it (M. Morise, 2015): a
//! window of three pitch periods, smoothed until the harmonics are gone.

use crate::fx::Biquad;
use crate::params::Params;
use crate::pitch::{PitchDetector, MIN_HZ};
use crate::speaker::Speaker;
use rustfft::{num_complex::Complex32 as C, Fft, FftPlanner};
use std::f32::consts::{PI, TAU};
use std::sync::Arc;

const SIZE: usize = 1 << 14;
const MASK: usize = SIZE - 1;
const N: usize = 2048;
const HALF: usize = N / 2;
/// Upper edges in Hz of the bands in which breath is measured.
const BANDS: [f32; 6] = [1000.0, 2000.0, 3500.0, 5500.0, 8000.0, 12000.0];
/// Pitch frames remembered; far more than the delay needs.
const FRAMES: usize = 32;
/// Speed of the vibrato, that of an old or trembling voice.
const VIBRATO_HZ: f32 = 5.6;

/// Share of the formant setting to apply. The setting suits a speaker about an
/// octave from the target; someone who already sounds close needs less of it.
pub fn formant_part(base_hz: f32, target_hz: f32, formant: f32) -> f32 {
    let distance = 12.0 * (target_hz / base_hz).log2() * formant.signum();
    (0.35 + 0.065 * distance).clamp(0.2, 1.1)
}

pub struct Vocoder {
    sr: f32,
    input: Vec<f32>,
    out: Vec<f32>,
    steady: Biquad,
    /// Samples received so far; `out` lags behind by `latency`.
    n: i64,
    latency: i64,
    detector: PitchDetector,
    /// Centre and period of the latest pitch frames, oldest first.
    track: [(i64, Option<f32>); FRAMES],
    pub speaker: Speaker,
    /// Where the next pulse goes.
    next: f64,
    /// Length of the next piece of a consonant.
    piece: f64,
    after_voiced: bool,
    vibrato: f32,
    odd: bool,
    rng: u32,
    fwd: Arc<dyn Fft<f32>>,
    inv: Arc<dyn Fft<f32>>,
    scratch: Vec<C>,
    a: Vec<C>,
    b: Vec<C>,
    /// Log power of the mouth, and running sum of the measured power.
    mouth: Vec<f32>,
    sum: Vec<f32>,
    /// Share of noise per band, 0..1, and when it was last measured.
    breath: [f32; BANDS.len()],
    heard: f64,
}

impl Vocoder {
    pub fn new(sr: f32) -> Self {
        let max_period = (sr / MIN_HZ).ceil();
        let hop = sr * 0.005;
        // The pitch of a moment is known one window later. Then come the frame
        // the median waits for, the one the smoothing waits for, and the time
        // until the next frame.
        let latency = (max_period + 3.0 * hop) as i64 + 8;
        let mut plan = FftPlanner::new();
        let (fwd, inv) = (plan.plan_fft_forward(N), plan.plan_fft_inverse(N));
        let scratch = fwd.get_inplace_scratch_len().max(inv.get_inplace_scratch_len());
        Self {
            sr,
            input: vec![0.0; SIZE],
            out: vec![0.0; SIZE],
            steady: Biquad::highpass(sr, 20.0),
            n: 0,
            latency,
            detector: PitchDetector::new(sr),
            track: [(i64::MIN, None); FRAMES],
            speaker: Speaker::default(),
            next: 0.0,
            piece: hop as f64,
            after_voiced: false,
            vibrato: 0.0,
            odd: false,
            rng: 0x9E37_79B9,
            fwd,
            inv,
            scratch: vec![C::default(); scratch],
            a: vec![C::default(); N],
            b: vec![C::default(); N],
            mouth: vec![0.0; HALF + 1],
            sum: vec![0.0; HALF + 2],
            breath: [0.3; BANDS.len()],
            heard: 0.0,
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
            self.follow();
        }
        while self.next as i64 + self.latency <= self.n {
            self.speak(p);
        }
        let o = self.n - self.latency;
        if o < 0 {
            return 0.0;
        }
        // Pulses all point the same way; without this they push the speaker out.
        self.steady.run(std::mem::take(&mut self.out[o as usize & MASK]))
    }

    /// Adds a pitch frame to the track.
    fn follow(&mut self) {
        if let Some(hz) = self.detector.hz() {
            self.speaker.hear(hz);
        }
        self.track.rotate_left(1);
        let centre = (self.n - self.detector.age() as i64).max(self.track[FRAMES - 2].0.saturating_add(1));
        self.track[FRAMES - 1] = (centre, self.detector.period);
        // Small errors in the pitch are heard as roughness, so smooth them.
        let near = |a: f32, b: f32| (a / b).log2().abs() < 0.2;
        if let [(_, Some(a)), (_, Some(b)), (_, Some(c))] = self.track[FRAMES - 3..] {
            if near(a, b) && near(b, c) {
                self.track[FRAMES - 2].1 = Some(0.25 * a + 0.5 * b + 0.25 * c);
            }
        }
    }

    /// Pitch period of the input at `t`, `None` where it is not voiced.
    fn period_at(&self, t: f64) -> Option<f32> {
        let i = self.track.iter().rposition(|f| f.0 as f64 <= t)?;
        let (a, pa) = self.track[i];
        let Some(&(b, pb)) = self.track.get(i + 1) else { return pa };
        let s = ((t - a as f64) / (b as f64 - a as f64)) as f32;
        match (pa, pb) {
            (Some(x), Some(y)) if (x / y).log2().abs() < 0.3 => Some(x + (y - x) * s),
            _ if s < 0.5 => pa,
            _ => pb,
        }
    }

    /// Pitch and formant ratios for a moment spoken at `hz`.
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

    /// Adds the next piece of speech at `self.next`.
    fn speak(&mut self, p: &Params) {
        let t = self.next;
        let period = self.period_at(t);
        let (hz, formant) = self.plan(self.sr / period.unwrap_or(self.sr / 150.0), p);
        let spacing = if let Some(period) = period {
            let hz = if p.robot_hz > 0.0 { p.robot_hz } else { hz };
            let hz = hz * 2f32.powf(p.vibrato * (TAU * self.vibrato).sin() / 12.0);
            let spacing = (self.sr / hz).clamp(32.0, 1500.0);
            self.voiced(t, period, spacing, formant, p);
            spacing
        } else {
            let rise = self.piece;
            self.unvoiced(t, rise, formant as f64);
            rise as f32
        };
        self.after_voiced = period.is_some();
        self.vibrato = (self.vibrato + spacing * VIBRATO_HZ / self.sr).fract();
        self.next = t + spacing as f64;
    }

    /// Consonants keep their own wave, only read faster or slower. The piece
    /// starts at `t`, since everything before that has already been played, and
    /// peaks after `rise` samples, where the next one starts.
    fn unvoiced(&mut self, t: f64, rise: f64, formant: f64) {
        // Pieces of even length would make a hiss buzz.
        self.piece = self.sr as f64 * (0.004 + 0.003 * self.rand() as f64);
        let fall = self.piece;
        // Where pieces no longer line up, their powers add and not their waves.
        let loose = ((formant - 1.0).abs() * rise / (self.sr as f64 * 0.0003)).min(1.0);
        let peak = t + rise;
        for k in t.ceil() as i64..=(peak + fall).floor() as i64 {
            let tau = k as f64 - peak;
            let side = if tau < 0.0 { rise } else { fall };
            let w = (0.5 + 0.5 * (std::f64::consts::PI * tau / side).cos()).max(0.0);
            let w = w + (w.sqrt() - w) * loose;
            self.out[k as usize & MASK] += self.read(peak + tau * formant) * w as f32;
        }
    }

    /// One pulse of the voice, with the breath up to the next one, shaped by the mouth.
    fn voiced(&mut self, t: f64, period: f32, spacing: f32, formant: f32, p: &Params) {
        // Breath changes slowly, and high voices have more pulses than it needs.
        if t - self.heard >= self.sr as f64 * 0.0045 {
            self.heard = t;
            self.measure_breath(t, period);
        }
        let noise = spacing.round() as usize;
        self.measure_mouth(t, period, formant, noise);

        // Growling: every other pulse comes late and weak, as when the false
        // vocal folds join in, and none is quite like the one before.
        self.odd = !self.odd;
        let g = p.growl;
        let (mut late, mut loud) = (0.0, 1.0);
        if g > 0.0 {
            let (u, v) = (self.rand() - 0.5, self.rand() - 0.5);
            let odd = if self.odd { 1.0 } else { 0.0 };
            late = g * spacing * (0.14 * odd + 0.06 * u);
            loud = (1.0 + 0.3 * g - 0.75 * g * odd) * (1.0 + 0.5 * g * v);
        }

        let bin = self.sr / N as f32;
        let start = t.floor() as i64;
        let lag = (t - start as f64) as f32 + late;
        let pulse = spacing.sqrt() * loud;
        for k in 0..=HALF {
            let hz = k as f32 * bin;
            let added = p.breath * ((hz - 1000.0) / 3500.0).clamp(0.0, 1.0) + 0.25 * g;
            let own = self.breath_at(hz);
            let share = (own + (1.0 - own) * added).max(p.whisper).min(1.0);
            let turn = C::from_polar(pulse * (1.0 - share).sqrt(), -TAU * k as f32 * lag / N as f32);
            let mouth = C::from_polar(self.a[k].re.exp(), self.a[k].im);
            let v = mouth * (turn + self.b[k] * share.sqrt());
            self.b[k] = v;
            if k > 0 && k < HALF {
                self.b[N - k] = v.conj();
            }
        }
        self.b[0].im = 0.0;
        self.b[HALF].im = 0.0;
        self.inv.process_with_scratch(&mut self.b, &mut self.scratch);
        for k in 0..N {
            // The tail fades so its end does not click.
            let w = ((N - k) as f32 / 256.0).min(1.0) / N as f32;
            self.out[(start + k as i64) as usize & MASK] += self.b[k].re * w;
        }
    }

    /// Share of noise in the voice at `hz`, between the middles of the bands.
    fn breath_at(&self, hz: f32) -> f32 {
        // Even a clean voice changes a little from one period to the next.
        let share = |b: f32| (b - 0.3).max(0.0);
        let (mut low, mut last) = (0.0, (0.0, 0.0));
        for (&edge, &b) in BANDS.iter().zip(&self.breath) {
            let here = ((low + edge) / 2.0, share(b));
            if hz < here.0 {
                return last.1 + (here.1 - last.1) * (hz - last.0) / (here.0 - last.0);
            }
            (low, last) = (edge, here);
        }
        last.1
    }

    /// Breath is what differs between one pitch period and the next.
    fn measure_breath(&mut self, t: f64, period: f32) {
        let h = period.min(HALF as f32 - 2.0);
        self.a.fill(C::default());
        for k in HALF - h as usize..=HALF + h as usize {
            let tau = k as f32 - HALF as f32;
            let w = 0.5 + 0.5 * (PI * tau / h).cos();
            let c = t + tau as f64;
            // Two real signals in one transform.
            self.a[k] = C::new(self.read(c - 0.5 * period as f64), self.read(c + 0.5 * period as f64)) * w;
        }
        self.fwd.process_with_scratch(&mut self.a, &mut self.scratch);
        let bin = self.sr / N as f32;
        let mut low = 1;
        for (i, &edge) in BANDS.iter().enumerate() {
            let high = ((edge / bin) as usize).min(HALF - 1);
            if high <= low {
                continue;
            }
            let (mut px, mut py) = (1e-12f32, 1e-12f32);
            for k in low..high {
                let (x, y) = apart(self.a[k], self.a[N - k]);
                self.b[k] = x * y.conj();
                px += x.norm_sqr();
                py += y.norm_sqr();
            }
            // The period is only known to a percent or so, which is a lot for
            // the highs: take the shift at which the two agree best.
            let reach = (period * 0.02).ceil() as i32;
            let mut best = 0.0f32;
            for d in (-reach..=reach).step_by(if edge > 4000.0 { 1 } else { 2 }) {
                let step = C::from_polar(1.0, TAU * d as f32 / N as f32);
                let mut turn = C::from_polar(1.0, TAU * (d * low as i32) as f32 / N as f32);
                let mut sum = C::default();
                for v in &self.b[low..high] {
                    sum += v * turn;
                    turn *= step;
                }
                best = best.max(sum.norm());
            }
            // A few independent bins agree by chance; take that off.
            let free = ((high - low) as f32 * h / N as f32).max(1.0);
            let chance = (0.5 / free).sqrt().min(0.6);
            let same = ((best / (px * py).sqrt() - chance) / (1.0 - chance)).clamp(0.0, 1.0);
            self.breath[i] += (1.0 - same - self.breath[i]) * 0.4;
            low = high;
        }
    }

    /// Leaves the mouth as a filter in `a` (log amplitude and phase) and the
    /// spectrum of `noise` samples of white noise in `b`.
    fn measure_mouth(&mut self, t: f64, period: f32, formant: f32, noise: usize) {
        let h = (1.5 * period).min(HALF as f32 - 2.0);
        let c = t.round() as i64 - HALF as i64;
        let window = |k: usize| {
            let tau = k as f32 - HALF as f32;
            if tau.abs() < h { 0.5 + 0.5 * (PI * tau / h).cos() } else { 0.0 }
        };
        let (mut mean, mut area, mut power) = (0.0f32, 0.0f32, 0.0f32);
        for k in 0..N {
            let w = window(k);
            self.a[k].re = if w > 0.0 { self.at(c + k as i64) * w } else { 0.0 };
            mean += self.a[k].re;
            area += w;
            power += w * w;
        }
        let (dc, scale) = (mean / area, 1.0 / power.sqrt());
        for k in 0..N {
            let hiss = if k < noise {
                let (u, v) = (self.rand().max(1e-9), self.rand());
                (-2.0 * u.ln()).sqrt() * (TAU * v).cos()
            } else {
                0.0
            };
            self.a[k] = C::new((self.a[k].re - dc * window(k)) * scale, hiss);
        }
        self.fwd.process_with_scratch(&mut self.a, &mut self.scratch);

        // Power, summed up so that averages over any range are cheap.
        let f0 = N as f32 / period; // in bins
        self.sum[0] = 0.0;
        for k in 0..=HALF {
            let (x, noise) = apart(self.a[k], self.a[(N - k) % N]);
            self.b[k] = noise;
            self.a[k].re = x.norm_sqr();
            self.sum[k + 1] = self.sum[k] + x.norm_sqr();
        }
        // Below the pitch there is nothing to measure: mirror what is above it.
        let mut extra = 0.0;
        for k in 0..=HALF {
            let q = f0 - k as f32;
            if q > 0.0 {
                let i = (q as usize).min(HALF - 1);
                let p = |i: usize| self.a[i].re;
                extra += p(i) + (p(i + 1) - p(i)) * q.fract();
            }
            self.sum[k + 1] += extra;
        }

        // Average over two thirds of the pitch, move the formants, and take the
        // logarithm. A little of the previous pulse keeps it steady.
        let r = f0 / 3.0;
        let old = if self.after_voiced { 0.4 } else { 0.0 };
        for k in 0..=HALF {
            let q = (k as f32 / formant).min(HALF as f32 - r);
            let v = (self.total(q + r) - self.total(q - r)) / (2.0 * r);
            let v = (v.max(0.0) + 1e-10).ln();
            self.mouth[k] = v + (self.mouth[k] - v) * old;
            self.a[k] = C::new(self.mouth[k], 0.0);
            if k > 0 && k < HALF {
                self.a[N - k] = self.a[k];
            }
        }
        // Take what is left of the harmonics out of the logarithm, and fold
        // it so that the filter answers after the pulse, not before.
        self.inv.process_with_scratch(&mut self.a, &mut self.scratch);
        for (k, v) in self.a.iter_mut().enumerate() {
            let fold = if k == 0 || k == HALF { 0.5 } else if k < HALF { 1.0 } else { 0.0 };
            let q = k as f32 * f0 * formant / N as f32; // time in pitch periods
            let sinc = if k == 0 { 1.0 } else { (PI * q).sin() / (PI * q) };
            let lift = sinc * (1.3 - 0.3 * (TAU * q).cos());
            *v = C::new(v.re * lift * fold / N as f32, 0.0);
        }
        self.fwd.process_with_scratch(&mut self.a, &mut self.scratch);
    }

    /// Power from bin 0 up to `q`, even around zero.
    fn total(&self, q: f32) -> f32 {
        let e = q.abs() + 0.5;
        let i = (e as usize).min(HALF);
        let v = self.sum[i] + (self.sum[i + 1] - self.sum[i]) * (e - i as f32).min(1.0) - 0.5 * self.sum[1];
        v * q.signum()
    }
}

/// Splits the transform of `x + iy` back into those of the real `x` and `y`,
/// given the bin and the one mirrored to it.
fn apart(v: C, mirror: C) -> (C, C) {
    let m = mirror.conj();
    ((v + m) * 0.5, (v - m) * C::new(0.0, -0.5))
}
