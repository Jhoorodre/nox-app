use base64::{engine::general_purpose::STANDARD as B64, Engine};
use nox_core_ocr::{
    detect_language_progressive_with_force, export_translated_cbz, render_translated_page,
    translate_batch_ultra, LanguageVerdict, PpOcrEngine, TextRegion, TranslationRequest,
    TranslationResult,
};
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OcrProbeDto {
    pub ready: bool,
    pub backend: String,
    pub det_model_present: bool,
    pub rec_model_present: bool,
    pub ort_lib_present: bool,
    pub font_latin_present: bool,
    pub font_arabic_present: bool,
    pub detail: String,
}

fn candidate_resource_roots() -> Vec<PathBuf> {
    let mut roots = Vec::new();
    if let Ok(appdir) = std::env::var("APPDIR") {
        roots.push(PathBuf::from(appdir).join("usr/share/project-nox-desktop/resources"));
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            roots.push(dir.join("resources"));
            roots.push(dir.join("../share/project-nox-desktop/resources"));
            roots.push(dir.join("../../resources"));
        }
    }
    roots.push(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("resources"));
    roots
}

fn find_ort_lib(ocr_dir: &Path) -> Option<PathBuf> {
    #[cfg(target_os = "linux")]
    let names = ["libonnxruntime.so.1.20.1", "libonnxruntime.so.1", "libonnxruntime.so"];
    #[cfg(target_os = "windows")]
    let names = ["onnxruntime.dll"];
    #[cfg(target_os = "macos")]
    let names = ["libonnxruntime.dylib"];
    for n in names {
        let p = ocr_dir.join(n);
        if p.is_file() {
            return Some(p);
        }
    }
    None
}

pub struct DesktopOcrService {
    engine: Mutex<Option<PpOcrEngine>>,
}

impl DesktopOcrService {
    pub fn new() -> Self {
        Self {
            engine: Mutex::new(None),
        }
    }

    fn resolve_assets() -> Option<(PathBuf, PathBuf, PathBuf, Option<PathBuf>, PathBuf, PathBuf)> {
        for root in candidate_resource_roots() {
            let ocr_dir = root.join("ocr");
            let det = ocr_dir.join("det/inference.onnx");
            let rec = ocr_dir.join("rec/inference.onnx");
            let yml = ocr_dir.join("rec/inference.yml");
            if det.is_file() && rec.is_file() && yml.is_file() {
                let ort_lib = find_ort_lib(&ocr_dir);
                let font_latin = root.join("fonts/comic_neue_bold.ttf");
                let font_arabic = root.join("fonts/noto_sans_arabic_bold.ttf");
                return Some((det, rec, yml, ort_lib, font_latin, font_arabic));
            }
        }
        None
    }

    pub fn probe(&self) -> OcrProbeDto {
        match Self::resolve_assets() {
            Some((det, rec, yml, ort_lib, font_latin, font_arabic)) => {
                let ready = det.is_file() && rec.is_file() && yml.is_file() && ort_lib.is_some();
                OcrProbeDto {
                    ready,
                    backend: if ready {
                        "PP-OCRv6 Mobile + ONNX Runtime 1.20.1 (CPU baseline)".into()
                    } else {
                        "Modelos presentes; libonnxruntime ausente".into()
                    },
                    det_model_present: det.is_file(),
                    rec_model_present: rec.is_file(),
                    ort_lib_present: ort_lib.is_some(),
                    font_latin_present: font_latin.is_file(),
                    font_arabic_present: font_arabic.is_file(),
                    detail: if ready {
                        "Motor local pronto para OCR e renderização offline.".into()
                    } else {
                        "Biblioteca ONNX Runtime não encontrada nos recursos.".into()
                    },
                }
            }
            None => OcrProbeDto {
                ready: false,
                backend: "Indisponível".into(),
                det_model_present: false,
                rec_model_present: false,
                ort_lib_present: false,
                font_latin_present: false,
                font_arabic_present: false,
                detail: "Modelos PP-OCRv6 não encontrados nos recursos do aplicativo.".into(),
            },
        }
    }

