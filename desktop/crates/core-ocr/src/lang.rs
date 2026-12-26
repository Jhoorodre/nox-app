use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub enum LanguageDecision {
    #[serde(rename = "SKIPPED_SAME_LANGUAGE")]
    SkippedSameLanguage,
    #[serde(rename = "TRANSLATE")]
    Translate,
    #[serde(rename = "INCONCLUSIVE")]
    Inconclusive,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LanguageVerdict {
    pub detected_lang: String,
    pub target_lang: String,
    pub confidence: f32,
    pub decision: LanguageDecision,
    pub reason: String,
}

pub fn normalize_lang(raw: &str) -> String {
    let clean = raw.trim().to_ascii_lowercase().replace('_', "-");
    match clean.as_str() {
        "pt-br" | "pt-pt" | "pt" | "portuguese" => "pt".into(),
        "en-us" | "en-gb" | "en" | "english" => "en".into(),
        "es-es" | "es-419" | "es" | "spanish" => "es".into(),
        "ja-jp" | "ja" | "jp" | "japanese" => "ja".into(),
        "ko-kr" | "ko" | "kr" | "korean" => "ko".into(),
        "zh-cn" | "zh-tw" | "zh-hans" | "zh-hant" | "zh" | "chinese" => "zh".into(),
        "ar" | "arabic" => "ar".into(),
        "fa" | "persian" => "fa".into(),
        "fr" | "french" => "fr".into(),
        "de" | "german" => "de".into(),
        "it" | "italian" => "it".into(),
        "ru" | "russian" => "ru".into(),
        other => other.split('-').next().unwrap_or(other).into(),
    }
}

pub fn detect_language_progressive(
    sample_text: &str,
    target_lang: &str,
    source_declared_lang: Option<&str>,
) -> LanguageVerdict {
    detect_language_progressive_with_force(sample_text, target_lang, source_declared_lang, false)
}

pub fn detect_language_progressive_with_force(
    sample_text: &str,
    target_lang: &str,
    source_declared_lang: Option<&str>,
    force_translate: bool,
) -> LanguageVerdict {
    let mut verdict = detect_language_progressive_inner(sample_text, target_lang, source_declared_lang);
    if force_translate && verdict.decision == LanguageDecision::SkippedSameLanguage {
        verdict.decision = LanguageDecision::Translate;
        verdict.reason = format!(
            "Tradução forçada manualmente pelo usuário (detectado: {}, destino: {}).",
            verdict.detected_lang, verdict.target_lang
        );
    }
    verdict
}

fn detect_language_progressive_inner(
    sample_text: &str,
    target_lang: &str,
    source_declared_lang: Option<&str>,
) -> LanguageVerdict {
    let target = normalize_lang(target_lang);
    let text = sample_text.trim();
    if text.len() < 3 {
        if let Some(decl) = source_declared_lang.filter(|s| !s.is_empty() && *s != "all" && *s != "multi") {
            let d = normalize_lang(decl);
            let decision = if d == target {
                LanguageDecision::SkippedSameLanguage
            } else {
                LanguageDecision::Translate
            };
            return LanguageVerdict {
                detected_lang: d,
                target_lang: target,
                confidence: 0.6,
                decision,
                reason: "Amostra curta; decisão baseada no idioma declarado pela fonte.".into(),
            };
        }
        return LanguageVerdict {
            detected_lang: "unknown".into(),
            target_lang: target,
            confidence: 0.0,
            decision: LanguageDecision::Inconclusive,
            reason: "Texto insuficiente para classificação confiável.".into(),
        };
    }

    let (mut hiragana_katakana, mut hangul, mut han, mut arabic, mut cyrillic, mut latin) = (0usize, 0usize, 0usize, 0usize, 0usize, 0usize);
    for ch in text.chars() {
        let u = ch as u32;
        if (0x3040..=0x30FF).contains(&u) { hiragana_katakana += 1; }
        else if (0xAC00..=0xD7AF).contains(&u) || (0x1100..=0x11FF).contains(&u) { hangul += 1; }
        else if (0x4E00..=0x9FFF).contains(&u) { han += 1; }
        else if (0x0600..=0x06FF).contains(&u) || (0x0750..=0x077F).contains(&u) { arabic += 1; }
        else if (0x0400..=0x04FF).contains(&u) { cyrillic += 1; }
        else if ch.is_alphabetic() { latin += 1; }
    }

    let total_alpha = (hiragana_katakana + hangul + han + arabic + cyrillic + latin).max(1) as f32;
    let (detected, conf) = if hangul as f32 / total_alpha > 0.15 {
        ("ko", (hangul as f32 / total_alpha).min(0.99))
    } else if hiragana_katakana as f32 / total_alpha > 0.10 {
        ("ja", ((hiragana_katakana + han) as f32 / total_alpha).min(0.99))
    } else if han as f32 / total_alpha > 0.20 {
        ("zh", (han as f32 / total_alpha).min(0.98))
    } else if arabic as f32 / total_alpha > 0.25 {
        ("ar", (arabic as f32 / total_alpha).min(0.99))
    } else if cyrillic as f32 / total_alpha > 0.25 {
        ("ru", (cyrillic as f32 / total_alpha).min(0.95))
    } else {
        score_latin_language(text)
    };

    let same = detected == target;
    let decision = if conf < 0.38 {
        LanguageDecision::Inconclusive
    } else if same {
        LanguageDecision::SkippedSameLanguage
    } else {
        LanguageDecision::Translate
    };

    let reason = match decision {
        LanguageDecision::SkippedSameLanguage => format!("Conteúdo já está em {detected} (destino: {target}); tradução dispensada."),
        LanguageDecision::Translate => format!("Detectado {detected} diferente do destino {target}."),
        LanguageDecision::Inconclusive => "Confiança abaixo do limiar para decisão automática.".into(),
    };

    LanguageVerdict {
        detected_lang: detected.into(),
        target_lang: target,
        confidence: conf,
        decision,
        reason,
    }
}

fn score_latin_language(text: &str) -> (&'static str, f32) {
    let lower = text.to_lowercase();
    let tokens: Vec<&str> = lower
        .split(|c: char| !c.is_alphabetic())
        .filter(|s| s.len() >= 2)
        .collect();
    if tokens.is_empty() {
        return ("en", 0.3);
    }

    const PT: &[&str] = &["que", "não", "nao", "para", "com", "você", "voce", "está", "esta", "isso", "uma", "por", "mais", "como", "mas", "seu", "sua", "meu", "minha", "este", "aqui", "agora", "bom", "dia", "tudo", "capítulo", "capitulo", "pronto", "ler", "fazer", "muito", "sobre", "também", "tambem", "eles", "elas"];
    const EN: &[&str] = &["the", "and", "you", "that", "this", "with", "for", "not", "are", "from", "have", "what", "will", "your", "just", "don", "can", "was", "but", "here", "now", "about", "they", "chapter", "read", "know", "like", "out", "time", "going"];
    const ES: &[&str] = &["que", "los", "las", "para", "con", "una", "por", "pero", "estás", "estas", "hola", "todo", "cómo", "como", "más", "mas", "capítulo", "ahora", "aquí", "aqui", "muy", "este", "esta", "sobre", "también", "tambien", "sus", "mis"];
    const FR: &[&str] = &["les", "des", "une", "pour", "dans", "pas", "que", "qui", "est", "avec", "sur", "plus", "vous", "nous", "mais", "tout", "être", "faire"];

    let count = |words: &[&str]| tokens.iter().filter(|t| words.contains(t)).count();
    let mut pt_s = count(PT) as f32;
    let en_s = count(EN) as f32;
    let mut es_s = count(ES) as f32;
    let mut fr_s = count(FR) as f32;

    if lower.contains('ç') || lower.contains('ã') || lower.contains('õ') || lower.contains('ê') { pt_s += 2.5; }
    if lower.contains('ñ') || lower.contains('¿') || lower.contains('¡') { es_s += 2.5; }

    // PP-OCRv6 comic balloons often concatenate words without spaces (e.g. "BOMDIA!VOCEESTAPRONTO").
    // Fall back to distinctive substring markers only when tokens are unusually glued together.
    let total_token_chars: usize = tokens.iter().map(|t| t.len()).sum();
    let avg_token_len = total_token_chars as f32 / tokens.len() as f32;
    let has_glued_run = tokens.iter().any(|t| t.len() >= 14) || (total_token_chars >= 18 && avg_token_len >= 8.5);
    if has_glued_run {
        const PT_SUB: &[&str] = &["voce", "você", "nao", "não", "bomdia", "nossa", "nosso", "deixar", "pronto", "pronta", "hoje", "amanha", "amanhã", "obrigad", "entao", "então", "tambem", "também", "capitul", "esperando", "podemos", "aventura", "tudo", "bemvindo", "comigo", "amigos"];
        const EN_SUB: &[&str] = &["areyou", "forthe", "cannot", "battle", "fight", "today", "ready", "morning", "thankyou", "please", "should", "would", "chapter", "friend", "believe", "nothing", "tonight", "thisis"];
        const ES_SUB: &[&str] = &["usted", "gracias", "ahora", "buenos", "manana", "mañana", "tambien", "también", "nosotros", "siempre", "puede", "todavia"];
        const FR_SUB: &[&str] = &["bonjour", "merci", "pourquoi", "beaucoup", "toujours", "avec", "nous", "vous", "maintenant"];
        let count_sub = |subs: &[&str]| subs.iter().filter(|s| lower.contains(*s)).count() as f32 * 0.9;
        pt_s += count_sub(PT_SUB);
        let en_bonus = count_sub(EN_SUB);
        es_s += count_sub(ES_SUB);
        fr_s += count_sub(FR_SUB);
        let en_s = en_s + en_bonus;
        let candidates = [("pt", pt_s), ("en", en_s), ("es", es_s), ("fr", fr_s)];
        let (best_lang, best_score) = candidates
            .into_iter()
            .max_by(|a, b| a.1.partial_cmp(&b.1).unwrap_or(std::cmp::Ordering::Equal))
            .unwrap_or(("en", 0.0));
        let total = (pt_s + en_s + es_s + fr_s).max(1.0);
        let conf = (0.45 + 0.50 * (best_score / total)).min(0.97);
        return if best_score < 0.9 {
            (best_lang, 0.35)
        } else {
            (best_lang, conf)
        };
    }

    let candidates = [("pt", pt_s), ("en", en_s), ("es", es_s), ("fr", fr_s)];
    let (best_lang, best_score) = candidates
        .into_iter()
        .max_by(|a, b| a.1.partial_cmp(&b.1).unwrap_or(std::cmp::Ordering::Equal))
        .unwrap_or(("en", 0.0));
    let total = (pt_s + en_s + es_s + fr_s).max(1.0);
    let conf = (0.45 + 0.50 * (best_score / total)).min(0.97);
    if best_score < 0.9 {
        (best_lang, 0.35)
    } else {
        (best_lang, conf)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn force_translate_overrides_same_language_skip() {
        let normal = detect_language_progressive_with_force(
            "Bom dia! Você está pronto para ler este capítulo agora mesmo?",
            "pt-BR",
            Some("pt"),
            false,
        );
        assert_eq!(normal.decision, LanguageDecision::SkippedSameLanguage);

        let forced = detect_language_progressive_with_force(
            "Bom dia! Você está pronto para ler este capítulo agora mesmo?",
            "pt-BR",
            Some("pt"),
            true,
        );
        assert_eq!(forced.decision, LanguageDecision::Translate);
        assert!(forced.reason.contains("forçada"));
    }

    #[test]
    fn glued_ocr_balloons_detect_pt_and_en() {
        let pt = detect_language_progressive_with_force(
            "BOMDIA!VOCEESTAPRONTO PARAANOSSAAVENTURAHOJE? NAOPODEMOSDEIXAROS NOSSOSAMIGOSESPERANDO!",
            "pt-BR",
            None,
            false,
        );
        assert_eq!(pt.detected_lang, "pt");
        assert_eq!(pt.decision, LanguageDecision::SkippedSameLanguage);

        let en = detect_language_progressive_with_force(
            "HEY!AREYOUREADY FORTHEBATTLETODAY? WECANNOTLOSE THISFIGHTTODAY!",
            "pt-BR",
            None,
            false,
        );
        assert_eq!(en.detected_lang, "en");
        assert_eq!(en.decision, LanguageDecision::Translate);
    }
}
