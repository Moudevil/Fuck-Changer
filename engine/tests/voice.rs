use engine::{
    match_voice, param_names, pitch::PitchDetector, render, render_while, resample, Engine, Params, Print, PARAM_COUNT,
    PRESETS,
};
use std::f32::consts::TAU;

const SR: u32 = 48000;
const VOWEL: [(f32, f32); 3] = [(700.0, 90.0), (1220.0, 110.0), (2600.0, 160.0)];

/// Pulse train through formant resonators: a synthetic "ah".
fn vowel(hz: f32, secs: f32) -> Vec<f32> {
    vowel_sized(hz, secs, 1.0)
}

/// The same from a vocal tract whose formants are `size` times higher.
fn vowel_sized(hz: f32, secs: f32, size: f32) -> Vec<f32> {
    let sr = SR as f32;
    let n = (sr * secs) as usize;
    let mut x = vec![0.0f32; n];
    let mut ph = 0.0f32;
    for v in x.iter_mut() {
        ph += hz / sr;
        if ph >= 1.0 {
            ph -= 1.0;
            *v = 1.0;
        }
    }
    let mut out = vec![0.0f32; n];
    for (f, bw) in VOWEL {
        let f = f * size;
        let r = (-std::f32::consts::PI * bw / sr).exp();
        let a1 = 2.0 * r * (TAU * f / sr).cos();
        let (mut y1, mut y2) = (0.0f32, 0.0f32);
        for i in 0..n {
            let y = x[i] + a1 * y1 - r * r * y2;
            y2 = y1;
            y1 = y;
            out[i] += y;
        }
    }
    let peak = out.iter().fold(0.0f32, |m, v| m.max(v.abs()));
    out.iter().map(|v| v / peak * 0.5).collect()
}

fn rms(x: &[f32]) -> f32 {
    (x.iter().map(|v| v * v).sum::<f32>() / x.len() as f32).sqrt()
}

fn middle(x: &[f32]) -> &[f32] {
    &x[x.len() / 4..x.len() * 3 / 4]
}

fn pitch_of(x: &[f32]) -> Option<f32> {
    let mut d = PitchDetector::new(SR as f32);
    let mut found = vec![];
    for &v in x {
        d.push(v);
        found.extend(d.hz());
    }
    found.sort_by(f32::total_cmp);
    (found.len() > x.len() / 2).then(|| found[found.len() / 2])
}

fn power_at(x: &[f32], hz: f32) -> f32 {
    let (mut re, mut im) = (0.0f64, 0.0f64);
    for (i, &v) in x.iter().enumerate() {
        let w = 0.5 - 0.5 * (std::f64::consts::TAU * i as f64 / x.len() as f64).cos();
        let a = std::f64::consts::TAU * (hz as f64 * i as f64 / SR as f64).fract();
        re += v as f64 * w * a.cos();
        im += v as f64 * w * a.sin();
    }
    (re * re + im * im) as f32
}

/// Centre of the first formant, measured from the strength of the harmonics.
fn first_formant(x: &[f32], f0: f32) -> f32 {
    let x = &middle(x)[..SR as usize / 4];
    let (mut num, mut den) = (0.0, 0.0);
    let mut h = 1.0;
    while f0 * h < 1000.0 {
        if f0 * h > 350.0 {
            let p = (-3..=3).map(|k| power_at(x, f0 * h + k as f32 * 2.0)).fold(0.0, f32::max);
            num += p * f0 * h;
            den += p;
        }
        h += 1.0;
    }
    num / den
}

#[test]
fn detects_pitch_across_the_voice_range() {
    for hz in [80.0, 110.0, 150.0, 220.0, 320.0, 450.0] {
        let got = pitch_of(&vowel(hz, 0.6)).expect("voiced");
        assert!((got / hz - 1.0).abs() < 0.02, "{hz} Hz detected as {got}");
    }
}

#[test]
fn pitch_moves_by_the_requested_amount() {
    for hz in [100.0, 130.0, 200.0] {
        for st in [-7.0f32, -3.0, 4.0, 7.0, 12.0] {
            let want = hz * 2f32.powf(st / 12.0);
            if !(78.0..480.0).contains(&want) {
                continue;
            }
            let y = render(SR, Params { pitch: st, ..Params::NEUTRAL }, &vowel(hz, 1.0));
            let got = pitch_of(middle(&y)).expect("output is voiced");
            assert!((got / want - 1.0).abs() < 0.03, "{hz} {st:+} st: want {want}, got {got}");
        }
    }
}

