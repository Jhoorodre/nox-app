use base64::{engine::general_purpose::STANDARD as B64, Engine};
use nox_core_ocr::renderer::{render_translated_page_with_options, RenderOptions};
use nox_core_ocr::translator::{
    is_paid_provider, normalize_provider_id, translate_batch_with_options, TranslationOptions,
};
use nox_core_ocr::{
    detect_language_progressive_with_force, export_translated_cbz, normalize_lang,
    render_translated_page, LanguageDecision, LanguageVerdict, PpOcrEngine, TextRegion,
    TranslationRequest, TranslationResult,
};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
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

/// Optional per-call translation preferences forwarded from persisted `tr.*` settings.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationPrefsOverride {
    #[serde(default)]
    pub temperature: Option<f32>,
    #[serde(default)]
    pub max_output_tokens: Option<u32>,
    #[serde(default)]
    pub mymemory_email: Option<String>,
    #[serde(default)]
    pub fallback_engine: Option<String>,
    #[serde(default)]
    pub azure_region: Option<String>,
    #[serde(default)]
    pub strict_offline_mode: Option<bool>,
    #[serde(default)]
    pub allow_paid_key_fallback: Option<bool>,
    #[serde(default)]
    pub preserve_html: Option<bool>,
    #[serde(default)]
    pub glossary: Option<HashMap<String, String>>,
    #[serde(default)]
    pub endpoint_url: Option<String>,
    #[serde(default)]
    pub model: Option<String>,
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
    let names = [
        "libonnxruntime.so.1.20.1",
        "libonnxruntime.so.1",
        "libonnxruntime.so",
    ];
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

/// Resolves a provider API key from the encrypted local vault without ever logging the value.
pub fn resolve_provider_secret(vault_dir: &Path, provider_id: &str) -> Option<String> {
    let norm = normalize_provider_id(provider_id);
    if norm.is_empty() || norm == "local_offline" || norm == "ultra" || norm == "google_free" {
        return None;
    }
    let primary_key = format!("tr_{norm}_key");
    if let Ok(Some(val)) = crate::integrations::load_local_secret(vault_dir, &primary_key) {
        let trimmed = val.trim();
        if !trimmed.is_empty() {
            return Some(trimmed.to_string());
        }
    }
    if norm == "custom" {
        if let Ok(Some(val)) =
            crate::integrations::load_local_secret(vault_dir, "tr_custom_openai_key")
        {
            let trimmed = val.trim();
            if !trimmed.is_empty() {
                return Some(trimmed.to_string());
            }
        }
    }
    None
}

/// Resolves a fallback provider secret from the encrypted vault only when allowed
/// (never touches paid API keys when `allow_paid_key_fallback` is `false`).
pub fn resolve_fallback_secret(
    vault_dir: &Path,
    fallback_provider: &str,
    allow_paid_key_fallback: bool,
) -> Option<String> {
    let fb_norm = normalize_provider_id(fallback_provider);
    if !allow_paid_key_fallback && is_paid_provider(&fb_norm) {
        return None;
    }
    resolve_provider_secret(vault_dir, &fb_norm)
}

pub struct DesktopOcrService {
    engine: Mutex<Option<PpOcrEngine>>,
    vault_dir: Mutex<Option<PathBuf>>,
}

impl DesktopOcrService {
    pub fn new() -> Self {
        Self {
            engine: Mutex::new(None),
            vault_dir: Mutex::new(None),
        }
    }

    pub fn with_vault_dir(vault_dir: PathBuf) -> Self {
        Self {
            engine: Mutex::new(None),
            vault_dir: Mutex::new(Some(vault_dir)),
        }
    }

    pub fn set_vault_dir(&self, vault_dir: PathBuf) {
        if let Ok(mut guard) = self.vault_dir.lock() {
            *guard = Some(vault_dir);
        }
    }

