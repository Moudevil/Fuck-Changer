//! Voice changer DSP. Pure Rust with no platform code, so it runs the same on
//! a phone and in tests on a PC. Audio is mono `f32` in -1..1.

mod fx;
pub mod params;
pub mod pitch;
mod psola;

pub use params::{Params, Preset, PARAM_COUNT, PRESETS};

use fx::{saturate, soft_limit, Biquad, Chorus, Delay, Reverb, Ring};
use psola::Psola;

pub struct Engine {
    sr: f32,
    p: Params,
    rumble: Biquad,
    psola: Psola,
    dry: Delay,
    low_cut: [Biquad; 2],
    high_cut: [Biquad; 2],
    ring: Ring,
    chorus: Chorus,
    echo: Delay,
    reverb: Reverb,
}

impl Engine {
    pub fn new(sample_rate: u32, params: Params) -> Self {
        let sr = sample_rate as f32;
        let psola = Psola::new(sr);
        let mut e = Self {
            sr,
            p: params,
            rumble: Biquad::highpass(sr, 65.0),
            dry: Delay::new(psola.latency() + 8),
            psola,
            low_cut: [Biquad::default(); 2],
            high_cut: [Biquad::default(); 2],
            ring: Ring::new(sr),
            chorus: Chorus::new(sr),
            echo: Delay::new(sr as usize + 8),
            reverb: Reverb::new(sr),
        };
        e.set_params(params);
        e
    }

    pub fn set_params(&mut self, p: Params) {
        self.p = p;
        for f in &mut self.low_cut {
            f.retune(Biquad::highpass(self.sr, p.low_cut.max(10.0)));
        }
        for f in &mut self.high_cut {
            f.retune(Biquad::lowpass(self.sr, p.high_cut.max(10.0)));
        }
    }

    /// Delay added by the processing, in samples. The same for every preset.
    pub fn latency(&self) -> usize {
        self.psola.latency()
    }

    /// Pitch of the speaker right now, if they are voicing.
    pub fn detected_hz(&self) -> Option<f32> {
        self.psola.detected_hz()
    }

    pub fn process(&mut self, buf: &mut [f32]) {
        for x in buf {
            *x = self.tick(if x.is_finite() { *x } else { 0.0 });
        }
    }

    fn tick(&mut self, x: f32) -> f32 {
        let p = self.p;
        let x = self.rumble.run(x);

        // Both paths always run so switching presets mid-sentence is seamless.
        self.dry.push(x);
        let shifted = self.psola.run(x, &p);
        let reshape = p.pitch != 0.0 || p.formant != 0.0 || p.robot_hz > 0.0 || p.whisper > 0.0;
        let mut y = if reshape { shifted } else { self.dry.tap(self.psola.latency() as f32 + 1.0) };

        if p.ring_hz > 0.0 && p.ring_mix > 0.0 {
            y = self.ring.run(y, p.ring_hz, p.ring_mix);
        }
        if p.low_cut > 0.0 {
            y = self.low_cut.iter_mut().fold(y, |v, f| f.run(v));
        }
        if p.drive > 0.0 {
            y = saturate(y, p.drive);
        }
        if p.high_cut > 0.0 {
            y = self.high_cut.iter_mut().fold(y, |v, f| f.run(v));
        }
        if p.chorus > 0.0 {
            y = self.chorus.run(y, p.chorus);
        }
        if p.echo_ms > 0.0 && p.echo_mix > 0.0 {
            let e = self.echo.tap(p.echo_ms * 0.001 * self.sr);
            self.echo.push(y + e * p.echo_mix * 0.8);
            y += e * p.echo_mix;
        }
        if p.reverb_mix > 0.0 {
            let w = self.reverb.run(y, p.reverb_size);
            y = y * (1.0 - 0.4 * p.reverb_mix) + w * p.reverb_mix;
        }
        soft_limit(y * 10f32.powf(p.gain_db / 20.0))
    }
}

/// Processes a whole recording and removes the latency. Effects with a tail
/// (echo, reverb) get up to 1.5 s of extra room at the end.
pub fn render(sample_rate: u32, params: Params, input: &[f32]) -> Vec<f32> {
    let mut e = Engine::new(sample_rate, params);
    let lat = e.latency();
    let has_tail = (params.echo_ms > 0.0 && params.echo_mix > 0.0) || params.reverb_mix > 0.0;
    let tail = if has_tail { sample_rate as usize * 3 / 2 } else { 0 };
    let mut buf = Vec::with_capacity(input.len() + lat + tail);
    buf.extend_from_slice(input);
    buf.resize(input.len() + lat + tail, 0.0);
    e.process(&mut buf);
    buf.drain(..lat);
    buf
}
