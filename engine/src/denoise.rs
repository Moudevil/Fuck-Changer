//! Background noise removal with RNNoise. It only works at 48 kHz.

use nnnoiseless::DenoiseState;

const FRAME: usize = DenoiseState::FRAME_SIZE;

pub struct Denoiser {
    net: Box<DenoiseState<'static>>,
    input: [f32; FRAME],
    output: [f32; FRAME],
    at: usize,
}

impl Denoiser {
    /// One frame to fill the buffer and one that RNNoise overlaps.
    pub const LATENCY: usize = 2 * FRAME;

    pub fn new() -> Self {
        Self { net: DenoiseState::new(), input: [0.0; FRAME], output: [0.0; FRAME], at: 0 }
    }

    pub fn run(&mut self, x: f32) -> f32 {
        let y = self.output[self.at] / 32768.0;
        self.input[self.at] = x * 32768.0; // RNNoise expects 16-bit range.
        self.at += 1;
        if self.at == FRAME {
            self.at = 0;
            self.net.process_frame(&mut self.output, &self.input);
        }
        y
    }
}