#[test]
fn pitch_and_formant_are_independent() {
    let x = vowel(110.0, 1.0);
    let before = first_formant(&x, 110.0);

    let up = render(SR, Params { pitch: 6.0, ..Params::NEUTRAL }, &x);
    let moved = first_formant(&up, 110.0 * 2f32.powf(0.5)) / before;
    assert!((moved - 1.0).abs() < 0.12, "pitch shift moved the formant by {moved}");

    let small = render(SR, Params { formant: 4.0, ..Params::NEUTRAL }, &x);
    assert!((pitch_of(middle(&small)).unwrap() / 110.0 - 1.0).abs() < 0.03);
    let moved = first_formant(&small, 110.0) / before;
    assert!((1.12..1.40).contains(&moved), "+4 st should be 1.26x, got {moved}");
}

#[test]
fn robot_is_monotone_and_whisper_is_unpitched() {
    for hz in [120.0, 210.0] {
        let x = vowel(hz, 1.0);
        let robot = render(SR, Params { robot_hz: 100.0, ..Params::NEUTRAL }, &x);
        let got = pitch_of(middle(&robot)).unwrap();
        assert!((got / 100.0 - 1.0).abs() < 0.03, "robot at {got}");
        let whisper = render(SR, Params { whisper: 1.0, ..Params::NEUTRAL }, &x);
        assert_eq!(pitch_of(middle(&whisper)), None);
    }
}

#[test]
fn every_preset_keeps_a_sane_level() {
    for hz in [110.0, 220.0] {
        let x = vowel(hz, 1.0);
        for p in PRESETS {
            let y = render(SR, p.params, &x);
            assert!(y.iter().all(|v| v.is_finite() && v.abs() <= 1.0), "{}", p.id);
            let db = 20.0 * (rms(&middle(&y)[..SR as usize / 3]) / rms(middle(&x))).log10();
            println!("{:<10} {hz} Hz  {db:+.1} dB", p.id);
            assert!((-9.0..7.0).contains(&db), "{} at {hz} Hz: {db:+.1} dB", p.id);
        }
    }
}

#[test]
fn silence_stays_silent() {
    // The helmet is meant to be heard breathing.
    for p in PRESETS.iter().filter(|p| p.params.helmet == 0.0) {
        let y = render(SR, p.params, &vec![0.0; SR as usize / 2]);
        assert!(y.iter().all(|v| v.abs() < 1e-4), "{}", p.id);
    }
}

/// The latency removed by `render` must match the real one, for both the dry
/// and the re-pitched path, or presets would drift against each other.
#[test]
fn render_keeps_timing() {
    let mut click = vec![0.0f32; 20000];
    click[9000] = 0.5;
    let y = render(SR, Params::NEUTRAL, &click);
    assert_eq!(y.len(), click.len());
    let at = (0..y.len()).max_by(|&a, &b| y[a].abs().total_cmp(&y[b].abs())).unwrap();
    assert_eq!(at, 9000);
    assert!((y[at] - 0.5).abs() < 0.02, "{}", y[at]);

    let onset = SR as usize / 2;
    let mut x = vec![0.0f32; onset];
    x.extend(vowel(130.0, 0.6));
    for pitch in [-7.0, 0.0, 7.0] {
        let y = render(SR, Params { pitch, formant: 1.0, ..Params::NEUTRAL }, &x);
        let start = y.iter().position(|v| v.abs() > 0.05).unwrap() as f32;
        let ms = (start - onset as f32) * 1000.0 / SR as f32;
        assert!(ms.abs() < 15.0, "{pitch:+} st starts {ms:+.1} ms off");
    }
}

#[test]
fn block_size_does_not_change_the_result() {
    let x = vowel(150.0, 0.4);
    let p = PRESETS.iter().find(|p| p.id == "alien").unwrap().params;
    let (mut a, mut b) = (x.clone(), x);
    Engine::new(SR, p).process(&mut a);
    let mut e = Engine::new(SR, p);
    b.chunks_mut(137).for_each(|c| e.process(c));
    assert_eq!(a, b);
}

#[test]
fn latency_is_usable_live() {
    for (denoise, limit) in [(0.0, 36.0), (1.0, 56.0)] {
        let e = Engine::new(SR, Params { denoise, ..Params::NEUTRAL });
        let ms = e.latency() as f32 * 1000.0 / SR as f32;
        assert!(ms < limit, "{ms} ms with denoise={denoise}");
    }
}

