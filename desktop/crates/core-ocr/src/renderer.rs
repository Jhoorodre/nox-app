use ab_glyph::{Font, FontRef, PxScale, ScaleFont};
use image::{Rgba, RgbaImage};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TextRegion {
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
    pub source_text: String,
    pub translated_text: String,
    #[serde(default)]
    pub confidence: f32,
    #[serde(default)]
    pub is_vertical: bool,
}

fn default_true() -> bool {
    true
}

fn default_font_preset() -> i32 {
    3
}

/// Visual rendering options matching Android / Desktop translation preferences.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderOptions {
    #[serde(default = "default_true")]
    pub keep_stylized_original: bool,
    #[serde(default = "default_true")]
    pub font_per_balloon_type: bool,
    #[serde(default)]
    pub blend_lettering_into_art: bool,
    #[serde(default = "default_true")]
    pub balloon_contour_fitting: bool,
    #[serde(default = "default_true")]
    pub hybrid_inpainting: bool,
    #[serde(default = "default_font_preset")]
    pub font_preset: i32,
    #[serde(default)]
    pub stylized_indices: Vec<usize>,
}

impl Default for RenderOptions {
    fn default() -> Self {
        Self {
            keep_stylized_original: true,
            font_per_balloon_type: true,
            blend_lettering_into_art: false,
            balloon_contour_fitting: true,
            hybrid_inpainting: true,
            font_preset: default_font_preset(),
            stylized_indices: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum BalloonType {
    Dialogue,
    Shout,
    Whisper,
    Narration,
}

struct BorderSamples {
    top: Vec<Rgba<u8>>,
    bottom: Vec<Rgba<u8>>,
    left: Vec<Rgba<u8>>,
    right: Vec<Rgba<u8>>,
    mean: Rgba<u8>,
    median: Rgba<u8>,
    luma_std: f32,
    mean_chroma: f32,
}

fn channel_median(vals: &mut [u8]) -> u8 {
    if vals.is_empty() {
        return 255;
    }
    vals.sort_unstable();
    vals[vals.len() / 2]
}

fn collect_border_samples(img: &RgbaImage, x: u32, y: u32, w: u32, h: u32) -> BorderSamples {
    let (iw, ih) = img.dimensions();
    let x1 = (x + w.saturating_sub(1)).min(iw.saturating_sub(1));
    let y1 = (y + h.saturating_sub(1)).min(ih.saturating_sub(1));
    let top_y = y.saturating_sub(2).min(ih.saturating_sub(1));
    let bot_y = (y1 + 2).min(ih.saturating_sub(1));
    let left_x = x.saturating_sub(2).min(iw.saturating_sub(1));
    let right_x = (x1 + 2).min(iw.saturating_sub(1));

    let samples_x = w.max(1) as usize;
    let samples_y = h.max(1) as usize;
    let mut top = Vec::with_capacity(samples_x);
    let mut bottom = Vec::with_capacity(samples_x);
    let mut left = Vec::with_capacity(samples_y);
    let mut right = Vec::with_capacity(samples_y);
    let mut all_r = Vec::new();
    let mut all_g = Vec::new();
    let mut all_b = Vec::new();
    let mut lumas = Vec::new();
    let mut chroma_sum = 0.0f32;
    let (mut rs, mut gs, mut bs, mut cnt) = (0u64, 0u64, 0u64, 0u64);

    let mut push_stats = |p: Rgba<u8>| {
        rs += p[0] as u64;
        gs += p[1] as u64;
        bs += p[2] as u64;
        all_r.push(p[0]);
        all_g.push(p[1]);
        all_b.push(p[2]);
        let luma = 0.299 * p[0] as f32 + 0.587 * p[1] as f32 + 0.114 * p[2] as f32;
        lumas.push(luma);
        let max_c = p[0].max(p[1]).max(p[2]) as f32;
        let min_c = p[0].min(p[1]).min(p[2]) as f32;
        chroma_sum += max_c - min_c;
        cnt += 1;
    };

    for dx in 0..w.max(1) {
        let px = (x + dx).min(iw.saturating_sub(1));
        let pt = *img.get_pixel(px, top_y);
        let pb = *img.get_pixel(px, bot_y);
        top.push(pt);
        bottom.push(pb);
        push_stats(pt);
        push_stats(pb);
    }
    for dy in 0..h.max(1) {
        let py = (y + dy).min(ih.saturating_sub(1));
        let pl = *img.get_pixel(left_x, py);
        let pr = *img.get_pixel(right_x, py);
        left.push(pl);
        right.push(pr);
        push_stats(pl);
        push_stats(pr);
    }

    if cnt == 0 {
        let white = Rgba([255, 255, 255, 255]);
        return BorderSamples {
            top,
            bottom,
            left,
            right,
            mean: white,
            median: white,
            luma_std: 0.0,
            mean_chroma: 0.0,
        };
    }

    let mean = Rgba([(rs / cnt) as u8, (gs / cnt) as u8, (bs / cnt) as u8, 255]);
    let median = Rgba([
        channel_median(&mut all_r),
        channel_median(&mut all_g),
        channel_median(&mut all_b),
        255,
    ]);
    let mean_luma = lumas.iter().sum::<f32>() / lumas.len() as f32;
    let var = lumas
        .iter()
        .map(|l| {
            let d = l - mean_luma;
            d * d
        })
        .sum::<f32>()
        / lumas.len() as f32;

    BorderSamples {
        top,
        bottom,
        left,
        right,
        mean,
        median,
        luma_std: var.sqrt(),
        mean_chroma: chroma_sum / cnt as f32,
    }
}

/// Conservatively identifies stylized artwork/SFX regions from border texture & color variance.
pub fn is_region_stylized(img: &RgbaImage, region: &TextRegion) -> bool {
    if region.w < 8 || region.h < 8 {
        return false;
    }
    let samples = collect_border_samples(img, region.x, region.y, region.w, region.h);
    let low_conf_sfx = region.confidence > 0.0
        && region.confidence < 0.42
        && (samples.luma_std > 42.0 || samples.mean_chroma > 48.0);
    let vibrant_textured_art = samples.mean_chroma > 65.0 && samples.luma_std > 50.0;
    // Wide horizontal speech lines in monochrome manga naturally exceed 5:1 and may touch
    // dark glyph edges (high luma_std). Only treat extreme banners as stylized art when colorful.
    let extreme_banner =
        (region.w > region.h.saturating_mul(5) || region.h > region.w.saturating_mul(5))
            && samples.luma_std > 35.0
            && samples.mean_chroma > 30.0;
    low_conf_sfx || vibrant_textured_art || extreme_banner
}

fn contrasting_ink(bg: Rgba<u8>) -> Rgba<u8> {
    let luma = 0.299 * bg[0] as f32 + 0.587 * bg[1] as f32 + 0.114 * bg[2] as f32;
    if luma < 128.0 {
        Rgba([250, 250, 255, 255])
    } else {
        Rgba([14, 14, 18, 255])
    }
}

fn classify_balloon(region: &TextRegion, bg: Rgba<u8>) -> BalloonType {
    let txt = region.translated_text.trim();
    let luma = 0.299 * bg[0] as f32 + 0.587 * bg[1] as f32 + 0.114 * bg[2] as f32;
    if txt.ends_with('!') || txt.chars().filter(|c| c.is_alphabetic()).count() >= 4
        && txt
            .chars()
            .filter(|c| c.is_alphabetic())
            .all(|c| c.is_uppercase())
    {
        BalloonType::Shout
    } else if txt.starts_with('(') || txt.contains("...") {
        BalloonType::Whisper
    } else if region.w as f32 > region.h as f32 * 2.4 && luma < 230.0 {
        BalloonType::Narration
    } else {
        BalloonType::Dialogue
    }
}

fn smoothstep(edge0: f32, edge1: f32, x: f32) -> f32 {
    if (edge1 - edge0).abs() < f32::EPSILON {
        return if x < edge0 { 0.0 } else { 1.0 };
    }
    let t = ((x - edge0) / (edge1 - edge0)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Signed distance to a rounded rectangle centered at `(cx, cy)` (negative inside).
fn rounded_rect_sdf(px: f32, py: f32, cx: f32, cy: f32, half_w: f32, half_h: f32, radius: f32) -> f32 {
    let r = radius.min(half_w).min(half_h).max(0.0);
    let dx = (px - cx).abs() - (half_w - r);
    let dy = (py - cy).abs() - (half_h - r);
    let outside = (dx.max(0.0).powi(2) + dy.max(0.0).powi(2)).sqrt();
    let inside = dx.max(dy).min(0.0);
    outside + inside - r
}

fn compute_mask_alpha(
    px: u32,
    py: u32,
    x0: u32,
    y0: u32,
    x1: u32,
    y1: u32,
    contour_fitting: bool,
    feather: bool,
) -> f32 {
    let w = (x1.saturating_sub(x0)) as f32;
    let h = (y1.saturating_sub(y0)) as f32;
    let cx = x0 as f32 + w * 0.5;
    let cy = y0 as f32 + h * 0.5;
    let fx = px as f32 + 0.5;
    let fy = py as f32 + 0.5;

    let radius = if contour_fitting {
        if w > h * 2.5 || h > w * 2.5 {
            // Avoid shaving the first/last letters on wide horizontal speech lines.
            (w.min(h) * 0.14).clamp(2.5, 10.0)
        } else {
            (w.min(h) * 0.34).clamp(4.0, 28.0)
        }
    } else {
        0.0
    };
    let sdf = rounded_rect_sdf(fx, fy, cx, cy, w * 0.5, h * 0.5, radius);

    if !contour_fitting && !feather {
        return 1.0;
    }
    let feather_px = if feather {
        if w > h * 2.5 || h > w * 2.5 {
            (w.min(h) * 0.06).clamp(1.2, 3.0)
        } else {
            (w.min(h) * 0.14).clamp(2.5, 10.0)
        }
    } else {
        1.4
    };
    // SDF is <= 0 inside the shape; fade smoothly from 1.0 deep inside to 0.0 at boundary.
    1.0 - smoothstep(-feather_px, 0.25, sdf)
}

#[inline]
fn color_dist_l1(a: Rgba<u8>, b: Rgba<u8>) -> i32 {
    (a[0] as i32 - b[0] as i32).abs()
        + (a[1] as i32 - b[1] as i32).abs()
        + (a[2] as i32 - b[2] as i32).abs()
}

/// Computes an adaptive expanded erase box when a tight DBNet text-line box slices
/// through bold glyph ascenders/descenders, halting cleanly at balloon background margins
/// or solid dark balloon border strokes.
fn expand_erase_box_for_clipped_glyphs(
    img: &RgbaImage,
    x0: u32,
    y0: u32,
    x1: u32,
    y1: u32,
    bg: Rgba<u8>,
) -> (u32, u32, u32, u32, bool) {
    let (iw, ih) = img.dimensions();
    let w = x1.saturating_sub(x0);
    let h = y1.saturating_sub(y0);
    if w == 0 || h == 0 {
        return (x0, y0, x1, y1, false);
    }

    let ink_thresh = 60;
    let row_ink_frac = |y: u32, lx: u32, rx: u32| -> f32 {
        let len = rx.saturating_sub(lx).max(1);
        let mut ink = 0u32;
        for px in lx..rx {
            if color_dist_l1(*img.get_pixel(px, y), bg) > ink_thresh {
                ink += 1;
            }
        }
        ink as f32 / len as f32
    };
    let col_ink_frac = |x: u32, ty: u32, by: u32| -> f32 {
        let len = by.saturating_sub(ty).max(1);
        let mut ink = 0u32;
        for py in ty..by {
            if color_dist_l1(*img.get_pixel(x, py), bg) > ink_thresh {
                ink += 1;
            }
        }
        ink as f32 / len as f32
    };

    let max_exp_y = ((h as f32 * 0.85).round() as u32).clamp(14, 38);
    let max_exp_x = ((h as f32 * 0.65).round() as u32).clamp(12, 30);
    let is_vert_border = |x: u32, ty: u32, by: u32| -> bool {
        if col_ink_frac(x, ty, by) < 0.80 {
            return false;
        }
        let above = ty.saturating_sub(3);
        let below = (by + 2).min(ih.saturating_sub(1));
        color_dist_l1(*img.get_pixel(x, above), bg) > ink_thresh
            && color_dist_l1(*img.get_pixel(x, below), bg) > ink_thresh
    };
    let mut expanded = false;

    let mut ey0 = y0;
    if y0 > 0 {
        let f_out = row_ink_frac(y0 - 1, x0, x1);
        if f_out > 0.015 && f_out < 0.80 {
            let mut clean = 0u32;
            let limit = y0.saturating_sub(max_exp_y);
            let mut y = y0;
            while y > limit {
                y -= 1;
                let f = row_ink_frac(y, x0, x1);
                if f >= 0.80 {
                    break;
                }
                ey0 = y;
                expanded = true;
                if f <= 0.015 {
                    clean += 1;
                    if clean >= 4 {
                        break;
                    }
                } else {
                    clean = 0;
                }
            }
        }
    }

    let mut ey1 = y1;
    if y1 < ih {
        let f_out = row_ink_frac(y1, x0, x1);
        if f_out > 0.015 && f_out < 0.80 {
            let mut clean = 0u32;
            let limit = (y1 + max_exp_y).min(ih);
            let mut y = y1;
            while y < limit {
                let f = row_ink_frac(y, x0, x1);
                if f >= 0.80 {
                    break;
                }
                ey1 = y + 1;
                expanded = true;
                if f <= 0.015 {
                    clean += 1;
                    if clean >= 4 {
                        break;
                    }
                } else {
                    clean = 0;
                }
                y += 1;
            }
        }
    }

    let mut ex0 = x0;
    if x0 > 0 {
        let f_out = col_ink_frac(x0 - 1, ey0, ey1);
        if f_out > 0.015 && !is_vert_border(x0 - 1, ey0, ey1) {
            let mut clean = 0u32;
            let limit = x0.saturating_sub(max_exp_x);
            let mut x = x0;
            while x > limit {
                x -= 1;
                if is_vert_border(x, ey0, ey1) {
                    break;
                }
                let f = col_ink_frac(x, ey0, ey1);
                ex0 = x;
                expanded = true;
                if f <= 0.015 {
                    clean += 1;
                    if clean >= 4 {
                        break;
                    }
                } else {
                    clean = 0;
                }
            }
        }
    }

    let mut ex1 = x1;
    if x1 < iw {
        let f_out = col_ink_frac(x1, ey0, ey1);
        if f_out > 0.015 && !is_vert_border(x1, ey0, ey1) {
            let mut clean = 0u32;
            let limit = (x1 + max_exp_x).min(iw);
            let mut x = x1;
            while x < limit {
                if is_vert_border(x, ey0, ey1) {
                    break;
                }
                let f = col_ink_frac(x, ey0, ey1);
                ex1 = x + 1;
                expanded = true;
                if f <= 0.015 {
                    clean += 1;
                    if clean >= 4 {
                        break;
                    }
                } else {
                    clean = 0;
                }
                x += 1;
            }
        }
    }

    (ex0, ey0, ex1, ey1, expanded)
}

fn clamp_outlier_to_median(px: Rgba<u8>, median: Rgba<u8>) -> Rgba<u8> {
    let diff = (px[0] as i32 - median[0] as i32).abs()
        + (px[1] as i32 - median[1] as i32).abs()
        + (px[2] as i32 - median[2] as i32).abs();
    if diff > 140 {
        // Suppress dark outline spikes crossing perimeter samples so streaks don't bleed inward.
        median
    } else {
        px
    }
}

fn sample_hybrid_inpaint_pixel(samples: &BorderSamples, dx: usize, dy: usize, w: usize, h: usize) -> Rgba<u8> {
    let u = if w > 1 { dx as f32 / (w - 1) as f32 } else { 0.5 };
    let v = if h > 1 { dy as f32 / (h - 1) as f32 } else { 0.5 };

    let top_px = samples
        .top
        .get(dx.min(samples.top.len().saturating_sub(1)))
        .copied()
        .unwrap_or(samples.median);
    let bot_px = samples
        .bottom
        .get(dx.min(samples.bottom.len().saturating_sub(1)))
        .copied()
        .unwrap_or(samples.median);
    let left_px = samples
        .left
        .get(dy.min(samples.left.len().saturating_sub(1)))
        .copied()
        .unwrap_or(samples.median);
    let right_px = samples
        .right
        .get(dy.min(samples.right.len().saturating_sub(1)))
        .copied()
        .unwrap_or(samples.median);

    let t = clamp_outlier_to_median(top_px, samples.median);
    let b = clamp_outlier_to_median(bot_px, samples.median);
    let l = clamp_outlier_to_median(left_px, samples.median);
    let r = clamp_outlier_to_median(right_px, samples.median);

    let mut out = [0u8; 4];
    for c in 0..3 {
        let horiz = l[c] as f32 * (1.0 - u) + r[c] as f32 * u;
        let vert = t[c] as f32 * (1.0 - v) + b[c] as f32 * v;
        let bilinear = 0.5 * (horiz + vert);
        let blended = bilinear * 0.65 + samples.median[c] as f32 * 0.35;
        out[c] = blended.round().clamp(0.0, 255.0) as u8;
    }
    out[3] = 255;
    Rgba(out)
}

fn wrap_text(text: &str, max_chars_per_line: usize) -> Vec<String> {
    let mut lines = Vec::new();
    let mut cur = String::new();
    for word in text.split_whitespace() {
        if cur.is_empty() {
            cur.push_str(word);
        } else if cur.chars().count() + 1 + word.chars().count() <= max_chars_per_line {
            cur.push(' ');
            cur.push_str(word);
        } else {
            lines.push(std::mem::take(&mut cur));
            cur.push_str(word);
        }
    }
    if !cur.is_empty() {
        lines.push(cur);
    }
    lines
}

fn draw_glyph_pass(
    out: &mut RgbaImage,
    font: &FontRef<'_>,
    scaled: &ab_glyph::PxScaleFont<&FontRef<'_>>,
    lines: &[String],
    x0: u32,
    pad_x: f32,
    avail_w: f32,
    start_y: f32,
    line_h: f32,
    color: Rgba<u8>,
    alpha_scale: f32,
    offset_x: f32,
    offset_y: f32,
) {
    let (iw, ih) = out.dimensions();
    for (li, line) in lines.iter().enumerate() {
        let line_w: f32 = line
            .chars()
            .map(|ch| scaled.h_advance(scaled.glyph_id(ch)))
            .sum();
        let mut pen_x = x0 as f32 + pad_x + (avail_w - line_w).max(0.0) * 0.5 + offset_x;
        let pen_y = start_y + li as f32 * line_h + offset_y;
        for ch in line.chars() {
            let mut glyph = scaled.scaled_glyph(ch);
            glyph.position = ab_glyph::point(pen_x, pen_y);
            if let Some(outlined) = font.outline_glyph(glyph) {
                let bounds = outlined.px_bounds();
                outlined.draw(|gx, gy, cov| {
                    let tx = bounds.min.x as i32 + gx as i32;
                    let ty = bounds.min.y as i32 + gy as i32;
                    if tx >= 0 && ty >= 0 && (tx as u32) < iw && (ty as u32) < ih {
                        let dst = out.get_pixel_mut(tx as u32, ty as u32);
                        let a = (cov * alpha_scale).clamp(0.0, 1.0);
                        dst[0] = (color[0] as f32 * a + dst[0] as f32 * (1.0 - a)) as u8;
                        dst[1] = (color[1] as f32 * a + dst[1] as f32 * (1.0 - a)) as u8;
                        dst[2] = (color[2] as f32 * a + dst[2] as f32 * (1.0 - a)) as u8;
                        dst[3] = 255;
                    }
                });
            }
            pen_x += scaled.h_advance(scaled.glyph_id(ch));
        }
    }
}

/// Cleans detected text boxes with adaptive background fill + renders centered translated lettering
/// using `RenderOptions::default()`.
pub fn render_translated_page(
    original: &RgbaImage,
    regions: &[TextRegion],
    font_bytes: &[u8],
) -> Result<RgbaImage, String> {
    render_translated_page_with_options(original, regions, font_bytes, &RenderOptions::default())
}

/// Cleans detected text boxes and renders translated lettering honoring `RenderOptions`.
pub fn render_translated_page_with_options(
    original: &RgbaImage,
    regions: &[TextRegion],
    font_bytes: &[u8],
    options: &RenderOptions,
) -> Result<RgbaImage, String> {
    let font = FontRef::try_from_slice(font_bytes).map_err(|e| format!("Fonte inválida: {e}"))?;
    let mut out = original.clone();
    let (iw, ih) = out.dimensions();

    for (idx, r) in regions.iter().enumerate() {
        if r.translated_text.trim().is_empty() || r.w < 8 || r.h < 8 {
            continue;
        }
        if options.keep_stylized_original
            && (options.stylized_indices.contains(&idx) || is_region_stylized(original, r))
        {
            continue;
        }

        let raw_x0 = r.x.min(iw);
        let raw_y0 = r.y.min(ih);
        let raw_x1 = (r.x + r.w).min(iw);
        let raw_y1 = (r.y + r.h).min(ih);
        let raw_w = raw_x1.saturating_sub(raw_x0);
        let raw_h = raw_y1.saturating_sub(raw_y0);
        if raw_w == 0 || raw_h == 0 {
            continue;
        }

        let init_samples = collect_border_samples(&out, raw_x0, raw_y0, raw_w, raw_h);
        let init_bg = if options.hybrid_inpainting {
            init_samples.median
        } else {
            init_samples.mean
        };
        let (x0, y0, x1, y1, was_expanded) =
            expand_erase_box_for_clipped_glyphs(&out, raw_x0, raw_y0, raw_x1, raw_y1, init_bg);
        let rw = x1.saturating_sub(x0) as usize;
        let rh = y1.saturating_sub(y0) as usize;
        if rw == 0 || rh == 0 {
            continue;
        }

        let samples = if was_expanded {
            collect_border_samples(&out, x0, y0, rw as u32, rh as u32)
        } else {
            init_samples
        };
        let base_bg = if options.hybrid_inpainting {
            samples.median
        } else {
            samples.mean
        };
        let ink = contrasting_ink(base_bg);
        let uniform_balloon = was_expanded && samples.luma_std < 22.0 && samples.mean_chroma < 18.0;
        let feather = !uniform_balloon && (options.blend_lettering_into_art || options.hybrid_inpainting);

        // Clean background using flat fill or contour-fitted + feathered hybrid inpainting.
        for py in y0..y1 {
            for px in x0..x1 {
                let mask_a = if uniform_balloon {
                    1.0
                } else {
                    compute_mask_alpha(
                        px,
                        py,
                        x0,
                        y0,
                        x1,
                        y1,
                        options.balloon_contour_fitting,
                        feather,
                    )
                };
                if mask_a <= 0.001 {
                    continue;
                }
                let fill = if uniform_balloon {
                    samples.median
                } else if options.hybrid_inpainting {
                    sample_hybrid_inpaint_pixel(&samples, (px - x0) as usize, (py - y0) as usize, rw, rh)
                } else {
                    samples.mean
                };
                let dst = out.get_pixel_mut(px, py);
                if mask_a >= 0.999 {
                    *dst = fill;
                } else {
                    dst[0] = (fill[0] as f32 * mask_a + dst[0] as f32 * (1.0 - mask_a)).round() as u8;
                    dst[1] = (fill[1] as f32 * mask_a + dst[1] as f32 * (1.0 - mask_a)).round() as u8;
                    dst[2] = (fill[2] as f32 * mask_a + dst[2] as f32 * (1.0 - mask_a)).round() as u8;
                    dst[3] = 255;
                }
            }
        }

        // Typographic tuning per preset and balloon category.
        let balloon_type = if options.font_per_balloon_type {
            classify_balloon(r, base_bg)
        } else {
            BalloonType::Dialogue
        };
        let preset_scale_factor = match options.font_preset {
            0 => 0.90,
            1 => 0.96,
            2 => 1.04,
            4.. => 1.08,
            _ => 1.00,
        };
        let (type_pad_ratio, type_line_ratio, type_scale_cap, faux_bold) = match balloon_type {
            BalloonType::Shout => (0.05, 1.08, 52, true),
            BalloonType::Whisper => (0.10, 1.22, 34, false),
            BalloonType::Narration => (0.08, 1.18, 38, false),
            BalloonType::Dialogue => (0.06, 1.14, 48, options.font_preset >= 4),
        };

        let box_w = rw as f32;
        let box_h = rh as f32;
        let pad_x = (box_w * type_pad_ratio).max(3.0).min(18.0);
        let pad_y = if uniform_balloon {
            (box_h * 0.04).max(2.0).min(8.0)
        } else {
            (box_h * type_pad_ratio).max(3.0).min(14.0)
        };
        let avail_w = (box_w - pad_x * 2.0).max(8.0);
        let avail_h = (box_h - pad_y * 2.0).max(8.0);

        let mut chosen_scale = 12.0f32;
        let mut chosen_lines = wrap_text(&r.translated_text, 16);
        for candidate_px in (10..=type_scale_cap).rev() {
            let px = (candidate_px as f32 * preset_scale_factor).max(9.0);
            let approx_chars = ((avail_w / (px * 0.56)).floor() as usize).max(4);
            let lines = wrap_text(&r.translated_text, approx_chars);
            let line_h = px * type_line_ratio;
            if (lines.len() as f32) * line_h <= avail_h {
                chosen_scale = px;
                chosen_lines = lines;
                break;
            }
        }

        let scale = PxScale::from(chosen_scale);
        let scaled = font.as_scaled(scale);
        let line_h = chosen_scale * type_line_ratio;
        let total_h = chosen_lines.len() as f32 * line_h;
        let start_y = y0 as f32 + pad_y + (avail_h - total_h).max(0.0) * 0.5 + scaled.ascent();

        if options.blend_lettering_into_art {
            // Subtle halo in local background hue helps lettering sit organically over soft art edges.
            draw_glyph_pass(
                &mut out,
                &font,
                &scaled,
                &chosen_lines,
                x0,
                pad_x,
                avail_w,
                start_y,
                line_h,
                base_bg,
                0.55,
                0.7,
                0.7,
            );
        }

        let alpha_scale = if options.blend_lettering_into_art {
            0.90
        } else {
            1.0
        };
        draw_glyph_pass(
            &mut out,
            &font,
            &scaled,
            &chosen_lines,
            x0,
            pad_x,
            avail_w,
            start_y,
            line_h,
            ink,
            alpha_scale,
            0.0,
            0.0,
        );
        if faux_bold {
            draw_glyph_pass(
                &mut out,
                &font,
                &scaled,
                &chosen_lines,
                x0,
                pad_x,
                avail_w,
                start_y,
                line_h,
                ink,
                alpha_scale * 0.45,
                0.55,
                0.0,
            );
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::Path;

    fn test_font_bytes() -> Vec<u8> {
        let p = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../src-tauri/resources/fonts/comic_neue_bold.ttf");
        std::fs::read(&p).expect("comic_neue_bold.ttf missing in resources")
    }

    fn count_diff_pixels(a: &RgbaImage, b: &RgbaImage) -> usize {
        let mut diff = 0usize;
        for (pa, pb) in a.pixels().zip(b.pixels()) {
            if pa != pb {
                diff += 1;
            }
        }
        diff
    }

    fn sample_region() -> TextRegion {
        TextRegion {
            x: 20,
            y: 20,
            w: 120,
            h: 80,
            source_text: "Hello".into(),
            translated_text: "Olá mundo".into(),
            confidence: 0.95,
            is_vertical: false,
        }
    }

    #[test]
    fn contour_fitting_preserves_corners_and_differs_from_flat_rect() {
        let font = test_font_bytes();
        // Dark outer canvas with white interior region border.
        let mut img = RgbaImage::from_pixel(160, 120, Rgba([20, 20, 20, 255]));
        for y in 18..102 {
            for x in 18..142 {
                img.put_pixel(x, y, Rgba([245, 245, 245, 255]));
            }
        }
        // Mark interior with dark text-like bar so cleaning visibly changes pixels.
        for y in 52..68 {
            for x in 40..120 {
                img.put_pixel(x, y, Rgba([10, 10, 10, 255]));
            }
        }
        // Place a contrasting 6x6 red corner block inside the box corner (should stay untouched by rounded contour).
        for y in 20..26 {
            for x in 20..26 {
                img.put_pixel(x, y, Rgba([255, 0, 0, 255]));
            }
        }

        let regions = [sample_region()];
        let flat = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: false,
                font_per_balloon_type: false,
                blend_lettering_into_art: false,
                balloon_contour_fitting: false,
                hybrid_inpainting: false,
                font_preset: 3,
                stylized_indices: Vec::new(),
            },
        )
        .unwrap();

        let contour = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: false,
                font_per_balloon_type: false,
                blend_lettering_into_art: false,
                balloon_contour_fitting: true,
                hybrid_inpainting: false,
                font_preset: 3,
                stylized_indices: Vec::new(),
            },
        )
        .unwrap();

        assert_eq!(*contour.get_pixel(20, 20), Rgba([255, 0, 0, 255]));
        assert_ne!(*flat.get_pixel(20, 20), Rgba([255, 0, 0, 255]));
        assert!(count_diff_pixels(&flat, &contour) > 20);
    }

    #[test]
    fn hybrid_inpainting_and_blend_differs_from_flat_rect() {
        let font = test_font_bytes();
        // Smooth vertical gradient background so bilinear/hybrid fill differs cleanly from flat mean.
        let mut img = RgbaImage::new(160, 120);
        for y in 0..120 {
            let v = (180 + (y * 70) / 120) as u8;
            for x in 0..160 {
                img.put_pixel(x, y, Rgba([v, v.saturating_sub(10), 250, 255]));
            }
        }
        let regions = [sample_region()];

        let flat = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: false,
                font_per_balloon_type: false,
                blend_lettering_into_art: false,
                balloon_contour_fitting: false,
                hybrid_inpainting: false,
                font_preset: 3,
                stylized_indices: Vec::new(),
            },
        )
        .unwrap();

        let hybrid_blend = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: false,
                font_per_balloon_type: false,
                blend_lettering_into_art: true,
                balloon_contour_fitting: true,
                hybrid_inpainting: true,
                font_preset: 3,
                stylized_indices: Vec::new(),
            },
        )
        .unwrap();

