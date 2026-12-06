use std::f32::consts::PI;

pub const MAX_OUTPUT_PIXELS: usize = 24_000_000;

#[inline]
fn sinc(x: f32) -> f32 {
    if x.abs() < 1e-5 {
        1.0
    } else {
        let px = PI * x;
        px.sin() / px
    }
}

#[inline]
fn lanczos3(x: f32) -> f32 {
    let ax = x.abs();
    if ax >= 3.0 {
        0.0
    } else {
        sinc(ax) * sinc(ax / 3.0)
    }
}

#[inline]
fn clamp_u8(v: f32) -> u8 {
    v.round().clamp(0.0, 255.0) as u8
}

#[inline]
fn unpack_argb(px: i32) -> [f32; 4] {
    let u = px as u32;
    [
        ((u >> 24) & 0xff) as f32,
        ((u >> 16) & 0xff) as f32,
        ((u >> 8) & 0xff) as f32,
        (u & 0xff) as f32,
    ]
}

#[inline]
fn pack_argb(a: f32, r: f32, g: f32, b: f32) -> i32 {
    let ia = clamp_u8(a) as u32;
    let ir = clamp_u8(r) as u32;
    let ig = clamp_u8(g) as u32;
    let ib = clamp_u8(b) as u32;
    ((ia << 24) | (ir << 16) | (ig << 8) | ib) as i32
}

struct TapWeights {
    start: usize,
    weights: Vec<f32>,
}

fn build_taps(src_len: usize, dst_len: usize) -> Vec<TapWeights> {
    let scale = dst_len as f32 / src_len as f32;
    let inv_scale = 1.0 / scale;
    let mut taps = Vec::with_capacity(dst_len);
    for dst in 0..dst_len {
        let center = (dst as f32 + 0.5) * inv_scale - 0.5;
        let left = (center - 3.0).floor() as isize;
        let right = (center + 3.0).ceil() as isize;
        let clamped_left = left.max(0) as usize;
        let clamped_right = right.min((src_len as isize) - 1) as usize;
        let mut weights = Vec::with_capacity(clamped_right - clamped_left + 1);
        let mut sum = 0.0f32;
        for src in clamped_left..=clamped_right {
            let w = lanczos3(center - src as f32);
            weights.push(w);
            sum += w;
        }
        if sum.abs() > 1e-6 {
            let inv = 1.0 / sum;
            for w in &mut weights {
                *w *= inv;
            }
        }
        taps.push(TapWeights {
            start: clamped_left,
            weights,
        });
    }
    taps
}

/// Separable Lanczos3 resampling with local min/max anti-ringing clamp.
fn resample_lanczos3_pass(src: &[i32], src_w: usize, src_h: usize, dst_w: usize, dst_h: usize) -> Vec<i32> {
    let h_taps = build_taps(src_w, dst_w);
    let v_taps = build_taps(src_h, dst_h);

    // Horizontal pass into f32 RGBA buffer [dst_w * src_h * 4]
    let mut horiz = vec![0.0f32; dst_w * src_h * 4];
    for y in 0..src_h {
        let src_row = &src[y * src_w..(y + 1) * src_w];
        let out_row = &mut horiz[y * dst_w * 4..(y + 1) * dst_w * 4];
        for (x, tap) in h_taps.iter().enumerate() {
            let mut acc = [0.0f32; 4];
            let mut min_c = [255.0f32; 4];
            let mut max_c = [0.0f32; 4];
            for (k, &w) in tap.weights.iter().enumerate() {
                let p = unpack_argb(src_row[tap.start + k]);
                for c in 0..4 {
                    acc[c] += p[c] * w;
                    if p[c] < min_c[c] {
                        min_c[c] = p[c];
                    }
                    if p[c] > max_c[c] {
                        max_c[c] = p[c];
                    }
                }
            }
            let base = x * 4;
            for c in 0..4 {
                out_row[base + c] = acc[c].clamp(min_c[c], max_c[c]);
            }
        }
    }

    // Vertical pass
    let mut dst = vec![0i32; dst_w * dst_h];
    for (y, tap) in v_taps.iter().enumerate() {
        let dst_row = &mut dst[y * dst_w..(y + 1) * dst_w];
        for x in 0..dst_w {
            let mut acc = [0.0f32; 4];
            let mut min_c = [255.0f32; 4];
            let mut max_c = [0.0f32; 4];
            for (k, &w) in tap.weights.iter().enumerate() {
                let sy = tap.start + k;
                let base = (sy * dst_w + x) * 4;
                for c in 0..4 {
                    let v = horiz[base + c];
                    acc[c] += v * w;
                    if v < min_c[c] {
                        min_c[c] = v;
                    }
                    if v > max_c[c] {
                        max_c[c] = v;
                    }
                }
            }
            dst_row[x] = pack_argb(
                acc[0].clamp(min_c[0], max_c[0]),
                acc[1].clamp(min_c[1], max_c[1]),
                acc[2].clamp(min_c[2], max_c[2]),
                acc[3].clamp(min_c[3], max_c[3]),
            );
        }
    }
    dst
}