#[test]
fn target_voices_land_on_target_for_any_speaker() {
    for id in ["cewek", "imut", "dewasa", "cowok", "berat", "muda"] {
        let p = PRESETS.iter().find(|p| p.id == id).unwrap().params;
        for hz in [90.0, 125.0, 190.0, 240.0] {
            let got = pitch_of(middle(&render(SR, p, &vowel(hz, 1.0)))).expect("voiced");
            assert!((got / p.target_hz - 1.0).abs() < 0.03, "{id} from {hz} Hz: {got}");
        }
    }
}

#[test]
fn live_engine_learns_the_speaker() {
    let p = PRESETS.iter().find(|p| p.id == "cewek").unwrap().params;
    let mut e = Engine::new(SR, p);
    let mut x = vowel(100.0, 1.5);
    e.process(&mut x);
    assert!((e.speaker_hz().unwrap() - 100.0).abs() < 3.0);
    let got = pitch_of(&x[x.len() / 2..]).unwrap();
    assert!((got / p.target_hz - 1.0).abs() < 0.03, "{got}");
}

#[test]
fn denoise_removes_room_noise_and_keeps_timing() {
    // Low rumbling noise like a fan. Pure white hiss takes RNNoise several
    // seconds to recognise.
    let (mut seed, mut low) = (1u64, 0.0f32);
    let noise: Vec<f32> = (0..SR as usize * 3)
        .map(|_| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            low += ((seed >> 40) as f32 / (1u32 << 23) as f32 - 1.0 - low) * 0.05;
            low * 0.2
        })
        .collect();
    let y = render(SR, Params { denoise: 1.0, ..Params::NEUTRAL }, &noise);
    assert_eq!(y.len(), noise.len());
    let db = 20.0 * (rms(&y[SR as usize..]) / rms(&noise)).log10();
    assert!(db < -20.0, "noise only dropped by {db:.1} dB");

    let onset = SR as usize / 2;
    let mut x = vec![0.0f32; onset];
    x.extend(vowel(130.0, 0.6));
    let y = render(SR, Params { denoise: 1.0, ..Params::NEUTRAL }, &x);
    let start = y.iter().position(|v| v.abs() > 0.05).unwrap() as f32;
    let ms = (start - onset as f32) * 1000.0 / SR as f32;
    assert!(ms.abs() < 15.0, "starts {ms:+.1} ms off");
}

#[test]
fn matching_recovers_pitch_and_formants() {
    let me = Print::of(SR, &vowel(110.0, 2.0)).unwrap();
    for (hz, size) in [(200.0, 1.18), (160.0, 1.08), (110.0, 1.0)] {
        let other = Print::of(SR, &vowel_sized(hz, 2.0, size)).unwrap();
        let p = match_voice(&me, &other);
        let y = render(SR, p, &vowel(110.0, 2.0));
        assert!((pitch_of(middle(&y)).unwrap() / hz - 1.0).abs() < 0.03);
        let moved = first_formant(&y, hz) / first_formant(&vowel(110.0, 2.0), 110.0);
        assert!((moved / size - 1.0).abs() < 0.12, "{hz} Hz x{size}: formant moved x{moved}");
    }
    assert!(Print::of(SR, &vec![0.0; SR as usize * 2]).is_none());
    assert_eq!(Print::from_slice(&me.to_vec()).unwrap().hz, me.hz);
}

#[test]
fn resampling_keeps_pitch_and_level() {
    let x: Vec<f32> = (0..44100).map(|i| (TAU * 440.0 * i as f32 / 44100.0).sin() * 0.5).collect();
    for (from, to) in [(44100, 48000), (44100, 16000), (22050, 48000)] {
        let y = resample(&x, from, to);
        assert!((y.len() as f32 / x.len() as f32 - to as f32 / from as f32).abs() < 0.001);
        assert!((rms(middle(&y)) / rms(&x) - 1.0).abs() < 0.02);
        let up = middle(&y).windows(2).filter(|w| w[0] < 0.0 && w[1] >= 0.0).count() as f32;
        let hz = up * to as f32 / (y.len() / 2) as f32;
        assert!((hz / (440.0 * from as f32 / 44100.0) - 1.0).abs() < 0.02, "{from}->{to}: {hz}");
    }
}

#[test]
fn bad_parameters_are_contained() {
    let p = Params::from_slice(&[f32::NAN, 99.0, -5.0, f32::INFINITY]);
    assert_eq!((p.pitch, p.formant, p.target_hz, p.range, p.breath), (0.0, 8.0, 0.0, 1.0, 0.0));
    let low = Params { target_hz: 59.0, robot_hz: 39.0, ..Params::NEUTRAL };
    assert_eq!(Params::from_slice(&low.to_array()), Params::NEUTRAL);
    assert_eq!(param_names().len(), PARAM_COUNT);
    for p in PRESETS {
        assert_eq!(Params::from_slice(&p.params.to_array()), p.params, "{}", p.id);
    }
}

