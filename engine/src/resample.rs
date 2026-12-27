//! Windowed-sinc sample rate conversion for imported audio.

use std::f32::consts::PI;

const LOBES: usize = 16;
const STEPS: usize = 256;

pub fn resample(x: &[f32], from: u32, to: u32) -> Vec<f32> {
    if from == to || x.is_empty() {
        return x.to_vec();
    }
    let ratio = from as f64 / to as f64;
    // Going down, widen the filter so nothing folds back.
    let cut = (1.0 / ratio).min(1.0) as f32 * 0.97;
    let table: Vec<f32> = (0..=LOBES * STEPS + 1)
        .map(|i| {
            let t = i as f32 / STEPS as f32;
            let sinc = if t == 0.0 { 1.0 } else { (PI * t).sin() / (PI * t) };
            let w = 0.5 + 0.5 * (PI * (t / LOBES as f32).min(1.0)).cos();
            sinc * w * cut
        })
        .collect();
    let reach = (LOBES as f32 / cut) as i64;
    let n = (x.len() as f64 / ratio).round() as usize;
    (0..n)
        .map(|k| {
            let pos = k as f64 * ratio;
            let c = pos.floor() as i64;
            let lo = (c - reach + 1).max(0);
            let hi = (c + reach).min(x.len() as i64 - 1);
            (lo..=hi)
                .map(|i| {
                    let t = ((i as f64 - pos).abs() as f32 * cut * STEPS as f32).min((LOBES * STEPS) as f32);
                    let j = t as usize;
                    x[i as usize] * (table[j] + (table[j + 1] - table[j]) * (t - j as f32))
                })
                .sum()
        })
        .collect()
}
