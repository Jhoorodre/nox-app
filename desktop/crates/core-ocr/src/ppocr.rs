use crate::renderer::TextRegion;
use image::{imageops::FilterType, RgbImage};
use ort::session::{builder::GraphOptimizationLevel, Session};
use ort::value::TensorRef;
use std::path::Path;

/// Parses the character dictionary from PaddleOCR PP-OCRv6 `inference.yml`.
pub fn load_ppocr_dict(yml_path: &Path) -> Result<Vec<String>, String> {
    let raw = std::fs::read_to_string(yml_path).map_err(|e| format!("Erro lendo dict PP-OCR: {e}"))?;
    let mut dict = vec!["<blank>".to_string()];
    let mut in_dict = false;
    for line in raw.lines() {
        let t = line.trim_end();
        if t.contains("character_dict:") {
            in_dict = true;
            continue;
        }
        if in_dict {
            if let Some(rest) = t.trim_start().strip_prefix("- ") {
                let unquoted = rest
                    .trim()
                    .trim_matches('\'')
                    .trim_matches('"')
                    .to_string();
                dict.push(unquoted);
            } else if !t.starts_with(' ') && !t.starts_with('\t') && !t.is_empty() {
                break;
            }
        }
    }
    dict.push(" ".to_string());
    Ok(dict)
}

pub struct PpOcrEngine {
    det_session: Session,
    rec_session: Session,
    dict: Vec<String>,
    pub backend: String,
}

impl PpOcrEngine {
    pub fn load(det_onnx: &Path, rec_onnx: &Path, rec_yml: &Path) -> Result<Self, String> {
        Self::load_with_ort_lib(det_onnx, rec_onnx, rec_yml, None)
    }

    pub fn load_with_ort_lib(
        det_onnx: &Path,
        rec_onnx: &Path,
        rec_yml: &Path,
        ort_lib: Option<&Path>,
    ) -> Result<Self, String> {
        let dict = load_ppocr_dict(rec_yml)?;
        let env = match ort_lib {
            Some(p) => ort::init_from(p)
                .map_err(|e| format!("ORT dynamic lib load ({}): {e}", p.display()))?
                .build()
                .map_err(|e| format!("ORT env init: {e}"))?,
            None => ort::init()
                .build()
                .map_err(|e| format!("ORT env init: {e}"))?,
        };
        let det_session = Session::builder(&env)
            .map_err(|e| format!("ORT det builder: {e}"))?
            .with_optimization_level(GraphOptimizationLevel::Level2)
            .map_err(|e| format!("ORT det opt: {e}"))?
            .commit_from_file(det_onnx)
            .map_err(|e| format!("ORT det load: {e}"))?;
        let rec_session = Session::builder(&env)
            .map_err(|e| format!("ORT rec builder: {e}"))?
            .with_optimization_level(GraphOptimizationLevel::Level2)
            .map_err(|e| format!("ORT rec opt: {e}"))?
            .commit_from_file(rec_onnx)
            .map_err(|e| format!("ORT rec load: {e}"))?;
        Ok(Self {
            det_session,
            rec_session,
            dict,
            backend: "ONNX Runtime (CPU baseline)".into(),
        })
    }

