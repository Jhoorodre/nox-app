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

/// Samples dominant background color around the perimeter of a text box for adaptive inpainting.
fn sample_border_color(img: &RgbaImage, x: u32, y: u32, w: u32, h: u32) -> Rgba<u8> {
    let (iw, ih) = img.dimensions();
    let (mut rs, mut gs, mut bs, mut cnt) = (0u64, 0u64, 0u64, 0u64);
    let x1 = (x + w).min(iw.saturating_sub(1));
    let y1 = (y + h).min(ih.saturating_sub(1));
    let step_x = (w / 12).max(1);
    let step_y = (h / 12).max(1);

    let mut acc = |px: u32, py: u32| {
        if px < iw && py < ih {
            let p = img.get_pixel(px, py);
            rs += p[0] as u64;
            gs += p[1] as u64;
            bs += p[2] as u64;
            cnt += 1;
        }
    };

    let mut cx = x;
    while cx <= x1 {
        acc(cx, y.saturating_sub(2));
        acc(cx, (y1 + 2).min(ih.saturating_sub(1)));
        cx += step_x;
    }
    let mut cy = y;
    while cy <= y1 {
        acc(x.saturating_sub(2), cy);
        acc((x1 + 2).min(iw.saturating_sub(1)), cy);
        cy += step_y;
    }
    if cnt == 0 {
        Rgba([255, 255, 255, 255])
    } else {
        Rgba([(rs / cnt) as u8, (gs / cnt) as u8, (bs / cnt) as u8, 255])
    }
}

fn contrasting_ink(bg: Rgba<u8>) -> Rgba<u8> {
    let luma = 0.299 * bg[0] as f32 + 0.587 * bg[1] as f32 + 0.114 * bg[2] as f32;
    if luma < 128.0 {
        Rgba([250, 250, 255, 255])
    } else {
        Rgba([14, 14, 18, 255])
    }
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

/// Cleans detected text boxes with adaptive background fill + renders centered translated lettering.
pub fn render_translated_page(
    original: &RgbaImage,
    regions: &[TextRegion],
    font_bytes: &[u8],
) -> Result<RgbaImage, String> {
    let font = FontRef::try_from_slice(font_bytes).map_err(|e| format!("Fonte inválida: {e}"))?;
    let mut out = original.clone();
    let (iw, ih) = out.dimensions();

    for r in regions {
        if r.translated_text.trim().is_empty() || r.w < 8 || r.h < 8 {
            continue;
        }
        let bg = sample_border_color(&out, r.x, r.y, r.w, r.h);
        let ink = contrasting_ink(bg);
        let x0 = r.x.min(iw);
        let y0 = r.y.min(ih);
        let x1 = (r.x + r.w).min(iw);
        let y1 = (r.y + r.h).min(ih);

        // Adaptive box fill preserving outer border contour
        for py in y0..y1 {
            for px in x0..x1 {
                out.put_pixel(px, py, bg);
            }
        }

        // Fit font scale inside box with horizontal + vertical centering
        let pad_x = (r.w as f32 * 0.08).max(3.0);
        let pad_y = (r.h as f32 * 0.08).max(3.0);
        let avail_w = (r.w as f32 - pad_x * 2.0).max(8.0);
        let avail_h = (r.h as f32 - pad_y * 2.0).max(8.0);

        let mut chosen_scale = 12.0f32;
        let mut chosen_lines = wrap_text(&r.translated_text, 16);
        for candidate_px in (10..=42).rev() {
            let px = candidate_px as f32;
            let approx_chars = ((avail_w / (px * 0.56)).floor() as usize).max(4);
            let lines = wrap_text(&r.translated_text, approx_chars);
            let line_h = px * 1.18;
            if (lines.len() as f32) * line_h <= avail_h {
                chosen_scale = px;
                chosen_lines = lines;
                break;
            }
        }

        let scale = PxScale::from(chosen_scale);
        let scaled = font.as_scaled(scale);
        let line_h = chosen_scale * 1.18;
        let total_h = chosen_lines.len() as f32 * line_h;
        let start_y = y0 as f32 + pad_y + (avail_h - total_h).max(0.0) * 0.5 + scaled.ascent();

        for (li, line) in chosen_lines.iter().enumerate() {
            let line_w: f32 = line
                .chars()
                .map(|ch| scaled.h_advance(scaled.glyph_id(ch)))
                .sum();
            let mut pen_x = x0 as f32 + pad_x + (avail_w - line_w).max(0.0) * 0.5;
            let pen_y = start_y + li as f32 * line_h;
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
                            let a = cov.clamp(0.0, 1.0);
                            dst[0] = (ink[0] as f32 * a + dst[0] as f32 * (1.0 - a)) as u8;
                            dst[1] = (ink[1] as f32 * a + dst[1] as f32 * (1.0 - a)) as u8;
                            dst[2] = (ink[2] as f32 * a + dst[2] as f32 * (1.0 - a)) as u8;
                            dst[3] = 255;
                        }
                    });
                }
                pen_x += scaled.h_advance(scaled.glyph_id(ch));
            }
        }
    }
    Ok(out)
}
