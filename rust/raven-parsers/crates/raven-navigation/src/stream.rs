//! Stable selection after the caller has resolved exact labels and removed unusable streams.

#[derive(Clone, Copy)]
pub enum Quality {
    Highest,
    AtMost(u32),
}

/// Prefer the highest known resolution inside the limit. When all known
/// resolutions exceed it, pick the lowest one. Equal tracks keep source order.
pub fn select<T>(
    streams: impl IntoIterator<Item = T>,
    height: impl Fn(&T) -> u32,
    quality: Quality,
) -> Option<T> {
    let limit = match quality {
        Quality::Highest => u32::MAX,
        Quality::AtMost(limit) => limit,
    };
    streams.into_iter().min_by_key(|s| match height(s) {
        0 => (2, 0),
        h if h <= limit => (0, u32::MAX - h),
        h => (1, h),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_heights_boundaries_and_ties_keep_host_policies() {
        let pick = |rows: &[u32], mode| {
            select(rows.iter().enumerate(), |(_, h)| **h, mode).map(|(idx, _)| idx)
        };
        use Quality::{AtMost, Highest};
        assert_eq!(pick(&[], Highest), None);
        assert_eq!(pick(&[0, 0], Highest), Some(0));
        assert_eq!(pick(&[0, 0], AtMost(720)), Some(0));
        assert_eq!(pick(&[360, 720, 1080, 1080], Highest), Some(2));
        assert_eq!(pick(&[360, 720, 1080, 720], AtMost(720)), Some(1));
        assert_eq!(pick(&[0, 1440, 1080, 1080], AtMost(720)), Some(2));
        assert_eq!(pick(&[0, u32::MAX], Highest), Some(1));
    }
}
