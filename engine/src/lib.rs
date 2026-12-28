//! Voice changer DSP. Pure Rust with no platform code, so it runs the same on
//! a phone and in tests on a PC. Audio is mono `f32` in -1..1.

mod denoise;
mod fx;
mod matching;
pub mod params;
pub mod pitch;
mod resample;
mod speaker;
mod spectrum;
mod vocoder;

pub use matching::{match_voice, usual_pitch, Print, PRINT_LEN};
pub use params::{param_names, Params, Preset, PARAM_COUNT, PRESETS};
pub use resample::resample;
pub use spectrum::spectrogram;

use denoise::Denoiser;
use fx::{saturate, soft_limit, Biquad, Chorus, Delay, Helmet, Leveler, Reverb, Ring};
use params::EQ_HZ;
use vocoder::Vocoder;

pub struct Engine {
    sr: f32,
    p: Params,
    rumble: Biquad,
    denoiser: Option<Denoiser>,
    vocoder: Vocoder,
    dry: Delay,
    leveler: Leveler,
    eq: [Biquad; EQ_HZ.len()],
    low_cut: [Biquad; 2],
    high_cut: [Biquad; 2],
    ring: Ring,
    helmet: Helmet,
    chorus: Chorus,
    echo: Delay,
    reverb: Reverb,
}

impl Engine {
    pub fn new(sample_rate: u32, params: Params) -> Self {
        let sr = sample_rate as f32;
        let vocoder = Vocoder::new(sr);
        let mut e = Self {
            sr,
            p: params,
            rumble: Biquad::highpass(sr, 65.0),
            denoiser: None,
            dry: Delay::new(vocoder.latency() + 8),
            vocoder,
            leveler: Leveler::new(sr),
            eq: [Biquad::default(); EQ_HZ.len()],
            low_cut: [Biquad::default(); 2],
            high_cut: [Biquad::default(); 2],
            ring: Ring::new(sr),
            helmet: Helmet::new(sr),
            chorus: Chorus::new(sr),
            echo: Delay::new(sr as usize + 8),
            reverb: Reverb::new(sr),
        };
        e.set_params(params);
        e
    }

    pub fn set_params(&mut self, p: Params) {
        self.p = p;
        let want = p.denoise >= 0.5 && self.sr == 48_000.0;
        if want != self.denoiser.is_some() {
            self.denoiser = want.then(Denoiser::new);
        }
        for ((f, hz), db) in self.eq.iter_mut().zip(EQ_HZ).zip(p.eq) {
            f.retune(Biquad::peak(self.sr, hz, db));
        }
        for f in &mut self.low_cut {
            f.retune(Biquad::highpass(self.sr, p.low_cut.max(10.0)));
        }
        for f in &mut self.high_cut {
            f.retune(Biquad::lowpass(self.sr, p.high_cut.max(10.0)));
        }
    }

    /// Tells the engine the speaker's usual pitch, so voices with a target are
    /// right from the first word. `lock` stops it from adapting further.
    pub fn assume_speaker(&mut self, hz: f32, lock: bool) {
        self.vocoder.speaker.assume(hz, lock);
    }

    /// Usual pitch of the speaker as learned so far.
    pub fn speaker_hz(&self) -> Option<f32> {
        self.vocoder.speaker.hz()
    }

    /// Delay added by the processing, in samples. Only `denoise` changes it.
    pub fn latency(&self) -> usize {
        self.vocoder.latency() + if self.denoiser.is_some() { Denoiser::LATENCY } else { 0 }
    }

    /// Pitch of the speaker right now, if they are voicing.
    pub fn detected_hz(&self) -> Option<f32> {
        self.vocoder.detected_hz()
    }

    pub fn process(&mut self, buf: &mut [f32]) {
        for x in buf {
            *x = self.tick(if x.is_finite() { *x } else { 0.0 });
        }
    }

    fn tick(&mut self, x: f32) -> f32 {
        let p = self.p;
        let mut x = self.rumble.run(x);
        if let Some(d) = &mut self.denoiser {
            x = d.run(x);
        }

        // Both paths always run so switching voices mid-sentence is seamless.
        self.dry.push(x);
        let shifted = self.vocoder.run(x, &p);
        let reshape = p.pitch != 0.0
            || p.formant != 0.0
            || p.target_hz > 0.0
            || p.robot_hz > 0.0
            || p.whisper > 0.0
            || p.breath > 0.0
            || p.growl > 0.0
            || p.vibrato > 0.0;
        let mut y = if reshape { shifted } else { self.dry.tap(self.vocoder.latency() as f32 + 1.0) };

        for (f, db) in self.eq.iter_mut().zip(p.eq) {
            if db != 0.0 {
                y = f.run(y);
            }
        }
        if p.level > 0.0 {
            y = self.leveler.run(y, p.level);
        }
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
        if p.helmet > 0.0 {
            y = self.helmet.run(y, p.helmet);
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

/// Processes a whole recording and removes the latency. The speaker's pitch is
/// measured up front. Effects with a tail (echo, reverb) get up to 1.5 s of
/// extra room at the end.
pub fn render(sample_rate: u32, params: Params, input: &[f32]) -> Vec<f32> {
    render_while(sample_rate, params, input, || true).unwrap_or_default()
}

/// Like [`render`], but gives up with `None` as soon as `wanted` says no. It is
/// asked for every tenth of a second of sound.
pub fn render_while(
    sample_rate: u32,
    params: Params,
    input: &[f32],
    mut wanted: impl FnMut() -> bool,
) -> Option<Vec<f32>> {
    let mut e = Engine::new(sample_rate, params);
    if params.target_hz > 0.0 {
        if let Some(hz) = usual_pitch(sample_rate, input) {
            e.assume_speaker(hz, true);
        }
    }
    let lat = e.latency();
    let has_tail = (params.echo_ms > 0.0 && params.echo_mix > 0.0) || params.reverb_mix > 0.0;
    let tail = if has_tail { sample_rate as usize * 3 / 2 } else { 0 };
    let mut buf = Vec::with_capacity(input.len() + lat + tail);
    buf.extend_from_slice(input);
    buf.resize(input.len() + lat + tail, 0.0);
    for part in buf.chunks_mut(sample_rate as usize / 10) {
        if !wanted() {
            return None;
        }
        e.process(part);
    }
    buf.drain(..lat);
    Some(buf)
}
