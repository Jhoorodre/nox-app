use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::time::Duration;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationRequest {
    pub texts: Vec<String>,
    pub source_lang: String,
    pub target_lang: String,
    pub provider_id: String,
    #[serde(default)]
    pub api_key: Option<String>,
    #[serde(default)]
    pub endpoint_url: Option<String>,
    #[serde(default)]
    pub model: Option<String>,
    #[serde(default)]
    pub glossary: HashMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationResult {
    pub provider_used: String,
    pub translations: Vec<String>,
    pub fallback_used: bool,
}

/// Protects glossary terms using `NOXTERM####ZXQ` sentinel tokens (matching Android MegaTranslator).
pub fn apply_glossary_placeholders(
    text: &str,
    glossary: &HashMap<String, String>,
) -> (String, Vec<(String, String)>) {
    let mut out = text.to_string();
    let mut map = Vec::new();
    let mut entries: Vec<(&String, &String)> = glossary.iter().collect();
    entries.sort_by(|a, b| b.0.len().cmp(&a.0.len()));
    for (idx, (src, dst)) in entries.into_iter().enumerate() {
        if src.trim().is_empty() || !out.contains(src.as_str()) {
            continue;
        }
        let token = format!("NOXTERM{idx:04}ZXQ");
        out = out.replace(src.as_str(), &token);
        map.push((token, dst.clone()));
    }
    (out, map)
}

pub fn restore_glossary_placeholders(text: &str, map: &[(String, String)]) -> String {
    let mut out = text.to_string();
    for (token, dst) in map {
        out = out.replace(token, dst);
    }
    out
}

/// Lightweight Brazilian Portuguese post-editor matching Android's BrazilianPortugueseMachinePostEditor.
pub fn post_edit_pt_br(text: &str) -> String {
    let mut s = text.trim().to_string();
    let replacements = [
        ("tu estás", "você está"),
        ("vós ", "vocês "),
        ("a fazer", "fazendo"),
        ("a ler", "lendo"),
        ("a correr", "correndo"),
        ("a dizer", "dizendo"),
        ("ecrã", "tela"),
        ("telemóvel", "celular"),
        ("autocarro", "ônibus"),
        ("comboio", "trem"),
        ("rato ", "mouse "),
        ("ficheiro", "arquivo"),
    ];
    for (from, to) in replacements {
        s = s.replace(from, to);
    }
    s
}

pub fn is_valid_translation(original: &str, candidate: &str) -> bool {
    let c = candidate.trim();
    if c.is_empty() {
        return false;
    }
    if c.contains("__YMX_BLOCK") || c.ends_with("null") && !original.ends_with("null") {
        return false;
    }
    if original.contains('?') && !c.contains('?') && original.len() > 6 {
        return false;
    }
    true
}

/// Translates via Google Translate free web endpoint (`gtx`), returning real translations.
pub async fn translate_google_free(
    client: &reqwest::Client,
    text: &str,
    sl: &str,
    tl: &str,
) -> Result<String, String> {
    let sl_param = if sl.trim().is_empty() || sl == "auto" { "auto" } else { sl };
    let resp = client
        .get("https://translate.googleapis.com/translate_a/single")
        .query(&[
            ("client", "gtx"),
            ("sl", sl_param),
            ("tl", tl),
            ("dt", "t"),
            ("q", text),
        ])
        .timeout(Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("Google Translate erro de rede: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Google Translate HTTP {}", resp.status()));
    }
    let val: serde_json::Value = resp.json().await.map_err(|e| format!("JSON inválido: {e}"))?;
    let mut out = String::new();
    if let Some(segs) = val.get(0).and_then(|v| v.as_array()) {
        for seg in segs {
            if let Some(piece) = seg.get(0).and_then(|v| v.as_str()) {
                out.push_str(piece);
            }
        }
    }
    if out.trim().is_empty() {
        Err("Resposta vazia do Google Translate".into())
    } else {
        Ok(out)
    }
}