    /// Runs webtoon tiling + DBNet text detection + PP-OCRv6 CTC recognition.
    pub fn recognize_page(&mut self, img: &RgbImage, is_rtl: bool) -> Result<Vec<TextRegion>, String> {
        let (iw, ih) = img.dimensions();
        let tile_h = 1280u32;
        let overlap = 160u32;
        let mut all_regions = Vec::new();
        let mut y = 0u32;

        loop {
            let h = (ih - y).min(tile_h);
            if h < 16 {
                break;
            }
            let crop = image::imageops::crop_imm(img, 0, y, iw, h).to_image();
            let boxes = self.detect_boxes(&crop)?;
            for (bx, by, bw, bh) in boxes {
                let cx = bx.min(iw.saturating_sub(1));
                let cy = by.min(h.saturating_sub(1));
                let cw = bw.min(iw - cx).max(4);
                let ch = bh.min(h - cy).max(4);
                let line_img = image::imageops::crop_imm(&crop, cx, cy, cw, ch).to_image();
                let (text, conf) = self.recognize_line(&line_img)?;
                let trimmed = text.trim().to_string();
                if trimmed.is_empty() || conf < 0.25 {
                    continue;
                }
                all_regions.push(TextRegion {
                    x: cx,
                    y: y + cy,
                    w: cw,
                    h: ch,
                    source_text: trimmed,
                    translated_text: String::new(),
                    confidence: conf,
                    is_vertical: ch > cw * 2,
                });
            }
            if y + h >= ih {
                break;
            }
            y += tile_h - overlap;
        }

        // Deduplicate overlapping boxes from adjacent webtoon tiles (keep higher confidence)
        all_regions.sort_by(|a, b| b.confidence.partial_cmp(&a.confidence).unwrap_or(std::cmp::Ordering::Equal));
        let mut deduped: Vec<TextRegion> = Vec::with_capacity(all_regions.len());
        for cand in all_regions {
            let overlaps = deduped.iter().any(|existing| {
                let ix0 = cand.x.max(existing.x);
                let iy0 = cand.y.max(existing.y);
                let ix1 = (cand.x + cand.w).min(existing.x + existing.w);
                let iy1 = (cand.y + cand.h).min(existing.y + existing.h);
                if ix1 <= ix0 || iy1 <= iy0 {
                    return false;
                }
                let inter = (ix1 - ix0) as f32 * (iy1 - iy0) as f32;
                let min_area = ((cand.w * cand.h).min(existing.w * existing.h)).max(1) as f32;
                inter / min_area > 0.45
            });
            if !overlaps {
                deduped.push(cand);
            }
        }
        all_regions = deduped;

        // Sort reading order (vertical webtoon top-to-bottom, manga RTL within bands)
        all_regions.sort_by(|a, b| {
            let band_a = a.y / 80;
            let band_b = b.y / 80;
            if band_a != band_b {
                band_a.cmp(&band_b)
            } else if is_rtl {
                b.x.cmp(&a.x)
            } else {
                a.x.cmp(&b.x)
            }
        });
        Ok(all_regions)
    }

    fn detect_boxes(&mut self, img: &RgbImage) -> Result<Vec<(u32, u32, u32, u32)>, String> {
        let (orig_w, orig_h) = img.dimensions();
        let max_side = 960.0f32;
        let ratio = (max_side / orig_w.max(orig_h) as f32).min(1.0);
        let target_w = (((orig_w as f32 * ratio) / 32.0).round() as u32 * 32).max(32);
        let target_h = (((orig_h as f32 * ratio) / 32.0).round() as u32 * 32).max(32);
        let resized = image::imageops::resize(img, target_w, target_h, FilterType::Triangle);

        let mean = [0.485f32, 0.456, 0.406];
        let std_v = [0.229f32, 0.224, 0.225];
        let tw = target_w as usize;
        let th = target_h as usize;
        let mut input = vec![0.0f32; 3 * th * tw];
        for y in 0..th {
            for x in 0..tw {
                let p = resized.get_pixel(x as u32, y as u32);
                input[y * tw + x] = (p[0] as f32 / 255.0 - mean[0]) / std_v[0];
                input[th * tw + y * tw + x] = (p[1] as f32 / 255.0 - mean[1]) / std_v[1];
                input[2 * th * tw + y * tw + x] = (p[2] as f32 / 255.0 - mean[2]) / std_v[2];
            }
        }

        let tensor = TensorRef::from_array_view(([1usize, 3, th, tw], input.as_slice())).map_err(|e| format!("ORT det tensor: {e}"))?;
        let outputs = self.det_session.run(ort::inputs![tensor]).map_err(|e| format!("ORT det run: {e}"))?;
        let (_, data) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|e| format!("ORT det extract: {e}"))?;

        let mut mask = vec![false; tw * th];
        for i in 0..(tw * th).min(data.len()) {
            mask[i] = data[i] > 0.30;
        }

        // Connected-component bounding boxes with modest unclip margin
        let mut visited = vec![false; tw * th];
        let mut boxes = Vec::new();
        let sx = orig_w as f32 / target_w as f32;
        let sy = orig_h as f32 / target_h as f32;
        let mut stack = Vec::new();

