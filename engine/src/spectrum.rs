//! What the AI voice model listens to: the linear spectrogram OpenVoice V2 was
//! trained on. 22.05 kHz, 1024-point periodic Hann window, hop 256.

use rustfft::{num_complex::Complex32, FftPlanner};
use std::f32::consts::TAU;

const SIZE: usize = 1024;
const HOP: usize = 256;
const PAD: usize = (SIZE - HOP) / 2;
pub const BINS: usize = SIZE / 2 + 1;

/// One row of [`BINS`] magnitudes per hop, so `x.len() / 256` rows. Empty when
/// the sound is too short to mirror at its ends.
pub fn spectrogram(x: &[f32]) -> Vec<f32> {
    if x.len() <= PAD {
        return Vec::new();
    }
    let head = x[1..=PAD].iter().rev();
    let tail = x[x.len() - 1 - PAD..x.len() - 1].iter().rev();
    let padded: Vec<f32> = head.chain(x).chain(tail).copied().collect();
    let window: Vec<f32> = (0..SIZE).map(|i| 0.5 - 0.5 * (TAU * i as f32 / SIZE as f32).cos()).collect();
    let fft = FftPlanner::new().plan_fft_forward(SIZE);
    let mut buf = vec![Complex32::default(); SIZE];
    let mut out = Vec::with_capacity(x.len() / HOP * BINS);
    for frame in padded.windows(SIZE).step_by(HOP) {
        for ((b, &v), &w) in buf.iter_mut().zip(frame).zip(&window) {
            *b = Complex32::new(v * w, 0.0);
        }
        fft.process(&mut buf);
        out.extend(buf[..BINS].iter().map(|c| (c.norm_sqr() + 1e-6).sqrt()));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tone_lands_in_its_bin() {
        let bin = 40;
        let x: Vec<f32> = (0..22_050).map(|i| 0.5 * (TAU * bin as f32 * i as f32 / SIZE as f32).sin()).collect();
        let s = spectrogram(&x);
        assert_eq!(s.len(), x.len() / HOP * BINS);
        let row = &s[20 * BINS..21 * BINS];
        let top = (0..BINS).max_by(|&a, &b| row[a].total_cmp(&row[b])).unwrap();
        assert_eq!(top, bin);
        // A Hann window halves the tone, and half of that is in the mirrored bin.
        assert!((row[bin] - 0.5 * SIZE as f32 / 4.0).abs() < 0.5, "{}", row[bin]);
    }

    #[test]
    fn short_sounds_give_nothing() {
        assert!(spectrogram(&[0.1; PAD]).is_empty());
    }
}