    fn effective_vault_dir(&self, override_dir: Option<&Path>) -> Option<PathBuf> {
        if let Some(p) = override_dir {
            return Some(p.to_path_buf());
        }
        self.vault_dir.lock().ok().and_then(|g| g.clone())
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

    pub fn recognize_base64(
        &self,
        image_base64: &str,
        is_rtl: bool,
    ) -> Result<Vec<TextRegion>, String> {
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
        self.render_base64_with_options(image_base64, regions, use_arabic_font, None)
    }

    pub fn render_base64_with_options(
        &self,
        image_base64: &str,
        regions: &[TextRegion],
        use_arabic_font: bool,
        options: Option<RenderOptions>,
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
        let font_bytes = std::fs::read(&chosen)
            .map_err(|e| format!("Erro lendo fonte {}: {e}", chosen.display()))?;
        let rendered = match options {
            Some(opts) => {
                render_translated_page_with_options(&img.to_rgba8(), regions, &font_bytes, &opts)?
            }
            None => render_translated_page(&img.to_rgba8(), regions, &font_bytes)?,
        };
        let mut png = Vec::new();
        rendered
            .write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png)
            .map_err(|e| format!("Erro codificando PNG: {e}"))?;
        Ok(B64.encode(png))
    }

    pub async fn translate_batch(
        &self,
        req: TranslationRequest,
    ) -> Result<TranslationResult, String> {
        self.translate_batch_with_prefs(req, None, None).await
    }

    pub async fn translate_batch_with_prefs(
        &self,
        mut req: TranslationRequest,
        vault_dir_override: Option<&Path>,
        prefs: Option<TranslationPrefsOverride>,
    ) -> Result<TranslationResult, String> {
        let mut opts = TranslationOptions::from_request(&req);
        if let Some(p) = prefs {
            if let Some(v) = p.temperature {
                opts.temperature = v;
                req.temperature = v;
            }
            if let Some(v) = p.max_output_tokens {
                opts.max_output_tokens = v;
                req.max_output_tokens = v;
            }
            if p.mymemory_email.is_some() {
                opts.mymemory_email = p.mymemory_email.clone();
                req.mymemory_email = p.mymemory_email;
            }
            if p.fallback_engine.is_some() {
                opts.fallback_engine = p.fallback_engine.clone();
                req.fallback_engine = p.fallback_engine;
            }
            if p.azure_region.is_some() {
                opts.azure_region = p.azure_region.clone();
                req.azure_region = p.azure_region;
            }
            if let Some(v) = p.strict_offline_mode {
                opts.strict_offline_mode = v;
                req.strict_offline_mode = v;
            }
            if let Some(v) = p.allow_paid_key_fallback {
                opts.allow_paid_key_fallback = v;
                req.allow_paid_key_fallback = v;
            }
            if let Some(v) = p.preserve_html {
                opts.preserve_html = v;
                req.preserve_html = v;
            }
            if let Some(g) = p.glossary {
                for (k, v) in g {
                    opts.glossary.insert(k, v);
                }
            }
            if req
                .endpoint_url
                .as_deref()
                .map(str::trim)
                .unwrap_or("")
                .is_empty()
                && p.endpoint_url.is_some()
            {
                req.endpoint_url = p.endpoint_url;
            }
            if req
                .model
                .as_deref()
                .map(str::trim)
                .unwrap_or("")
                .is_empty()
                && p.model.is_some()
            {
                req.model = p.model;
            }
        }

        if let Some(vault_dir) = self.effective_vault_dir(vault_dir_override) {
            let needs_key = req
                .api_key
                .as_deref()
                .map(str::trim)
                .unwrap_or("")
                .is_empty();
            if needs_key {
                req.api_key = resolve_provider_secret(&vault_dir, &req.provider_id);
            }

            if let Some(fb) = opts.fallback_engine.as_deref() {
                opts.fallback_api_key =
                    resolve_fallback_secret(&vault_dir, fb, opts.allow_paid_key_fallback);
            }
        }

        translate_batch_with_options(&req, &opts).await
    }

    pub fn export_cbz_base64(
        &self,
        pages: Vec<(String, String)>,
        dest_path: &str,
    ) -> Result<u64, String> {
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
        detect_language_progressive_with_force(
            sample_text,
            target_lang,
            hint_lang,
            force_translate,
        )
    }

