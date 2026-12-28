//! Pitch detector: normalised square difference (McLeod) on a decimated signal.

use crate::fx::Biquad;

const DECIM: usize = 4;
pub const MIN_HZ: f32 = 70.0;
pub const MAX_HZ: f32 = 500.0;

pub struct PitchDetector {
    rate: f32,
    lp1: Biquad,
    lp2: Biquad,
    phase: usize,
    hist: Vec<f32>,
    pos: usize,
    hop: usize,
    since: usize,
    lag_min: usize,
    lag_max: usize,
    win: usize,
    frame: Vec<f32>,
    nsdf: Vec<f32>,
    recent: [f32; 3],
    /// Current period in full-rate samples, `None` while unvoiced.
    pub period: Option<f32>,
    fresh: bool,
}

impl PitchDetector {
    pub fn new(sample_rate: f32) -> Self {
        let rate = sample_rate / DECIM as f32;
        let lag_min = (rate / MAX_HZ).floor() as usize;
        let lag_max = (rate / MIN_HZ).ceil() as usize;
        let win = lag_max;
        Self {
            rate,
            lp1: Biquad::lowpass(sample_rate, 1100.0),
            lp2: Biquad::lowpass(sample_rate, 1100.0),
            phase: 0,
            hist: vec![0.0; win + lag_max + 2],
            pos: 0,
            hop: (rate * 0.005) as usize,
            since: 0,
            lag_min,
            lag_max,
            win,
            frame: vec![0.0; win + lag_max + 2],
            nsdf: vec![0.0; lag_max + 2],
            recent: [0.0; 3],
            period: None,
            fresh: false,
        }
    }

    pub fn push(&mut self, x: f32) {
        let y = self.lp2.run(self.lp1.run(x));
        self.phase += 1;
        if self.phase < DECIM {
            return;
        }
        self.phase = 0;
        self.hist[self.pos] = y;
        self.pos = (self.pos + 1) % self.hist.len();
        self.since += 1;
        if self.since >= self.hop {
            self.since = 0;
            let found = self.analyse().unwrap_or(0.0);
            self.recent.rotate_left(1);
            self.recent[2] = found;
            // The median drops single-frame octave jumps and dropouts.
            let mut r = self.recent;
            r.sort_by(f32::total_cmp);
            self.period = (r[1] > 0.0).then_some(r[1]);
            self.fresh = true;
        }
    }

    fn analyse(&mut self) -> Option<f32> {
        let n = self.hist.len();
        for i in 0..n {
            self.frame[i] = self.hist[(self.pos + i) % n];
        }
        // Newest first, so high voices are measured with less delay.
        self.frame.reverse();
        let f = &self.frame;
        let energy: f32 = f.iter().map(|v| v * v).sum::<f32>() / n as f32;
        if energy < 1e-7 {
            return None;
        }
        for lag in self.lag_min - 1..=self.lag_max + 1 {
            let (mut ac, mut m) = (0.0f32, 1e-12f32);
            for i in 0..self.win {
                let (a, b) = (f[i], f[i + lag]);
                ac += a * b;
                m += a * a + b * b;
            }
            self.nsdf[lag] = 2.0 * ac / m;
        }
        let d = &self.nsdf;
        let peak = |l: usize| d[l] >= d[l - 1] && d[l] > d[l + 1];
        let best = (self.lag_min..=self.lag_max)
            .filter(|&l| peak(l))
            .map(|l| d[l])
            .fold(0.0f32, f32::max);
        if best < 0.55 {
            return None;
        }
        // The first peak close to the best one avoids picking an octave too low.
        let l = (self.lag_min..=self.lag_max).find(|&l| peak(l) && d[l] >= 0.88 * best)?;
        let (a, b, c) = (d[l - 1], d[l], d[l + 1]);
        let den = a - 2.0 * b + c;
        let off = if den.abs() > 1e-9 { (0.5 * (a - c) / den).clamp(-0.5, 0.5) } else { 0.0 };
        Some((l as f32 + off) * DECIM as f32)
    }

    /// How many samples ago the moment was that `period` describes: the middle
    /// of the measured stretch, one frame back because of the median.
    pub fn age(&self) -> usize {
        let lag = self.period.unwrap_or(0.0) as usize / DECIM;
        ((self.win + lag) / 2 + self.hop) * DECIM
    }

    /// True once for every new analysis frame (5 ms).
    pub fn take_frame(&mut self) -> bool {
        std::mem::take(&mut self.fresh)
    }

    pub fn hz(&self) -> Option<f32> {
        self.period.map(|p| self.rate * DECIM as f32 / p)
    }
}
