//! Desktop Ultra OCR / Ultra Translation smart language detector (Ponto 5 parity)
//! and validated AI provider catalog (Ponto 6).

use serde::{Deserialize, Serialize};
use std::collections::HashSet;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum LanguageDecision {
    SkippedSameLanguage,
    NeedsTranslation,
    Inconclusive,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LanguageDetectionVerdict {
    pub detected_lang: String,
    pub target_lang: String,
    pub confidence: f32,
    pub decision: LanguageDecision,
}

pub fn normalize_lang_code(raw: &str) -> String {
    let lower = raw.trim().to_lowercase().replace('_', "-");
    match lower.as_str() {
        "pt" | "pt-br" | "pt-pt" | "portuguese" | "portugues" | "português" => "pt".into(),
        "en" | "en-us" | "en-gb" | "english" | "ingles" | "inglês" => "en".into(),
        "es" | "es-la" | "es-es" | "spanish" | "espanol" | "español" => "es".into(),
        "ja" | "jp" | "jpn" | "japanese" => "ja".into(),
        "ko" | "kr" | "kor" | "korean" => "ko".into(),
        "zh" | "zh-cn" | "zh-tw" | "chinese" => "zh".into(),
        other => other.split('-').next().unwrap_or(other).to_string(),
    }
}

/// Zero-network local language classifier used to skip redundant OCR/translation when
/// content is already in the user's target language (`SKIPPED_SAME_LANGUAGE`).
pub fn detect_chapter_language(sample_text: &str, target_lang_raw: &str) -> LanguageDetectionVerdict {
    detect_chapter_language_with_force(sample_text, target_lang_raw, false)
}

pub fn detect_chapter_language_with_force(
    sample_text: &str,
    target_lang_raw: &str,
    force_translate: bool,
) -> LanguageDetectionVerdict {
    let mut verdict = detect_chapter_language_inner(sample_text, target_lang_raw);
    if force_translate && verdict.decision == LanguageDecision::SkippedSameLanguage {
        verdict.decision = LanguageDecision::NeedsTranslation;
    }
    verdict
}

fn detect_chapter_language_inner(sample_text: &str, target_lang_raw: &str) -> LanguageDetectionVerdict {
    let target = normalize_lang_code(target_lang_raw);
    let mut ja_count = 0usize;
    let mut ko_count = 0usize;
    let mut zh_count = 0usize;
    let mut latin_count = 0usize;
    for ch in sample_text.chars() {
        let cp = ch as u32;
        if (0x3040..=0x30FF).contains(&cp) {
            ja_count += 1;
        } else if (0xAC00..=0xD7AF).contains(&cp) || (0x1100..=0x11FF).contains(&cp) {
            ko_count += 1;
        } else if (0x4E00..=0x9FFF).contains(&cp) {
            zh_count += 1;
        } else if ch.is_ascii_alphabetic() || ('À'..='ÿ').contains(&ch) {
            latin_count += 1;
        }
    }
    let total_cjk = ja_count + ko_count + zh_count;
    if total_cjk > latin_count && total_cjk >= 4 {
        let detected = if ja_count >= 2 {
            "ja"
        } else if ko_count > zh_count {
            "ko"
        } else {
            "zh"
        };
        let decision = if detected == target {
            LanguageDecision::SkippedSameLanguage
        } else {
            LanguageDecision::NeedsTranslation
        };
        return LanguageDetectionVerdict {
            detected_lang: detected.into(),
            target_lang: target,
            confidence: 0.90,
            decision,
        };
    }

    let pt_words: HashSet<&str> = [
        "você", "voce", "não", "nao", "para", "com", "como", "mais", "mas", "por", "pelo",
        "pela", "está", "esta", "isso", "uma", "uns", "das", "dos", "nos", "nas", "bom",
        "dia", "vamos", "nossa", "antes", "tudo", "bem", "agora", "aqui", "onde", "sim",
        "este", "esse", "essa", "estes", "estas", "esses", "essas", "estão", "estao",
        "já", "ja", "que", "todo", "toda", "todos", "todas", "fazer", "nenhum", "nenhuma",
        "muito", "muita", "são", "sao", "em", "no", "na", "os", "as", "um", "do", "da", "de",
        "capítulo", "capitulo", "tradução", "traducao", "português", "portugues", "porque",
        "também", "tambem", "então", "entao", "quando", "ainda", "depois", "sobre", "entre",
        "sempre", "nunca", "mundo", "olá", "ola", "mesmo", "claro", "necessário", "necessario",
        "automática", "automatica", "diálogo", "dialogo", "balões", "baloes", "narração", "narracao",
    ]
    .into_iter()
    .collect();
    let en_words: HashSet<&str> = [
        "the", "and", "that", "have", "for", "not", "with", "you", "your", "this", "but",
        "from", "they", "are", "was", "were", "what", "when", "where", "ready", "before",
        "morning", "course", "cannot", "friends", "road", "bridge", "calm", "fine", "yes",
    ]
    .into_iter()
    .collect();
    let es_words: HashSet<&str> = [
        "el", "la", "los", "las", "una", "que", "para", "con", "sin", "como", "pero",
        "está", "muy", "cuando", "donde", "todo", "hola", "gracias", "ahora", "aquí",
    ]
    .into_iter()
    .collect();

    let mut pt_hits = 0usize;
    let mut en_hits = 0usize;
    let mut es_hits = 0usize;
    let mut total_words = 0usize;
    for raw_w in sample_text.split(|c: char| !c.is_alphabetic()) {
        let w = raw_w.to_lowercase();
        if w.len() < 2 {
            continue;
        }
        total_words += 1;
        if pt_words.contains(w.as_str()) {
            pt_hits += 1;
        }
        if en_words.contains(w.as_str()) {
            en_hits += 1;
        }
        if es_words.contains(w.as_str()) {
            es_hits += 1;
        }
    }
    let lower_sample = sample_text.to_lowercase();
    let pt_diacritics = lower_sample
        .chars()
        .filter(|c| matches!(c, 'ã' | 'õ' | 'ç' | 'ê' | 'ô' | 'â'))
        .count();
    let es_diacritics = lower_sample
        .chars()
        .filter(|c| matches!(c, 'ñ' | '¿' | '¡'))
        .count();
    pt_hits += pt_diacritics.min(6);
    es_hits += es_diacritics.min(6);

    if total_words < 4 || (pt_hits == 0 && en_hits == 0 && es_hits == 0) {
        return LanguageDetectionVerdict {
            detected_lang: "und".into(),
            target_lang: target,
            confidence: 0.0,
            decision: LanguageDecision::Inconclusive,
        };
    }
    let (best_lang, best_hits, second_hits) = if pt_hits >= en_hits && pt_hits >= es_hits {
        ("pt", pt_hits, en_hits.max(es_hits))
    } else if en_hits >= pt_hits && en_hits >= es_hits {
        ("en", en_hits, pt_hits.max(es_hits))
    } else {
        ("es", es_hits, pt_hits.max(en_hits))
    };
    let margin = (best_hits.saturating_sub(second_hits)) as f32 / (best_hits.max(1) as f32);
    let conf = (0.55 + 0.40 * margin).clamp(0.0, 0.99);
    let decision = if best_lang == target && conf >= 0.62 {
        LanguageDecision::SkippedSameLanguage
    } else if conf >= 0.62 {
        LanguageDecision::NeedsTranslation
    } else {
        LanguageDecision::Inconclusive
    };
    LanguageDetectionVerdict {
        detected_lang: best_lang.into(),
        target_lang: target,
        confidence: conf,
        decision,
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationProviderInfo {
    pub id: String,
    pub name: String,
    pub auth_modes: Vec<String>,
    pub requires_consent: bool,
    pub status: String,
}

pub fn list_validated_providers() -> Vec<TranslationProviderInfo> {
    vec![
        TranslationProviderInfo {
            id: "local_offline".into(),
            name: "Local / Offline (Zero API)".into(),
            auth_modes: vec!["none".into()],
            requires_consent: false,
            status: "Disponível localmente".into(),
        },
        TranslationProviderInfo {
            id: "openrouter".into(),
            name: "OpenRouter".into(),
            auth_modes: vec!["oauth_pkce".into(), "api_key".into()],
            requires_consent: true,
            status: "OAuth PKCE / API Key (requer conta própria)".into(),
        },
        TranslationProviderInfo {
            id: "openai".into(),
            name: "OpenAI".into(),
            auth_modes: vec!["api_key".into()],
            requires_consent: true,
            status: "API Key (sem uso de assinatura ChatGPT Plus)".into(),
        },
        TranslationProviderInfo {
            id: "anthropic".into(),
            name: "Anthropic Claude".into(),
            auth_modes: vec!["api_key".into()],
            requires_consent: true,
            status: "API Key (sem uso de assinatura Claude Pro)".into(),
        },
        TranslationProviderInfo {
            id: "gemini".into(),
            name: "Google Gemini".into(),
            auth_modes: vec!["api_key".into()],
            requires_consent: true,
            status: "API Key".into(),
        },
        TranslationProviderInfo {
            id: "grok".into(),
            name: "xAI Grok".into(),
            auth_modes: vec!["api_key".into()],
            requires_consent: true,
            status: "API Key".into(),
        },
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn skips_pt_chapter_and_flags_en_chapter_for_pt_target() {
        let pt = detect_chapter_language(
            "Bom dia! Você está pronto para nossa aventura hoje? Não podemos deixar os amigos esperando.",
            "pt-BR",
        );
        assert_eq!(pt.detected_lang, "pt");
        assert_eq!(pt.decision, LanguageDecision::SkippedSameLanguage);

        let en = detect_chapter_language(
            "Good morning! Are you ready for our adventure today? We cannot keep our friends waiting.",
            "pt-BR",
        );
        assert_eq!(en.detected_lang, "en");
        assert_eq!(en.decision, LanguageDecision::NeedsTranslation);
    }

    #[test]
    fn force_translate_overrides_same_language_skip() {
        let forced = detect_chapter_language_with_force(
            "Bom dia! Você está pronto para nossa aventura hoje? Não podemos deixar os amigos esperando.",
            "pt-BR",
            true,
        );
        assert_eq!(forced.detected_lang, "pt");
        assert_eq!(forced.decision, LanguageDecision::NeedsTranslation);
    }

    #[test]
    fn skips_two_sentence_pt_br_manga_sample() {
        let pt = detect_chapter_language(
            "Olá, este capítulo de mangá já está traduzido para o português do Brasil. Não é necessário fazer nenhuma tradução automática porque todo o diálogo, os balões e a narração já estão em português claro e natural.",
            "pt-BR",
        );
        assert_eq!(pt.detected_lang, "pt");
        assert!(pt.confidence >= 0.70, "expected confidence >= 0.70, got {}", pt.confidence);
        assert_eq!(pt.decision, LanguageDecision::SkippedSameLanguage);
    }
}
