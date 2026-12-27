//! Learns the usual pitch of whoever is speaking.

/// Tracks the running median of the pitch on a log scale.
#[derive(Default)]
pub struct Speaker {
    log2: f32,
    first: Vec<f32>,
    locked: bool,
}

impl Speaker {
    /// Frames (5 ms each) collected before switching to slow tracking.
    const WARM_UP: usize = 100;
    /// Octaves per frame. Follows a new speaker within seconds but not the
    /// melody of a sentence.
    const STEP: f32 = 0.000_25;

    pub fn hear(&mut self, hz: f32) {
        if self.locked {
            return;
        }
        let x = hz.log2();
        if self.first.len() < Self::WARM_UP {
            let at = self.first.partition_point(|v| *v < x);
            self.first.insert(at, x);
            self.log2 = self.first[self.first.len() / 2];
        } else {
            self.log2 += Self::STEP * (x - self.log2).signum();
        }
    }

    /// Starts from a known pitch. `lock` keeps it there.
    pub fn assume(&mut self, hz: f32, lock: bool) {
        if hz > 0.0 {
            self.log2 = hz.log2();
            self.first = vec![self.log2; Self::WARM_UP];
            self.locked = lock;
        }
    }

    pub fn hz(&self) -> Option<f32> {
        (!self.first.is_empty()).then(|| self.log2.exp2())
    }
}