        for start_y in 0..th {
            for start_x in 0..tw {
                let si = start_y * tw + start_x;
                if !mask[si] || visited[si] {
                    continue;
                }
                stack.push((start_x, start_y));
                visited[si] = true;
                let (mut min_x, mut min_y, mut max_x, mut max_y) = (start_x, start_y, start_x, start_y);
                let mut area = 0usize;
                while let Some((cx, cy)) = stack.pop() {
                    area += 1;
                    min_x = min_x.min(cx);
                    min_y = min_y.min(cy);
                    max_x = max_x.max(cx);
                    max_y = max_y.max(cy);
                    if cx > 0 && mask[cy * tw + cx - 1] && !visited[cy * tw + cx - 1] {
                        visited[cy * tw + cx - 1] = true;
                        stack.push((cx - 1, cy));
                    }
                    if cx + 1 < tw && mask[cy * tw + cx + 1] && !visited[cy * tw + cx + 1] {
                        visited[cy * tw + cx + 1] = true;
                        stack.push((cx + 1, cy));
                    }
                    if cy > 0 && mask[(cy - 1) * tw + cx] && !visited[(cy - 1) * tw + cx] {
                        visited[(cy - 1) * tw + cx] = true;
                        stack.push((cx, cy - 1));
                    }
                    if cy + 1 < th && mask[(cy + 1) * tw + cx] && !visited[(cy + 1) * tw + cx] {
                        visited[(cy + 1) * tw + cx] = true;
                        stack.push((cx, cy + 1));
                    }
                }
                if area < 14 {
                    continue;
                }
                let pad_x = 6usize;
                let pad_y = 4usize;
                let x0 = (min_x.saturating_sub(pad_x) as f32 * sx) as u32;
                let y0 = (min_y.saturating_sub(pad_y) as f32 * sy) as u32;
                let x1 = (((max_x + pad_x).min(tw) as f32) * sx) as u32;
                let y1 = (((max_y + pad_y).min(th) as f32) * sy) as u32;
                if x1 > x0 + 6 && y1 > y0 + 6 {
                    boxes.push((x0, y0, x1 - x0, y1 - y0));
                }
            }
        }
        Ok(boxes)
    }

    fn recognize_line(&mut self, img: &RgbImage) -> Result<(String, f32), String> {
        let (lw, lh) = img.dimensions();
        let target_h = 48u32;
        let ratio = target_h as f32 / lh.max(1) as f32;
        let target_w = ((lw as f32 * ratio).ceil() as u32).clamp(16, 1280);
        let resized = image::imageops::resize(img, target_w, target_h, FilterType::Triangle);

        let rw = target_w as usize;
        let rh = target_h as usize;
        let mut input = vec![0.0f32; 3 * rh * rw];
        for y in 0..rh {
            for x in 0..rw {
                let p = resized.get_pixel(x as u32, y as u32);
                input[y * rw + x] = (p[0] as f32 / 255.0 - 0.5) / 0.5;
                input[rh * rw + y * rw + x] = (p[1] as f32 / 255.0 - 0.5) / 0.5;
                input[2 * rh * rw + y * rw + x] = (p[2] as f32 / 255.0 - 0.5) / 0.5;
            }
        }

        let tensor = TensorRef::from_array_view(([1usize, 3, rh, rw], input.as_slice())).map_err(|e| format!("ORT rec tensor: {e}"))?;
        let outputs = self.rec_session.run(ort::inputs![tensor]).map_err(|e| format!("ORT rec run: {e}"))?;
        let (shape, data) = outputs[0]
            .try_extract_tensor::<f32>()
            .map_err(|e| format!("ORT rec extract: {e}"))?;
        if shape.len() != 3 {
            return Err(format!("Shape inesperado do rec ONNX: {shape:?}"));
        }
        let steps = shape[1] as usize;
        let vocab = shape[2] as usize;

        let mut text = String::new();
        let mut prev_idx = 0usize;
        let mut conf_sum = 0.0f32;
        let mut conf_n = 0usize;
        for t in 0..steps {
            let row = &data[t * vocab..(t + 1) * vocab];
            let (mut best_i, mut best_v) = (0usize, f32::NEG_INFINITY);
            for (ci, &v) in row.iter().enumerate() {
                if v > best_v {
                    best_v = v;
                    best_i = ci;
                }
            }
            if best_i != 0 && best_i != prev_idx {
                if let Some(ch) = self.dict.get(best_i) {
                    text.push_str(ch);
                    conf_sum += best_v.clamp(0.0, 1.0);
                    conf_n += 1;
                }
            }
            prev_idx = best_i;
        }
        let mean_conf = if conf_n > 0 { conf_sum / conf_n as f32 } else { 0.0 };
        Ok((text, mean_conf))
    }
}
