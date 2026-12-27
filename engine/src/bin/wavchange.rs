//! Try presets on a PC: `wavchange in.wav out_dir` writes one file per preset.
//! Input must be 16-bit PCM; stereo is mixed down to mono.

use engine::{render, PRESETS};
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

fn main() {
    let a: Vec<String> = env::args().collect();
    let [_, input, out] = a.as_slice() else {
        eprintln!("usage: wavchange <in.wav> <out_dir>");
        exit(2);
    };
    let (sr, s) = read_wav(input).unwrap_or_else(|e| {
        eprintln!("{input}: {e}");
        exit(1);
    });
    let out = Path::new(out);
    let res = fs::create_dir_all(out).and_then(|_| {
        for p in PRESETS {
            let t = Instant::now();
            let y = render(sr, p.params, &s);
            let speed = s.len() as f64 / sr as f64 / t.elapsed().as_secs_f64();
            write_wav(&out.join(format!("{}.wav", p.id)), sr, &y)?;
            println!("{:<10} {speed:.0}x realtime", p.id);
        }
        Ok(())
    });
    if let Err(e) = res {
        eprintln!("{}: {e}", out.display());
        exit(1);
    }
}