/// Deterministic white noise.
fn hiss(secs: f32) -> Vec<f32> {
    let mut r = 1u32;
    (0..(SR as f32 * secs) as usize)
        .map(|_| {
            r ^= r << 13;
            r ^= r >> 17;
            r ^= r << 5;
            (r as f32 / u32::MAX as f32 - 0.5) * 0.3
        })
        .collect()
}

#[test]
fn consonants_do_not_buzz() {
    // An "s" has to stay a steady hiss: no beat where its pieces join.
    let y = render(SR, Params { formant: 3.0, ..Params::NEUTRAL }, &hiss(2.0));
    let y = middle(&y);
    let loud: Vec<f32> = y.iter().map(|v| v * v).collect();
    let mean = loud.iter().sum::<f32>() / loud.len() as f32;
    let beat: Vec<f32> = loud.iter().map(|v| v / mean - 1.0).collect();
    // The pieces are 5 ms apart.
    let part = |hz: f32| {
        let (mut re, mut im) = (0.0f32, 0.0f32);
        for (i, v) in beat.iter().enumerate() {
            let (s, c) = (TAU * hz * i as f32 / SR as f32).sin_cos();
            re += v * c;
            im += v * s;
        }
        2.0 * re.hypot(im) / beat.len() as f32
    };
    assert!(part(200.0) < 0.2, "loudness swings by {}", part(200.0));
}

#[test]
fn one_delay_for_every_pitch() {
    // A burst must come out at the same moment whether it is hiss or voice.
    for hz in [80.0, 120.0, 240.0] {
        let mut x = vec![0.0; 24000];
        x.extend(vowel(hz, 0.5));
        x.extend(vec![0.0; 24000]);
        let y = render(SR, Params { pitch: 5.0, ..Params::NEUTRAL }, &x);
        let onset = |v: &[f32]| v.chunks(240).position(|c| rms(c) > 0.05).unwrap() as f32 * 5.0;
        let off = onset(&y) - onset(&x);
        assert!(off.abs() <= 25.0, "{hz} Hz starts {off} ms off");
    }
}

#[test]
fn growl_adds_an_undertone_and_vibrato_moves_the_pitch() {
    let x = vowel(120.0, 2.0);
    let plain = render(SR, Params { pitch: 0.01, ..Params::NEUTRAL }, &x);
    let growl = render(SR, Params { growl: 0.8, ..Params::NEUTRAL }, &x);
    let under = |v: &[f32]| power_at(middle(v), 60.0) / power_at(middle(v), 120.0);
    assert!(under(&growl) > 10.0 * under(&plain), "{} vs {}", under(&growl), under(&plain));

    let spread = |v: &[f32]| {
        let mut d = PitchDetector::new(SR as f32);
        let mut hz = vec![];
        for &s in middle(v) {
            d.push(s);
            hz.extend(d.hz());
        }
        hz.sort_by(f32::total_cmp);
        12.0 * (hz[hz.len() * 95 / 100] / hz[hz.len() * 5 / 100]).log2()
    };
    let shaky = render(SR, Params { vibrato: 1.0, ..Params::NEUTRAL }, &x);
    assert!(spread(&plain) < 0.2, "{}", spread(&plain));
    assert!((1.2..2.2).contains(&spread(&shaky)), "{}", spread(&shaky));
}

#[test]
fn helmet_breathes_between_words() {
    let y = render(SR, Params { helmet: 1.0, ..Params::NEUTRAL }, &vec![0.0; SR as usize * 9]);
    let level: Vec<f32> = y.chunks(4800).map(rms).collect();
    let (low, high) = level.iter().fold((1.0f32, 0.0f32), |(a, b), v| (a.min(*v), b.max(*v)));
    assert!(high > 0.01 && high < 0.2, "{high}");
    assert!(low < high * 0.1, "no pause between breaths: {low} vs {high}");
}

#[test]
fn rendering_stops_when_nobody_wants_it() {
    let x = vowel(120.0, 2.0);
    let mut asked = 0;
    let y = render_while(SR, Params { pitch: 4.0, ..Params::NEUTRAL }, &x, || {
        asked += 1;
        asked <= 3
    });
    assert!(y.is_none());
    assert_eq!(asked, 4);
}