/// Translates via MyMemory free API (consensus fallback in Ultra Tradução).
pub async fn translate_mymemory(
    client: &reqwest::Client,
    text: &str,
    sl: &str,
    tl: &str,
) -> Result<String, String> {
    let src = if sl == "auto" || sl.is_empty() { "en" } else { sl };
    let pair = format!("{src}|{tl}");
    let resp = client
        .get("https://api.mymemory.translated.net/get")
        .query(&[("q", text), ("langpair", &pair)])
        .timeout(Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("MyMemory erro de rede: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("MyMemory HTTP {}", resp.status()));
    }
    let val: serde_json::Value = resp.json().await.map_err(|e| format!("JSON inválido: {e}"))?;
    let txt = val
        .pointer("/responseData/translatedText")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    if txt.trim().is_empty() {
        Err("Resposta vazia do MyMemory".into())
    } else {
        Ok(txt)
    }
}

/// Translates via any OpenAI-compatible chat completions endpoint (OpenAI, OpenRouter, Groq, DeepSeek, Grok, Ollama).
pub async fn translate_openai_compatible(
    client: &reqwest::Client,
    endpoint: &str,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
) -> Result<String, String> {
    let sys = format!(
        "You are an expert manga/manhwa/light novel translator. Translate faithfully and naturally into {target_lang}. Preserve proper nouns and tone. Output ONLY the translated text."
    );
    let body = serde_json::json!({
        "model": model,
        "temperature": 0.2,
        "messages": [
            { "role": "system", "content": sys },
            { "role": "user", "content": text }
        ]
    });
    let resp = client
        .post(endpoint)
        .bearer_auth(api_key)
        .json(&body)
        .timeout(Duration::from_secs(30))
        .send()
        .await
        .map_err(|e| format!("LLM API erro de rede: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("LLM API HTTP {}", resp.status()));
    }
    let val: serde_json::Value = resp.json().await.map_err(|e| format!("JSON inválido: {e}"))?;
    val.pointer("/choices/0/message/content")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "Resposta vazia da API de tradução".into())
}

/// Ultra Tradução consensus orchestrator matching Android's MegaTranslator.
pub async fn translate_batch_ultra(req: &TranslationRequest) -> Result<TranslationResult, String> {
    let client = reqwest::Client::builder()
        .user_agent("ProjectNoxDesktop/0.4.1")
        .build()
        .map_err(|e| format!("HTTP client error: {e}"))?;
    let tl = if req.target_lang.eq_ignore_ascii_case("pt-br") {
        "pt"
    } else {
        req.target_lang.as_str()
    };
    let is_pt = tl.starts_with("pt");
    let mut results = Vec::with_capacity(req.texts.len());
    let mut fallback_used = false;
    let mut provider_used = req.provider_id.clone();

    for raw in &req.texts {
        if raw.trim().is_empty() {
            results.push(String::new());
            continue;
        }
        let (masked, gmap) = apply_glossary_placeholders(raw, &req.glossary);

        let translated = match req.provider_id.as_str() {
            "openai" | "openrouter" | "groq" | "deepseek" | "grok" | "custom" => {
                let ep = match (req.provider_id.as_str(), req.endpoint_url.as_deref()) {
                    (_, Some(u)) if !u.trim().is_empty() => u.to_string(),
                    ("openrouter", _) => "https://openrouter.ai/api/v1/chat/completions".into(),
                    ("groq", _) => "https://api.groq.com/openai/v1/chat/completions".into(),
                    ("deepseek", _) => "https://api.deepseek.com/v1/chat/completions".into(),
                    ("grok", _) => "https://api.x.ai/v1/chat/completions".into(),
                    _ => "https://api.openai.com/v1/chat/completions".into(),
                };
                let model = req.model.as_deref().unwrap_or(match req.provider_id.as_str() {
                    "groq" => "llama-3.3-70b-versatile",
                    "deepseek" => "deepseek-chat",
                    "grok" => "grok-2-latest",
                    _ => "gpt-4o-mini",
                });
                let key = req.api_key.as_deref().unwrap_or("");
                if key.is_empty() && req.provider_id != "custom" {
                    fallback_used = true;
                    provider_used = "ultra_google_fallback".into();
                    translate_google_free(&client, &masked, &req.source_lang, tl).await?
                } else {
                    translate_openai_compatible(&client, &ep, key, model, &masked, &req.target_lang).await?
                }
            }
            "mymemory" => translate_mymemory(&client, &masked, &req.source_lang, tl).await?,
            _ => {
                // Ultra Tradução consensus: Google free primary -> MyMemory guard escalation
                match translate_google_free(&client, &masked, &req.source_lang, tl).await {
                    Ok(cand) if is_valid_translation(&masked, &cand) => cand,
                    _ => {
                        fallback_used = true;
                        provider_used = "ultra_mymemory_rescue".into();
                        translate_mymemory(&client, &masked, &req.source_lang, tl).await?
                    }
                }
            }
        };

        let restored = restore_glossary_placeholders(&translated, &gmap);
        let final_txt = if is_pt { post_edit_pt_br(&restored) } else { restored };
        results.push(final_txt);
    }

    Ok(TranslationResult {
        provider_used,
        translations: results,
        fallback_used,
    })
}