/// Edge-aware Contrast-Adaptive Sharpening (CAS-style 4-neighbor clamp).
fn apply_cas_sharpen(buf: &[i32], w: usize, h: usize, strength: f32) -> Vec<i32> {
    if w < 3 || h < 3 || strength <= 0.0 {
        return buf.to_vec();
    }
    let mut out = buf.to_vec();
    let max_weight = -0.125f32 * strength.clamp(0.0, 1.0);
    for y in 1..(h - 1) {
        for x in 1..(w - 1) {
            let idx = y * w + x;
            let c = unpack_argb(buf[idx]);
            let n = unpack_argb(buf[(y - 1) * w + x]);
            let s = unpack_argb(buf[(y + 1) * w + x]);
            let l = unpack_argb(buf[y * w + (x - 1)]);
            let r = unpack_argb(buf[y * w + (x + 1)]);

            let mut res = [c[0], 0.0, 0.0, 0.0];
            for ch in 1..4 {
                let mn = c[ch].min(n[ch]).min(s[ch]).min(l[ch]).min(r[ch]);
                let mx = c[ch].max(n[ch]).max(s[ch]).max(l[ch]).max(r[ch]);
                let amp = (mn.min(255.0 - mx) / mx.max(1e-3)).clamp(0.0, 1.0).sqrt();
                let weight = amp * max_weight;
                let num = c[ch] + (n[ch] + s[ch] + l[ch] + r[ch]) * weight;
                let den = 1.0 + 4.0 * weight;
                res[ch] = (num / den).clamp(mn, mx);
            }
            out[idx] = pack_argb(res[0], res[1], res[2], res[3]);
        }
    }
    out
}

pub fn upscale_argb(
    src: &[i32],
    src_w: usize,
    src_h: usize,
    dst_w: usize,
    dst_h: usize,
    passes: u8,
) -> Result<Vec<i32>, String> {
    if src_w == 0 || src_h == 0 || dst_w == 0 || dst_h == 0 {
        return Err("Image dimensions must be positive".to_string());
    }
    let expected_src = src_w
        .checked_mul(src_h)
        .ok_or_else(|| "Source dimension overflow".to_string())?;
    if src.len() != expected_src {
        return Err(format!("Source pixel length {} != {}x{}", src.len(), src_w, src_h));
    }
    let dst_pixels = dst_w
        .checked_mul(dst_h)
        .ok_or_else(|| "Target dimension overflow".to_string())?;
    if dst_pixels > MAX_OUTPUT_PIXELS {
        return Err(format!("Target pixel count {} exceeds limit {}", dst_pixels, MAX_OUTPUT_PIXELS));
    }
    if dst_w == src_w && dst_h == src_h {
        return Ok(src.to_vec());
    }

    let step_count = passes.clamp(1, 3) as usize;
    let mut current = src.to_vec();
    let mut cur_w = src_w;
    let mut cur_h = src_h;

    for step in 0..step_count {
        let is_last = step + 1 == step_count;
        let next_w = if is_last { dst_w } else { (cur_w * 2).min(dst_w) };
        let next_h = if is_last { dst_h } else { (cur_h * 2).min(dst_h) };
        if next_w == cur_w && next_h == cur_h {
            continue;
        }
        let resampled = resample_lanczos3_pass(&current, cur_w, cur_h, next_w, next_h);
        let sharpen_strength = if is_last { 0.82 } else { 0.45 };
        current = apply_cas_sharpen(&resampled, next_w, next_h, sharpen_strength);
        cur_w = next_w;
        cur_h = next_h;
    }

    Ok(current)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rgba(a: u8, r: u8, g: u8, b: u8) -> i32 {
        (((a as u32) << 24) | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)) as i32
    }

    #[test]
    fn preserves_solid_color_across_2x_4x_8x() {
        let color = rgba(255, 120, 180, 64);
        let src = vec![color; 16 * 12];
        for (factor, passes) in [(2usize, 1u8), (4, 2), (8, 3)] {
            let out = upscale_argb(&src, 16, 12, 16 * factor, 12 * factor, passes).unwrap();
            assert_eq!(out.len(), 16 * factor * 12 * factor);
            assert!(out.iter().all(|&p| p == color));
        }
    }

    #[test]
    fn sharpens_high_contrast_edge_without_overflow() {
        let mut src = vec![rgba(255, 20, 20, 20); 8 * 8];
        for y in 0..8 {
            for x in 4..8 {
                src[y * 8 + x] = rgba(255, 235, 235, 235);
            }
        }
        let out = upscale_argb(&src, 8, 8, 32, 32, 2).unwrap();
        assert_eq!(out.len(), 32 * 32);
        let left_val = ((out[16 * 32 + 4] as u32) >> 16) & 0xff;
        let right_val = ((out[16 * 32 + 28] as u32) >> 16) & 0xff;
        assert!(left_val < 40);
        assert!(right_val > 215);
    }

    #[test]
    fn rejects_invalid_dimensions_and_oversized_target() {
        let src = vec![0i32; 4];
        assert!(upscale_argb(&src, 0, 2, 4, 4, 1).is_err());
        assert!(upscale_argb(&src, 2, 3, 4, 6, 1).is_err());
        assert!(upscale_argb(&src, 2, 2, 5000, 5000, 3).is_err());
    }
}