    pub fn detect_language_with_override(
        &self,
        sample_text: &str,
        target_lang: &str,
        hint_lang: Option<&str>,
        source_override: Option<&str>,
        force_translate: bool,
    ) -> LanguageVerdict {
        let clean_override = source_override
            .map(str::trim)
            .filter(|s| !s.is_empty() && !s.eq_ignore_ascii_case("auto"));
        if let Some(ov) = clean_override {
            let src_norm = normalize_lang(ov);
            let dst_norm = normalize_lang(target_lang);
            let decision = if src_norm == dst_norm && !force_translate {
                LanguageDecision::SkippedSameLanguage
            } else {
                LanguageDecision::Translate
            };
            let reason = if src_norm == dst_norm && force_translate {
                format!(
                    "Tradução forçada manualmente pelo usuário (origem definida: {src_norm}, destino: {dst_norm})."
                )
            } else if decision == LanguageDecision::SkippedSameLanguage {
                format!("Origem definida ({src_norm}) coincide com destino ({dst_norm}); tradução dispensada.")
            } else {
                format!("Idioma de origem definido manualmente como {src_norm} (destino: {dst_norm}).")
            };
            return LanguageVerdict {
                detected_lang: src_norm,
                target_lang: dst_norm,
                confidence: 1.0,
                decision,
                reason,
            };
        }
        self.detect_language(sample_text, target_lang, hint_lang, force_translate)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_req(provider_id: &str) -> TranslationRequest {
        TranslationRequest {
            texts: vec!["Hello".into()],
            source_lang: "en".into(),
            target_lang: "pt-BR".into(),
            provider_id: provider_id.into(),
            api_key: None,
            endpoint_url: None,
            model: None,
            glossary: HashMap::new(),
            temperature: 0.3,
            max_output_tokens: 8192,
            mymemory_email: None,
            fallback_engine: None,
            azure_region: None,
            strict_offline_mode: false,
            allow_paid_key_fallback: false,
            preserve_html: false,
        }
    }

    #[test]
    fn resolve_provider_secret_reads_vault_and_custom_alias() {
        let tmp = tempfile::tempdir().unwrap();
        crate::integrations::save_local_secret(tmp.path(), "tr_deepl_key", "dl-test-key:fx")
            .unwrap();
        crate::integrations::save_local_secret(tmp.path(), "tr_custom_openai_key", "cust-key-99")
            .unwrap();

        assert_eq!(
            resolve_provider_secret(tmp.path(), "deepl").as_deref(),
            Some("dl-test-key:fx")
        );
        assert_eq!(
            resolve_provider_secret(tmp.path(), "custom").as_deref(),
            Some("cust-key-99")
        );
        assert!(resolve_provider_secret(tmp.path(), "google_free").is_none());

        crate::integrations::save_local_secret(tmp.path(), "tr_openai_key", "oa-secret-123")
            .unwrap();
        assert!(resolve_fallback_secret(tmp.path(), "openai", false).is_none());
        assert_eq!(
            resolve_fallback_secret(tmp.path(), "openai", true).as_deref(),
            Some("oa-secret-123")
        );
    }

    #[tokio::test]
    async fn translate_batch_with_prefs_enforces_strict_offline_and_auth_error() {
        let svc = DesktopOcrService::new();
        let tmp = tempfile::tempdir().unwrap();

        let err_off = svc
            .translate_batch_with_prefs(
                sample_req("openai"),
                Some(tmp.path()),
                Some(TranslationPrefsOverride {
                    strict_offline_mode: Some(true),
                    ..Default::default()
                }),
            )
            .await
            .unwrap_err();
        assert!(err_off.contains("STRICT_OFFLINE"));

        let err_auth = svc
            .translate_batch_with_prefs(sample_req("gemini"), Some(tmp.path()), None)
            .await
            .unwrap_err();
        assert!(err_auth.contains("AUTH_REQUIRED"));
    }

    #[test]
    fn detect_language_with_override_respects_override_and_force_translate() {
        let svc = DesktopOcrService::new();
        let skipped = svc.detect_language_with_override(
            "Hello world",
            "pt-BR",
            None,
            Some("pt"),
            false,
        );
        assert_eq!(skipped.decision, LanguageDecision::SkippedSameLanguage);
        assert_eq!(skipped.detected_lang, "pt");

        let forced = svc.detect_language_with_override(
            "Hello world",
            "pt-BR",
            None,
            Some("pt"),
            true,
        );
        assert_eq!(forced.decision, LanguageDecision::Translate);

        let override_ja = svc.detect_language_with_override(
            "Bom dia! Você está pronto para ler este capítulo?",
            "pt-BR",
            None,
            Some("ja"),
            false,
        );
        assert_eq!(override_ja.decision, LanguageDecision::Translate);
        assert_eq!(override_ja.detected_lang, "ja");
    }
}
