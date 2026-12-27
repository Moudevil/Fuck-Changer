//! Small effects that run after the voice has been re-pitched.

use std::f32::consts::{PI, TAU};

#[derive(Clone, Copy, Default)]
pub struct Biquad {
    b0: f32,
    b1: f32,
    b2: f32,
    a1: f32,
    a2: f32,
    z1: f32,
    z2: f32,
}

impl Biquad {
    fn design(sr: f32, hz: f32, high: bool) -> Self {
        let w = TAU * hz.clamp(10.0, sr * 0.45) / sr;
        let (s, c) = w.sin_cos();
        let alpha = s / (2.0 * std::f32::consts::FRAC_1_SQRT_2);
        let a0 = 1.0 + alpha;
        let (b0, b1) = if high { ((1.0 + c) / 2.0, -(1.0 + c)) } else { ((1.0 - c) / 2.0, 1.0 - c) };
        Self {
            b0: b0 / a0,
            b1: b1 / a0,
            b2: b0 / a0,
            a1: -2.0 * c / a0,
            a2: (1.0 - alpha) / a0,
            z1: 0.0,
            z2: 0.0,
        }
    }

    pub fn lowpass(sr: f32, hz: f32) -> Self {
        Self::design(sr, hz, false)
    }

    pub fn highpass(sr: f32, hz: f32) -> Self {
        Self::design(sr, hz, true)
    }

    /// Takes new coefficients without clearing the state, so sliders do not click.
    pub fn retune(&mut self, to: Biquad) {
        *self = Biquad { z1: self.z1, z2: self.z2, ..to };
    }

    #[inline]
    pub fn run(&mut self, x: f32) -> f32 {
        let y = self.b0 * x + self.z1;
        self.z1 = self.b1 * x - self.a1 * y + self.z2;
        self.z2 = self.b2 * x - self.a2 * y;
        if self.z1.abs() < 1e-20 {
            self.z1 = 0.0;
        }
        y
    }
}

/// Delay line with linear interpolation.
pub struct Delay {
    buf: Vec<f32>,
    pos: usize,
}

impl Delay {
    pub fn new(len: usize) -> Self {
        Self { buf: vec![0.0; len.max(4)], pos: 0 }
    }

    pub fn push(&mut self, x: f32) {
        self.buf[self.pos] = x;
        self.pos = (self.pos + 1) % self.buf.len();
    }

    /// `d` = 1 is the most recent sample.
    pub fn tap(&self, d: f32) -> f32 {
        let n = self.buf.len();
        let d = d.clamp(1.0, (n - 2) as f32);
        let i = d as usize;
        let f = d - i as f32;
        let a = self.buf[(self.pos + n - i) % n];
        let b = self.buf[(self.pos + n - i - 1) % n];
        a + (b - a) * f
    }
}

pub struct Chorus {
    line: Delay,
    phase: f32,
    sr: f32,
}

impl Chorus {
    pub fn new(sr: f32) -> Self {
        Self { line: Delay::new((sr * 0.05) as usize), phase: 0.0, sr }
    }

    pub fn run(&mut self, x: f32, depth: f32) -> f32 {
        self.line.push(x);
        self.phase = (self.phase + 0.9 / self.sr).fract();
        let a = (TAU * self.phase).sin();
        let b = (TAU * self.phase + 2.1).sin();
        let ms = self.sr * 0.001;
        let wet = self.line.tap(ms * (14.0 + 3.0 * a)) + self.line.tap(ms * (21.0 + 4.0 * b));
        x * (1.0 - 0.35 * depth) + wet * 0.5 * depth
    }
}

pub struct Ring {
    phase: f32,
    sr: f32,
}

impl Ring {
    pub fn new(sr: f32) -> Self {
        Self { phase: 0.0, sr }
    }

    pub fn run(&mut self, x: f32, hz: f32, mix: f32) -> f32 {
        self.phase = (self.phase + hz / self.sr).fract();
        x * (1.0 - mix) + x * (TAU * self.phase).sin() * mix * 1.4
    }
}

struct Comb {
    buf: Vec<f32>,
    pos: usize,
    damp: f32,
}

/// Schroeder reverb: parallel damped combs into two all-passes.
pub struct Reverb {
    combs: Vec<Comb>,
    allpass: Vec<(Vec<f32>, usize)>,
}

impl Reverb {
    pub fn new(sr: f32) -> Self {
        let scale = sr / 44100.0;
        let len = |n: usize| (n as f32 * scale) as usize;
        Self {
            combs: [1557, 1617, 1491, 1422, 1277, 1356]
                .iter()
                .map(|&n| Comb { buf: vec![0.0; len(n)], pos: 0, damp: 0.0 })
                .collect(),
            allpass: [556, 225].iter().map(|&n| (vec![0.0; len(n)], 0)).collect(),
        }
    }

    pub fn run(&mut self, x: f32, size: f32) -> f32 {
        let feedback = 0.70 + 0.27 * size;
        let mut y = 0.0;
        for c in &mut self.combs {
            let o = c.buf[c.pos];
            c.damp = o * 0.7 + c.damp * 0.3;
            c.buf[c.pos] = x * 0.12 + c.damp * feedback + 1e-20;
            c.pos = (c.pos + 1) % c.buf.len();
            y += o;
        }
        for (buf, pos) in &mut self.allpass {
            let d = buf[*pos];
            buf[*pos] = y + d * 0.5;
            y = d - y;
            *pos = (*pos + 1) % buf.len();
        }
        y
    }
}

/// tanh saturation, level-compensated so more drive is not simply louder.
pub fn saturate(x: f32, drive: f32) -> f32 {
    let g = 1.0 + 14.0 * drive * drive;
    (x * g).tanh() / g.powf(0.62)
}

/// Linear below 0.8, then bends towards 1.0 so the output never clips hard.
pub fn soft_limit(x: f32) -> f32 {
    let a = x.abs();
    if a <= 0.8 {
        x
    } else {
        x.signum() * (0.8 + 0.2 * ((a - 0.8) / 0.2 * PI / 4.0).tanh())
    }
}
