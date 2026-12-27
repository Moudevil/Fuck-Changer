//! Try voices on a PC: `wavchange in.wav out_dir` writes one file per voice.
//! With a third file, `wavchange in.wav out_dir example.wav`, it also writes
//! `contoh.wav`, matched to that example.
//! Input must be 16-bit PCM; stereo is mixed down to mono.

use engine::{match_voice, render, Params, Print, PRESETS};
use std::{env, fs, path::Path, process::exit, time::Instant};

fn read_wav(path: &str) -> Result<(u32, Vec<f32>), String> {
    let d = fs::read(path).map_err(|e| e.to_string())?;
    if d.len() < 12 || &d[..4] != b"RIFF" || &d[8..12] != b"WAVE" {
        return Err("not a WAV file".into());
    }
    let u16_at = |i: usize| u16::from_le_bytes([d[i], d[i + 1]]);
    let u32_at = |i: usize| u32::from_le_bytes([d[i], d[i + 1], d[i + 2], d[i + 3]]);
    let (mut at, mut fmt) = (12, None);
    while at + 8 <= d.len() {
        let len = u32_at(at + 4) as usize;
        let body = at + 8;
        match &d[at..at + 4] {
            b"fmt " if body + 16 <= d.len() => {
                fmt = Some((u16_at(body + 2) as usize, u32_at(body + 4), u16_at(body + 14)));
            }
            b"data" => {
                let (ch, sr, bits) = fmt.ok_or("no fmt chunk before data")?;
                if bits != 16 || ch == 0 {
                    return Err(format!("need 16-bit PCM, got {bits}-bit, {ch} channels"));
                }
                let end = body.saturating_add(len).min(d.len());
                let s: Vec<f32> = d[body..end]
                    .as_chunks::<2>()
                    .0
                    .iter()
                    .map(|&b| i16::from_le_bytes(b) as f32 / 32768.0)
                    .collect();
                return Ok((sr, s.chunks_exact(ch).map(|c| c.iter().sum::<f32>() / ch as f32).collect()));
            }
            _ => {}
        }
        at = body.saturating_add(len + (len & 1));
    }
    Err("no audio data".into())
}

fn write_wav(path: &Path, sr: u32, s: &[f32]) -> std::io::Result<()> {
    let bytes = s.len() as u32 * 2;
    let mut o = Vec::with_capacity(44 + bytes as usize);
    o.extend_from_slice(b"RIFF");
    o.extend_from_slice(&(36 + bytes).to_le_bytes());
    o.extend_from_slice(b"WAVEfmt \x10\0\0\0\x01\0\x01\0");
    o.extend_from_slice(&sr.to_le_bytes());
    o.extend_from_slice(&(sr * 2).to_le_bytes());
    o.extend_from_slice(b"\x02\0\x10\0data");
    o.extend_from_slice(&bytes.to_le_bytes());
    for v in s {
        o.extend_from_slice(&((v * 32767.0) as i16).to_le_bytes());
    }
    fs::write(path, o)
}

fn load(path: &str) -> (u32, Vec<f32>) {
    read_wav(path).unwrap_or_else(|e| {
        eprintln!("{path}: {e}");
        exit(1);
    })
}

fn main() {
    let a: Vec<String> = env::args().skip(1).collect();
    let (input, out, example) = match a.as_slice() {
        [i, o] => (i, o, None),
        [i, o, e] => (i, o, Some(e)),
        _ => {
            eprintln!("usage: wavchange <in.wav> <out_dir> [example.wav]");
            exit(2);
        }
    };
    let (sr, s) = load(input);
    let mut voices: Vec<(&str, Params)> = PRESETS.iter().map(|p| (p.id, p.params)).collect();
    if let Some(e) = example {
        let (esr, es) = load(e);
        let (Some(from), Some(to)) = (Print::of(sr, &s), Print::of(esr, &es)) else {
            eprintln!("both files need at least a second of speech");
            exit(1);
        };
        let p = match_voice(&from, &to);
        println!("{:.0} Hz -> {:.0} Hz: {p:.1?}", from.hz, to.hz);
        voices.push(("contoh", p));
    }
    let out = Path::new(out);
    let res = fs::create_dir_all(out).and_then(|_| {
        for (id, p) in voices {
            let t = Instant::now();
            let y = render(sr, p, &s);
            let speed = s.len() as f64 / sr as f64 / t.elapsed().as_secs_f64();
            write_wav(&out.join(format!("{id}.wav")), sr, &y)?;
            println!("{id:<10} {speed:.0}x realtime");
        }
        Ok(())
    });
    if let Err(e) = res {
        eprintln!("{}: {e}", out.display());
        exit(1);
    }
}