        assert!(count_diff_pixels(&flat, &hybrid_blend) > 500);
    }

    #[test]
    fn keep_stylized_original_skips_explicit_and_multicolor_sfx_regions() {
        let font = test_font_bytes();
        let mut img = RgbaImage::new(160, 120);
        for y in 0..120 {
            for x in 0..160 {
                // High-chroma, high-luminance-contrast stripes mimic colorful stylized SFX art.
                let px = if ((x + y) / 2) % 2 == 0 {
                    Rgba([255, 255, 0, 255])
                } else {
                    Rgba([20, 10, 240, 255])
                };
                img.put_pixel(x, y, px);
            }
        }
        let regions = [sample_region()];
        assert!(is_region_stylized(&img, &regions[0]));

        let skipped_auto = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: true,
                ..RenderOptions::default()
            },
        )
        .unwrap();
        assert_eq!(count_diff_pixels(&img, &skipped_auto), 0);

        let plain = RgbaImage::from_pixel(160, 120, Rgba([250, 250, 250, 255]));
        let skipped_explicit = render_translated_page_with_options(
            &plain,
            &regions,
            &font,
            &RenderOptions {
                keep_stylized_original: true,
                stylized_indices: vec![0],
                ..RenderOptions::default()
            },
        )
        .unwrap();
        assert_eq!(count_diff_pixels(&plain, &skipped_explicit), 0);
    }

    #[test]
    fn font_preset_and_balloon_type_change_rendered_output() {
        let font = test_font_bytes();
        let img = RgbaImage::from_pixel(160, 120, Rgba([250, 250, 250, 255]));
        let shout = [TextRegion {
            translated_text: "PERIGO!".into(),
            ..sample_region()
        }];
        let p0 = render_translated_page_with_options(
            &img,
            &shout,
            &font,
            &RenderOptions {
                font_preset: 0,
                font_per_balloon_type: false,
                ..RenderOptions::default()
            },
        )
        .unwrap();
        let p4 = render_translated_page_with_options(
            &img,
            &shout,
            &font,
            &RenderOptions {
                font_preset: 4,
                font_per_balloon_type: true,
                ..RenderOptions::default()
            },
        )
        .unwrap();
        assert!(count_diff_pixels(&p0, &p4) > 20);
        let default_res = render_translated_page(&img, &shout, &font).unwrap();
        assert!(count_diff_pixels(&img, &default_res) > 20);
    }

    #[test]
    fn wide_monochrome_dialogue_balloon_is_not_skipped_as_stylized() {
        let font = test_font_bytes();
        // White balloon with dark monochrome text touching border edges, ratio > 5:1 (420x48).
        let mut img = RgbaImage::from_pixel(500, 120, Rgba([255, 255, 255, 255]));
        for x in 40..460 {
            if (x / 10) % 2 == 0 {
                img.put_pixel(x, 36, Rgba([0, 0, 0, 255]));
                img.put_pixel(x, 83, Rgba([0, 0, 0, 255]));
            }
        }
        let regions = [TextRegion {
            x: 40,
            y: 36,
            w: 420,
            h: 48,
            source_text: "HEY! ARE YOU READY".into(),
            translated_text: "EI! VOCE ESTA PRONTO".into(),
            confidence: 0.92,
            is_vertical: false,
        }];
        assert!(!is_region_stylized(&img, &regions[0]));
        let rendered = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions::default(),
        )
        .unwrap();
        assert!(count_diff_pixels(&img, &rendered) > 50);
    }

    #[test]
    fn tight_box_slicing_bold_glyphs_erases_full_stroke_extent() {
        let font = test_font_bytes();
        // White speech balloon bordered by solid black lines at y=10..14 and y=106..110.
        let mut img = RgbaImage::from_pixel(460, 120, Rgba([255, 255, 255, 255]));
        for x in 20..440 {
            for by in 10..14 {
                img.put_pixel(x, by, Rgba([0, 0, 0, 255]));
            }
            for by in 106..110 {
                img.put_pixel(x, by, Rgba([0, 0, 0, 255]));
            }
        }
        // Bold vertical English-like strokes spanning y=32..80 (48px tall)
        for sx in (60..390).step_by(24) {
            for py in 32..80 {
                for px in sx..(sx + 6) {
                    img.put_pixel(px, py, Rgba([0, 0, 0, 255]));
                }
            }
        }
        // Tight shrunk DBNet box slicing only the middle band y=44..66 (22px tall)
        let regions = [TextRegion {
            x: 62,
            y: 44,
            w: 332,
            h: 22,
            source_text: "HEY ARE YOU READY".into(),
            translated_text: "OK".into(),
            confidence: 0.96,
            is_vertical: false,
        }];
        let rendered = render_translated_page_with_options(
            &img,
            &regions,
            &font,
            &RenderOptions::default(),
        )
        .unwrap();
        // Upper/lower clipped stroke fragments far from the centered "OK" must be cleanly white.
        assert_eq!(*rendered.get_pixel(61, 34), Rgba([255, 255, 255, 255]));
        assert_eq!(*rendered.get_pixel(61, 78), Rgba([255, 255, 255, 255]));
        // Solid balloon border must stay completely intact!
        assert_eq!(*rendered.get_pixel(100, 12), Rgba([0, 0, 0, 255]));
        assert_eq!(*rendered.get_pixel(100, 108), Rgba([0, 0, 0, 255]));
    }
}