    fn ensure_loaded<'a>(
        guard: &'a mut Option<PpOcrEngine>,
    ) -> Result<&'a mut PpOcrEngine, String> {
        if guard.is_none() {
            let (det, rec, yml, ort_lib, _, _) = Self::resolve_assets()
                .ok_or_else(|| "Modelos PP-OCRv6 ausentes nos recursos.".to_string())?;
            let eng = PpOcrEngine::load_with_ort_lib(&det, &rec, &yml, ort_lib.as_deref())?;
            *guard = Some(eng);
        }
        Ok(guard.as_mut().unwrap())
    }

    pub fn recognize_base64(&self, image_base64: &str, is_rtl: bool) -> Result<Vec<TextRegion>, String> {
        let bytes = B64
            .decode(image_base64.trim())
            .map_err(|e| format!("Base64 de imagem inválido: {e}"))?;
        let img = image::ImageReader::new(std::io::Cursor::new(bytes))
            .with_guessed_format()
            .map_err(|e| format!("Erro detectando formato: {e}"))?
            .decode()
            .map_err(|e| format!("Erro decodificando imagem: {e}"))?;
        let rgb = img.to_rgb8();
        let mut guard = self.engine.lock().map_err(|_| "OCR lock poisoned")?;
        let engine = Self::ensure_loaded(&mut guard)?;
        engine.recognize_page(&rgb, is_rtl)
    }

    pub fn render_base64(
        &self,
        image_base64: &str,
        regions: &[TextRegion],
        use_arabic_font: bool,
    ) -> Result<String, String> {
        let bytes = B64
            .decode(image_base64.trim())
            .map_err(|e| format!("Base64 de imagem inválido: {e}"))?;
        let img = image::ImageReader::new(std::io::Cursor::new(bytes))
            .with_guessed_format()
            .map_err(|e| format!("Erro detectando formato: {e}"))?
            .decode()
            .map_err(|e| format!("Erro decodificando imagem: {e}"))?;
        let (_, _, _, _, font_latin, font_arabic) = Self::resolve_assets()
            .ok_or_else(|| "Fontes OFL ausentes nos recursos.".to_string())?;
        let chosen = if use_arabic_font && font_arabic.is_file() {
            font_arabic
        } else {
            font_latin
        };
        let font_bytes =
            std::fs::read(&chosen).map_err(|e| format!("Erro lendo fonte {}: {e}", chosen.display()))?;
        let rendered = render_translated_page(&img.to_rgba8(), regions, &font_bytes)?;
        let mut png = Vec::new();
        rendered
            .write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png)
            .map_err(|e| format!("Erro codificando PNG: {e}"))?;
        Ok(B64.encode(png))
    }

    pub async fn translate_batch(&self, req: TranslationRequest) -> Result<TranslationResult, String> {
        translate_batch_ultra(&req).await
    }

    pub fn export_cbz_base64(&self, pages: Vec<(String, String)>, dest_path: &str) -> Result<u64, String> {
        let mut decoded = Vec::with_capacity(pages.len());
        for (name, b64) in pages {
            let clean = b64.split(',').next_back().unwrap_or(&b64);
            let bytes = B64
                .decode(clean.trim())
                .map_err(|e| format!("Página {name} com base64 inválido: {e}"))?;
            decoded.push((name, bytes));
        }
        export_translated_cbz(&decoded, Path::new(dest_path))
    }

    pub fn detect_language(
        &self,
        sample_text: &str,
        target_lang: &str,
        hint_lang: Option<&str>,
        force_translate: bool,
    ) -> LanguageVerdict {
        detect_language_progressive_with_force(sample_text, target_lang, hint_lang, force_translate)
    }
}
