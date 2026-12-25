pub mod cbz;
pub mod lang;
pub mod ppocr;
pub mod renderer;
pub mod translator;

pub use cbz::export_translated_cbz;
pub use lang::{detect_language_progressive, detect_language_progressive_with_force, normalize_lang, LanguageDecision, LanguageVerdict};
pub use ppocr::{load_ppocr_dict, PpOcrEngine};
pub use renderer::{render_translated_page, render_translated_page_with_options, RenderOptions, TextRegion};
pub use translator::{translate_batch_ultra, translate_batch_with_options, TranslationOptions, TranslationRequest, TranslationResult};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn skips_same_language_pt_br() {
        let v = detect_language_progressive(
            "Bom dia! Você está pronto para ler este capítulo agora mesmo?",
            "pt-BR",
            Some("en"),
        );
        assert_eq!(v.decision, LanguageDecision::SkippedSameLanguage);
        assert_eq!(v.detected_lang, "pt");
    }

    #[test]
    fn detects_japanese_for_translation() {
        let v = detect_language_progressive("おはよう！今日はいい天気ですね。", "pt-BR", None);
        assert_eq!(v.decision, LanguageDecision::Translate);
        assert_eq!(v.detected_lang, "ja");
    }

    #[test]
    fn glossary_roundtrip_preserves_terms() {
        let mut g = std::collections::HashMap::new();
        g.insert("Shadow Monarch".to_string(), "Monarca das Sombras".to_string());
        let (masked, map) = translator::apply_glossary_placeholders("Hello Shadow Monarch!", &g);
        assert!(masked.contains("NOXTERM0000ZXQ"));
        let restored = translator::restore_glossary_placeholders("Olá NOXTERM0000ZXQ!", &map);
        assert_eq!(restored, "Olá Monarca das Sombras!");
    }

    #[test]
    fn pt_br_post_editor_fixes_pt_eu() {
        assert_eq!(
            translator::post_edit_pt_br("Olha o ficheiro no ecrã do telemóvel"),
            "Olha o arquivo no tela do celular"
        );
    }
}
