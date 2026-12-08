use std::collections::VecDeque;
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

#[inline]
fn luma_of(p: &[f32; 4]) -> f32 {
    0.299 * p[1] + 0.587 * p[2] + 0.114 * p[3]
}

#[inline]
fn luma_u8(px: i32) -> u8 {
    let u = px as u32;
    let r = (u >> 16) & 0xff;
    let g = (u >> 8) & 0xff;
    let b = u & 0xff;
    ((299 * r + 587 * g + 114 * b) / 1000) as u8
}

fn horizontal_luma_mean(buf: &[i32], w: usize, y: usize, radius: usize) -> Vec<f32> {
    let row = &buf[y * w..(y + 1) * w];
    let mut prefix = vec![0.0f32; w + 1];
    for (x, &px) in row.iter().enumerate() {
        prefix[x + 1] = prefix[x] + luma_u8(px) as f32;
    }
    let mut out = vec![0.0f32; w];
    for (x, slot) in out.iter_mut().enumerate() {
        let lo = x.saturating_sub(radius);
        let hi = (x + radius).min(w - 1);
        *slot = (prefix[hi + 1] - prefix[lo]) / (hi - lo + 1) as f32;
    }
    out
}

/// Detail enhancement on the luma channel.
///
/// The gain never collapses on saturated pixels, so black/white line art is sharpened
/// (a plain CAS weight is exactly zero when a neighborhood touches 0 or 255). A second,
/// low-frequency term uses a blur radius tied to the upscale factor, so the added
/// acutance is not fully averaged away when the reader scales the page down to the
/// viewport.
fn apply_detail_sharpen(buf: &[i32], w: usize, h: usize, strength: f32, upscale: f32) -> Vec<i32> {
    if w < 3 || h < 3 || strength <= 0.0 {
        return buf.to_vec();
    }
    let strength = strength.clamp(0.0, 1.5);
    let radius = (upscale.round().max(1.0) as usize).clamp(1, 4);
    let mut wide_rows: VecDeque<(usize, Vec<f32>)> = VecDeque::with_capacity(radius * 2 + 1);
    let mut wide_sum = vec![0.0f32; w];
    let mut next_row = 0usize;
    let mut out = vec![0i32; w * h];

    for y in 0..h {
        let hi_row = (y + radius).min(h - 1);
        while next_row <= hi_row {
            let row = horizontal_luma_mean(buf, w, next_row, radius);
            for (sum, v) in wide_sum.iter_mut().zip(row.iter()) {
                *sum += *v;
            }
            wide_rows.push_back((next_row, row));
            next_row += 1;
        }
        let lo_row = y.saturating_sub(radius);
        while wide_rows.front().map_or(false, |(sy, _)| *sy < lo_row) {
            if let Some((_, row)) = wide_rows.pop_front() {
                for (sum, v) in wide_sum.iter_mut().zip(row.iter()) {
                    *sum -= *v;
                }
            }
        }
        let inv_wide_count = 1.0 / wide_rows.len().max(1) as f32;

        let y0 = y.saturating_sub(1);
        let y1 = (y + 1).min(h - 1);
        for x in 0..w {
            let x0 = x.saturating_sub(1);
            let x1 = (x + 1).min(w - 1);
            let center = unpack_argb(buf[y * w + x]);
            let center_luma = luma_of(&center);

            let mut weighted_luma = 0.0f32;
            let mut weight_sum = 0.0f32;
            let mut luma_min = 255.0f32;
            let mut luma_max = 0.0f32;
            let mut ch_min = [255.0f32; 4];
            let mut ch_max = [0.0f32; 4];
            for yy in y0..=y1 {
                let wy = if yy == y { 2.0 } else { 1.0 };
                for xx in x0..=x1 {
                    let wx = if xx == x { 2.0 } else { 1.0 };
                    let weight = wx * wy;
                    let p = unpack_argb(buf[yy * w + xx]);
                    let luma = luma_of(&p);
                    weighted_luma += luma * weight;
                    weight_sum += weight;
                    luma_min = luma_min.min(luma);
                    luma_max = luma_max.max(luma);
                    for c in 1..4 {
                        ch_min[c] = ch_min[c].min(p[c]);
                        ch_max[c] = ch_max[c].max(p[c]);
                    }
                }
            }

            let fine_detail = center_luma - weighted_luma / weight_sum;
            let wide_detail = center_luma - wide_sum[x] * inv_wide_count;
            let local_range = (luma_max - luma_min).clamp(0.0, 255.0);
            let range_norm = (local_range / 64.0).clamp(0.0, 1.0);
            let delta = fine_detail * strength * (0.30 + 0.45 * range_norm)
                + wide_detail * strength * (0.08 + 0.20 * range_norm);
            let headroom = 4.0 + 10.0 * range_norm;

            let mut res = [center[0], 0.0, 0.0, 0.0];
            for c in 1..4 {
                let low = (ch_min[c] - headroom).max(0.0);
                let high = (ch_max[c] + headroom).min(255.0);
                res[c] = (center[c] + delta).clamp(low, high);
            }
            out[y * w + x] = pack_argb(res[0], res[1], res[2], res[3]);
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
        current = resample_lanczos3_pass(&current, cur_w, cur_h, next_w, next_h);
        cur_w = next_w;
        cur_h = next_h;
    }
    if cur_w != dst_w || cur_h != dst_h {
        current = resample_lanczos3_pass(&current, cur_w, cur_h, dst_w, dst_h);
    }

    let upscale = dst_w as f32 / src_w as f32;
    Ok(apply_detail_sharpen(&current, dst_w, dst_h, 0.95, upscale))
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

    fn red_at(buf: &[i32], w: usize, x: usize, y: usize) -> i32 {
        (((buf[y * w + x] as u32) >> 16) & 0xff) as i32
    }

    fn max_horizontal_gradient(buf: &[i32], w: usize, h: usize) -> i32 {
        let mut max_gradient = 0;
        for y in 0..h {
            for x in 1..w {
                max_gradient = max_gradient.max((red_at(buf, w, x, y) - red_at(buf, w, x - 1, y)).abs());
            }
        }
        max_gradient
    }

    #[test]
    fn detail_pass_steepens_soft_edges_vs_plain_resample() {
        let mut src = vec![rgba(255, 255, 255, 255); 16 * 16];
        for y in 0..16 {
            for x in 0..16 {
                let v = if x <= 5 {
                    0
                } else if x >= 10 {
                    255
                } else {
                    ((x - 5) * 51) as u8
                };
                src[y * 16 + x] = rgba(255, v, v, v);
            }
        }
        let base = resample_lanczos3_pass(&src, 16, 16, 64, 64);
        let out = upscale_argb(&src, 16, 16, 64, 64, 1).unwrap();
        assert!(max_horizontal_gradient(&out, 64, 64) > max_horizontal_gradient(&base, 64, 64));
    }

    #[test]
    fn detail_pass_sharpens_saturated_line_art() {
        let mut src = vec![rgba(255, 255, 255, 255); 8 * 8];
        for y in 0..8 {
            src[y * 8 + 4] = rgba(255, 0, 0, 0);
        }
        let base = resample_lanczos3_pass(&src, 8, 8, 32, 32);
        let out = upscale_argb(&src, 8, 8, 32, 32, 1).unwrap();
        let darkest = |buf: &[i32]| buf.iter().map(|&p| (((p as u32) >> 16) & 0xff) as i32).min().unwrap();
        let brightest = |buf: &[i32]| buf.iter().map(|&p| (((p as u32) >> 16) & 0xff) as i32).max().unwrap();
        assert!(darkest(&out) <= darkest(&base));
        assert!(brightest(&out) >= brightest(&base));
        assert!(red_at(&out, 32, 4, 16) > 247);
        assert!(max_horizontal_gradient(&out, 32, 32) > max_horizontal_gradient(&base, 32, 32));
    }

    #[test]
    fn rejects_invalid_dimensions_and_oversized_target() {
        let src = vec![0i32; 4];
        assert!(upscale_argb(&src, 0, 2, 4, 4, 1).is_err());
        assert!(upscale_argb(&src, 2, 3, 4, 6, 1).is_err());
        assert!(upscale_argb(&src, 2, 2, 5000, 5000, 3).is_err());
    }
}
