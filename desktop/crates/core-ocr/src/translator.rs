use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::net::IpAddr;
use std::time::Duration;

fn default_temperature() -> f32 {
    0.3
}

fn default_max_output_tokens() -> u32 {
    8192
}

/// Extended translation orchestration options shared by `TranslationRequest` and
/// `translate_batch_with_options`.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationOptions {
    #[serde(default = "default_temperature")]
    pub temperature: f32,
    #[serde(default = "default_max_output_tokens")]
    pub max_output_tokens: u32,
    #[serde(default)]
    pub mymemory_email: Option<String>,
    #[serde(default)]
    pub fallback_engine: Option<String>,
    #[serde(default)]
    pub fallback_api_key: Option<String>,
    #[serde(default)]
    pub fallback_endpoint_url: Option<String>,
    #[serde(default)]
    pub fallback_model: Option<String>,
    #[serde(default)]
    pub azure_region: Option<String>,
    #[serde(default)]
    pub strict_offline_mode: bool,
    #[serde(default)]
    pub allow_paid_key_fallback: bool,
    #[serde(default)]
    pub preserve_html: bool,
    #[serde(default)]
    pub glossary: HashMap<String, String>,
}

impl Default for TranslationOptions {
    fn default() -> Self {
        Self {
            temperature: default_temperature(),
            max_output_tokens: default_max_output_tokens(),
            mymemory_email: None,
            fallback_engine: None,
            fallback_api_key: None,
            fallback_endpoint_url: None,
            fallback_model: None,
            azure_region: None,
            strict_offline_mode: false,
            allow_paid_key_fallback: false,
            preserve_html: false,
            glossary: HashMap::new(),
        }
    }
}

impl TranslationOptions {
    pub fn from_request(req: &TranslationRequest) -> Self {
        Self {
            temperature: req.temperature,
            max_output_tokens: req.max_output_tokens,
            mymemory_email: req.mymemory_email.clone(),
            fallback_engine: req.fallback_engine.clone(),
            fallback_api_key: None,
            fallback_endpoint_url: None,
            fallback_model: None,
            azure_region: req.azure_region.clone(),
            strict_offline_mode: req.strict_offline_mode,
            allow_paid_key_fallback: req.allow_paid_key_fallback,
            preserve_html: req.preserve_html,
            glossary: req.glossary.clone(),
        }
    }
}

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
    #[serde(default = "default_temperature")]
    pub temperature: f32,
    #[serde(default = "default_max_output_tokens")]
    pub max_output_tokens: u32,
    #[serde(default)]
    pub mymemory_email: Option<String>,
    #[serde(default)]
    pub fallback_engine: Option<String>,
    #[serde(default)]
    pub azure_region: Option<String>,
    #[serde(default)]
    pub strict_offline_mode: bool,
    #[serde(default)]
    pub allow_paid_key_fallback: bool,
    #[serde(default)]
    pub preserve_html: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationResult {
    pub provider_used: String,
    pub translations: Vec<String>,
    pub fallback_used: bool,
}

/// Prepared HTTP request emitted by provider builders before execution.
/// Keeping construction pure enables thorough offline unit tests without network access.
#[derive(Debug, Clone)]
pub struct BuiltProviderRequest {
    pub provider_id: String,
    pub method: &'static str,
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub query: Vec<(String, String)>,
    pub body_json: Option<serde_json::Value>,
}

/// Normalizes provider aliases across Desktop UI, Android parity IDs, and vault secret names.
pub fn normalize_provider_id(raw: &str) -> String {
    let clean = raw.trim().to_ascii_lowercase().replace('-', "_");
    match clean.as_str() {
        "" | "ultra" | "ultra_traducao" | "consensus" => "ultra".into(),
        "google" | "google_free" | "google_translate" | "gtx" => "google_free".into(),
        "mymemory" | "my_memory" => "mymemory".into(),
        "openai" => "openai".into(),
        "openrouter" | "open_router" => "openrouter".into(),
        "groq" => "groq".into(),
        "deepseek" | "deep_seek" => "deepseek".into(),
        "grok" | "xai" => "grok".into(),
        "anthropic" | "claude" => "anthropic".into(),
        "gemini" | "google_gemini" => "gemini".into(),
        "deepl" => "deepl".into(),
        "azure" | "azure_translator" => "azure".into(),
        "libretranslate" | "libre_translate" => "libretranslate".into(),
        "custom" | "custom_openai" | "ollama" | "local_llm" => "custom".into(),
        "local_offline" | "offline" | "none" => "local_offline".into(),
        other => other.to_string(),
    }
}

/// Returns `true` for providers that consume paid API credentials / metered quotas.
pub fn is_paid_provider(provider_id: &str) -> bool {
    matches!(
        normalize_provider_id(provider_id).as_str(),
        "openai"
            | "openrouter"
            | "groq"
            | "deepseek"
            | "grok"
            | "anthropic"
            | "gemini"
            | "deepl"
            | "azure"
    )
}

/// Parses the host of an HTTP(S) URL and returns `true` only for genuine loopback targets.
pub fn is_loopback_endpoint(url: &str) -> bool {
    let trimmed = url.trim();
    let rest = if let Some(s) = trimmed.strip_prefix("http://") {
        s
    } else if let Some(s) = trimmed.strip_prefix("https://") {
        s
    } else {
        return false;
    };
    let authority = rest
        .split(['/', '?', '#'])
        .next()
        .unwrap_or("")
        .trim();
    if authority.is_empty() {
        return false;
    }
    let host_port = authority.rsplit('@').next().unwrap_or(authority);
    let host = if let Some(after_bracket) = host_port.strip_prefix('[') {
        after_bracket.split(']').next().unwrap_or("")
    } else {
        host_port.split(':').next().unwrap_or("")
    };
    if host.eq_ignore_ascii_case("localhost") {
        return true;
    }
    host.parse::<IpAddr>()
        .map(|ip| ip.is_loopback())
        .unwrap_or(false)
}

/// Returns `true` if the selected provider requires external internet access.
pub fn requires_network(provider_id: &str, endpoint_url: Option<&str>) -> bool {
    match normalize_provider_id(provider_id).as_str() {
        "local_offline" => false,
        "libretranslate" | "custom" => endpoint_url
            .map(|u| u.trim())
            .filter(|u| !u.is_empty())
            .map(|u| !is_loopback_endpoint(u))
            .unwrap_or(true),
        _ => true,
    }
}

/// Rejects remote providers when `strict_offline_mode` is enabled.
pub fn check_strict_offline_gate(
    provider_id: &str,
    endpoint_url: Option<&str>,
    strict_offline_mode: bool,
) -> Result<(), String> {
    if strict_offline_mode && requires_network(provider_id, endpoint_url) {
        return Err(format!(
            "STRICT_OFFLINE: modo estritamente offline ativo — o provedor '{provider_id}' requer acesso à rede e foi bloqueado."
        ));
    }
    Ok(())
}

/// Rejects silent or unapproved escalation to paid API providers.
pub fn check_paid_fallback_allowed(
    fallback_provider: &str,
    allow_paid_key_fallback: bool,
) -> Result<(), String> {
    let norm = normalize_provider_id(fallback_provider);
    if is_paid_provider(&norm) && !allow_paid_key_fallback {
        return Err(format!(
            "PAID_FALLBACK_BLOCKED: fallback para provedor pago '{norm}' bloqueado (ative allowPaidKeyFallback para permitir)."
        ));
    }
    Ok(())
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
    restore_sentinel_tokens(text, map)
}

/// Replaces HTML tags with `NOXHTML####ZXQ` placeholders so machine/LLM translators preserve markup.
pub fn apply_html_placeholders(text: &str) -> (String, Vec<(String, String)>) {
    let bytes = text.as_bytes();
    let mut out = String::with_capacity(text.len());
    let mut map = Vec::new();
    let mut i = 0usize;

    while i < bytes.len() {
        if bytes[i] == b'<' && i + 1 < bytes.len() {
            let next = bytes[i + 1];
            let starts_tag = next.is_ascii_alphabetic()
                || next == b'/'
                || next == b'!'
                || next == b'?';
            if starts_tag {
                let is_comment = text[i..].starts_with("<!--");
                let mut end_idx = None;
                let mut quote: Option<u8> = None;
                let mut j = i + 1;
                while j < bytes.len() {
                    let b = bytes[j];
                    if is_comment {
                        if text[j..].starts_with("-->") {
                            end_idx = Some(j + 3);
                            break;
                        }
                        j += 1;
                        continue;
                    }
                    if let Some(q) = quote {
                        if b == q {
                            quote = None;
                        }
                    } else if b == b'"' || b == b'\'' {
                        quote = Some(b);
                    } else if b == b'>' {
                        end_idx = Some(j + 1);
                        break;
                    }
                    j += 1;
                }
                if let Some(end) = end_idx {
                    let tag = &text[i..end];
                    let token = format!("NOXHTML{:04}ZXQ", map.len());
                    map.push((token.clone(), tag.to_string()));
                    out.push_str(&token);
                    i = end;
                    continue;
                }
            }
        }
        let ch = text[i..].chars().next().unwrap();
        out.push(ch);
        i += ch.len_utf8();
    }

    (out, map)
}

pub fn restore_html_placeholders(text: &str, map: &[(String, String)]) -> String {
    restore_sentinel_tokens(text, map)
}

fn restore_sentinel_tokens(text: &str, map: &[(String, String)]) -> String {
    let mut out = text.to_string();
    for (token, original) in map {
        if out.contains(token.as_str()) {
            out = out.replace(token.as_str(), original);
        } else {
            let lower_out = out.to_ascii_lowercase();
            let lower_tok = token.to_ascii_lowercase();
            if let Some(pos) = lower_out.find(&lower_tok) {
                let end = pos + token.len();
                if out.is_char_boundary(pos) && out.is_char_boundary(end) {
                    out.replace_range(pos..end, original);
                }
            }
        }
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

fn short_lang_code(raw: &str) -> String {
    let clean = raw.trim().to_ascii_lowercase().replace('_', "-");
    if clean.is_empty() || clean == "auto" {
        return "auto".into();
    }
    if clean.starts_with("pt") {
        return "pt".into();
    }
    clean.split('-').next().unwrap_or(&clean).to_string()
}

fn deepl_target_lang(raw: &str) -> String {
    let clean = raw.trim().to_ascii_lowercase().replace('_', "-");
    match clean.as_str() {
        "pt" | "pt-br" => "PT-BR".into(),
        "pt-pt" => "PT-PT".into(),
        "en" | "en-us" => "EN-US".into(),
        "en-gb" => "EN-GB".into(),
        "zh" | "zh-cn" | "zh-hans" => "ZH-HANS".into(),
        "zh-tw" | "zh-hant" => "ZH-HANT".into(),
        other => other.split('-').next().unwrap_or(other).to_ascii_uppercase(),
    }
}

fn llm_system_prompt(target_lang: &str) -> String {
    format!(
        "You are an expert manga/manhwa/light novel translator. Translate faithfully and naturally into {target_lang}. Preserve proper nouns, sentinel tokens like NOXTERM0000ZXQ or NOXHTML0000ZXQ exactly unchanged, and tone. Output ONLY the translated text."
    )
}

fn require_non_empty_key<'a>(provider_id: &str, api_key: &'a str) -> Result<&'a str, String> {
    let trimmed = api_key.trim();
    if trimmed.is_empty() {
        return Err(format!(
            "AUTH_REQUIRED: chave de API ausente para o provedor '{provider_id}'."
        ));
    }
    Ok(trimmed)
}

fn openai_default_endpoint(provider_id: &str) -> &'static str {
    match provider_id {
        "openrouter" => "https://openrouter.ai/api/v1/chat/completions",
        "groq" => "https://api.groq.com/openai/v1/chat/completions",
        "deepseek" => "https://api.deepseek.com/v1/chat/completions",
        "grok" => "https://api.x.ai/v1/chat/completions",
        _ => "https://api.openai.com/v1/chat/completions",
    }
}

fn openai_default_model(provider_id: &str) -> &'static str {
    match provider_id {
        "openrouter" => "google/gemini-2.5-flash",
        "groq" => "llama-3.3-70b-versatile",
        "deepseek" => "deepseek-chat",
        "grok" => "grok-2-latest",
        _ => "gpt-4.1-mini",
    }
}

pub fn build_google_free_request(text: &str, sl: &str, tl: &str) -> BuiltProviderRequest {
    let sl_param = if sl.trim().is_empty() || sl == "auto" {
        "auto"
    } else {
        sl
    };
    BuiltProviderRequest {
        provider_id: "google_free".into(),
        method: "GET",
        url: "https://translate.googleapis.com/translate_a/single".into(),
        headers: Vec::new(),
        query: vec![
            ("client".into(), "gtx".into()),
            ("sl".into(), sl_param.into()),
            ("tl".into(), tl.into()),
            ("dt".into(), "t".into()),
            ("q".into(), text.into()),
        ],
        body_json: None,
    }
}

pub fn build_mymemory_request(
    text: &str,
    sl: &str,
    tl: &str,
    email: Option<&str>,
) -> BuiltProviderRequest {
    let src = if sl == "auto" || sl.trim().is_empty() {
        "en"
    } else {
        sl
    };
    let mut query = vec![
        ("q".into(), text.into()),
        ("langpair".into(), format!("{src}|{tl}")),
    ];
    if let Some(em) = email.map(str::trim).filter(|s| !s.is_empty()) {
        query.push(("de".into(), em.to_string()));
    }
    BuiltProviderRequest {
        provider_id: "mymemory".into(),
        method: "GET",
        url: "https://api.mymemory.translated.net/get".into(),
        headers: Vec::new(),
        query,
        body_json: None,
    }
}

pub fn build_openai_compatible_request(
    provider_id: &str,
    endpoint: &str,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
    require_key: bool,
) -> Result<BuiltProviderRequest, String> {
    let key = if require_key {
        require_non_empty_key(provider_id, api_key)?
    } else {
        api_key.trim()
    };
    let mut headers = vec![("Content-Type".into(), "application/json".into())];
    if !key.is_empty() {
        headers.push(("Authorization".into(), format!("Bearer {key}")));
    }
    let body = serde_json::json!({
        "model": model,
        "temperature": temperature.clamp(0.0, 2.0),
        "max_tokens": max_output_tokens.max(1),
        "messages": [
            { "role": "system", "content": llm_system_prompt(target_lang) },
            { "role": "user", "content": text }
        ]
    });
    Ok(BuiltProviderRequest {
        provider_id: provider_id.into(),
        method: "POST",
        url: endpoint.trim().to_string(),
        headers,
        query: Vec::new(),
        body_json: Some(body),
    })
}

pub fn build_anthropic_request(
    endpoint: Option<&str>,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
) -> Result<BuiltProviderRequest, String> {
    let key = require_non_empty_key("anthropic", api_key)?;
    let url = endpoint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("https://api.anthropic.com/v1/messages")
        .to_string();
    let model_name = if model.trim().is_empty() {
        "claude-3-5-haiku-latest"
    } else {
        model.trim()
    };
    let body = serde_json::json!({
        "model": model_name,
        "max_tokens": max_output_tokens.max(1),
        "temperature": temperature.clamp(0.0, 1.0),
        "system": llm_system_prompt(target_lang),
        "messages": [
            { "role": "user", "content": text }
        ]
    });
    Ok(BuiltProviderRequest {
        provider_id: "anthropic".into(),
        method: "POST",
        url,
        headers: vec![
            ("Content-Type".into(), "application/json".into()),
            ("x-api-key".into(), key.to_string()),
            ("anthropic-version".into(), "2023-06-01".into()),
        ],
        query: Vec::new(),
        body_json: Some(body),
    })
}

pub fn build_deepl_request(
    endpoint: Option<&str>,
    api_key: &str,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<BuiltProviderRequest, String> {
    let key = require_non_empty_key("deepl", api_key)?;
    let url = endpoint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| {
            if key.ends_with(":fx") {
                "https://api-free.deepl.com/v2/translate".into()
            } else {
                "https://api.deepl.com/v2/translate".into()
            }
        });
    let mut body = serde_json::json!({
        "text": [text],
        "target_lang": deepl_target_lang(target_lang),
    });
    let src = short_lang_code(source_lang);
    if src != "auto" {
        body["source_lang"] = serde_json::Value::String(src.to_ascii_uppercase());
    }
    Ok(BuiltProviderRequest {
        provider_id: "deepl".into(),
        method: "POST",
        url,
        headers: vec![
            ("Content-Type".into(), "application/json".into()),
            ("Authorization".into(), format!("DeepL-Auth-Key {key}")),
        ],
        query: Vec::new(),
        body_json: Some(body),
    })
}

pub fn build_azure_request(
    endpoint: Option<&str>,
    region: Option<&str>,
    api_key: &str,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<BuiltProviderRequest, String> {
    let key = require_non_empty_key("azure", api_key)?;
    let url = endpoint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("https://api.cognitive.microsofttranslator.com/translate")
        .to_string();
    let region_val = region
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("global");
    let to_code = short_lang_code(target_lang);
    let mut query = vec![
        ("api-version".into(), "3.0".into()),
        ("to".into(), to_code),
    ];
    let from_code = short_lang_code(source_lang);
    if from_code != "auto" {
        query.push(("from".into(), from_code));
    }
    let body = serde_json::json!([{ "Text": text }]);
    Ok(BuiltProviderRequest {
        provider_id: "azure".into(),
        method: "POST",
        url,
        headers: vec![
            ("Content-Type".into(), "application/json".into()),
            ("Ocp-Apim-Subscription-Key".into(), key.to_string()),
            ("Ocp-Apim-Subscription-Region".into(), region_val.to_string()),
        ],
        query,
        body_json: Some(body),
    })
}

pub fn build_libretranslate_request(
    endpoint: Option<&str>,
    api_key: Option<&str>,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<BuiltProviderRequest, String> {
    let url = endpoint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("https://libretranslate.com/translate")
        .to_string();
    let mut body = serde_json::json!({
        "q": text,
        "source": short_lang_code(source_lang),
        "target": short_lang_code(target_lang),
        "format": "text",
    });
    if let Some(key) = api_key.map(str::trim).filter(|s| !s.is_empty()) {
        body["api_key"] = serde_json::Value::String(key.to_string());
    }
    Ok(BuiltProviderRequest {
        provider_id: "libretranslate".into(),
        method: "POST",
        url,
        headers: vec![("Content-Type".into(), "application/json".into())],
        query: Vec::new(),
        body_json: Some(body),
    })
}

pub fn build_gemini_request(
    endpoint: Option<&str>,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
) -> Result<BuiltProviderRequest, String> {
    let key = require_non_empty_key("gemini", api_key)?;
    let model_name = if model.trim().is_empty() {
        "gemini-2.5-flash"
    } else {
        model.trim()
    };
    let url = endpoint
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| {
            format!(
                "https://generativelanguage.googleapis.com/v1beta/models/{model_name}:generateContent"
            )
        });
    let body = serde_json::json!({
        "systemInstruction": {
            "parts": [{ "text": llm_system_prompt(target_lang) }]
        },
        "contents": [
            { "role": "user", "parts": [{ "text": text }] }
        ],
        "generationConfig": {
            "temperature": temperature.clamp(0.0, 2.0),
            "maxOutputTokens": max_output_tokens.max(1)
        }
    });
    Ok(BuiltProviderRequest {
        provider_id: "gemini".into(),
        method: "POST",
        url,
        headers: vec![
            ("Content-Type".into(), "application/json".into()),
            ("x-goog-api-key".into(), key.to_string()),
        ],
        query: Vec::new(),
        body_json: Some(body),
    })
}

/// Extracts translated text from provider JSON payloads.
pub fn parse_provider_response(
    provider_id: &str,
    val: &serde_json::Value,
) -> Result<String, String> {
    let norm = normalize_provider_id(provider_id);
    let extracted = match norm.as_str() {
        "google_free" | "ultra" => {
            let mut out = String::new();
            if let Some(segs) = val.get(0).and_then(|v| v.as_array()) {
                for seg in segs {
                    if let Some(piece) = seg.get(0).and_then(|v| v.as_str()) {
                        out.push_str(piece);
                    }
                }
            }
            out
        }
        "mymemory" => val
            .pointer("/responseData/translatedText")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        "anthropic" => val
            .get("content")
            .and_then(|v| v.as_array())
            .map(|blocks| {
                blocks
                    .iter()
                    .filter_map(|b| {
                        let ty = b.get("type").and_then(|t| t.as_str()).unwrap_or("text");
                        if ty == "text" {
                            b.get("text").and_then(|s| s.as_str())
                        } else {
                            None
                        }
                    })
                    .collect::<Vec<_>>()
                    .join("")
            })
            .unwrap_or_default(),
        "deepl" => val
            .pointer("/translations/0/text")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        "azure" => val
            .pointer("/0/translations/0/text")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        "libretranslate" => val
            .pointer("/translatedText")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        "gemini" => val
            .pointer("/candidates/0/content/parts")
            .and_then(|v| v.as_array())
            .map(|parts| {
                parts
                    .iter()
                    .filter_map(|p| p.get("text").and_then(|t| t.as_str()))
                    .collect::<Vec<_>>()
                    .join("")
            })
            .unwrap_or_default(),
        _ => val
            .pointer("/choices/0/message/content")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
    };
    let trimmed = extracted.trim().to_string();
    if trimmed.is_empty() {
        Err(format!("Resposta vazia do provedor '{norm}'."))
    } else {
        Ok(trimmed)
    }
}

async fn execute_prepared_request(
    client: &reqwest::Client,
    built: &BuiltProviderRequest,
    timeout: Duration,
) -> Result<serde_json::Value, String> {
    let mut rb = match built.method {
        "GET" => client.get(&built.url),
        _ => client.post(&built.url),
    };
    rb = rb.timeout(timeout);
    if !built.query.is_empty() {
        rb = rb.query(&built.query);
    }
    for (k, v) in &built.headers {
        rb = rb.header(k.as_str(), v.as_str());
    }
    if let Some(body) = &built.body_json {
        rb = rb.json(body);
    }
    let resp = rb
        .send()
        .await
        .map_err(|e| format!("{} erro de rede: {}", built.provider_id, e.without_url()))?;
    if !resp.status().is_success() {
        return Err(format!(
            "{} HTTP {}",
            built.provider_id,
            resp.status()
        ));
    }
    resp.json()
        .await
        .map_err(|e| format!("{} JSON inválido: {}", built.provider_id, e.without_url()))
}

/// Translates via Google Translate free web endpoint (`gtx`), returning real translations.
pub async fn translate_google_free(
    client: &reqwest::Client,
    text: &str,
    sl: &str,
    tl: &str,
) -> Result<String, String> {
    let built = build_google_free_request(text, sl, tl);
    let val = execute_prepared_request(client, &built, Duration::from_secs(15)).await?;
    parse_provider_response("google_free", &val)
}

/// Translates via MyMemory free API (consensus fallback in Ultra Tradução).
pub async fn translate_mymemory(
    client: &reqwest::Client,
    text: &str,
    sl: &str,
    tl: &str,
) -> Result<String, String> {
    translate_mymemory_with_email(client, text, sl, tl, None).await
}

pub async fn translate_mymemory_with_email(
    client: &reqwest::Client,
    text: &str,
    sl: &str,
    tl: &str,
    email: Option<&str>,
) -> Result<String, String> {
    let built = build_mymemory_request(text, sl, tl, email);
    let val = execute_prepared_request(client, &built, Duration::from_secs(15)).await?;
    parse_provider_response("mymemory", &val)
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
    translate_openai_compatible_with_opts(
        client,
        "openai",
        endpoint,
        api_key,
        model,
        text,
        target_lang,
        default_temperature(),
        default_max_output_tokens(),
        true,
    )
    .await
}

#[allow(clippy::too_many_arguments)]
pub async fn translate_openai_compatible_with_opts(
    client: &reqwest::Client,
    provider_id: &str,
    endpoint: &str,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
    require_key: bool,
) -> Result<String, String> {
    let built = build_openai_compatible_request(
        provider_id,
        endpoint,
        api_key,
        model,
        text,
        target_lang,
        temperature,
        max_output_tokens,
        require_key,
    )?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(30)).await?;
    parse_provider_response(provider_id, &val)
}

pub async fn translate_anthropic(
    client: &reqwest::Client,
    endpoint: Option<&str>,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
) -> Result<String, String> {
    let built = build_anthropic_request(
        endpoint,
        api_key,
        model,
        text,
        target_lang,
        temperature,
        max_output_tokens,
    )?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(30)).await?;
    parse_provider_response("anthropic", &val)
}

pub async fn translate_deepl(
    client: &reqwest::Client,
    endpoint: Option<&str>,
    api_key: &str,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<String, String> {
    let built = build_deepl_request(endpoint, api_key, text, source_lang, target_lang)?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(20)).await?;
    parse_provider_response("deepl", &val)
}

pub async fn translate_azure(
    client: &reqwest::Client,
    endpoint: Option<&str>,
    region: Option<&str>,
    api_key: &str,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<String, String> {
    let built = build_azure_request(endpoint, region, api_key, text, source_lang, target_lang)?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(20)).await?;
    parse_provider_response("azure", &val)
}

pub async fn translate_libretranslate(
    client: &reqwest::Client,
    endpoint: Option<&str>,
    api_key: Option<&str>,
    text: &str,
    source_lang: &str,
    target_lang: &str,
) -> Result<String, String> {
    let built = build_libretranslate_request(endpoint, api_key, text, source_lang, target_lang)?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(20)).await?;
    parse_provider_response("libretranslate", &val)
}

pub async fn translate_gemini(
    client: &reqwest::Client,
    endpoint: Option<&str>,
    api_key: &str,
    model: &str,
    text: &str,
    target_lang: &str,
    temperature: f32,
    max_output_tokens: u32,
) -> Result<String, String> {
    let built = build_gemini_request(
        endpoint,
        api_key,
        model,
        text,
        target_lang,
        temperature,
        max_output_tokens,
    )?;
    let val = execute_prepared_request(client, &built, Duration::from_secs(30)).await?;
    parse_provider_response("gemini", &val)
}

#[allow(clippy::too_many_arguments)]
async fn dispatch_single_provider(
    client: &reqwest::Client,
    provider_id: &str,
    api_key: Option<&str>,
    endpoint_url: Option<&str>,
    model: Option<&str>,
    text: &str,
    source_lang: &str,
    target_lang: &str,
    opts: &TranslationOptions,
) -> Result<String, String> {
    let norm = normalize_provider_id(provider_id);
    check_strict_offline_gate(&norm, endpoint_url, opts.strict_offline_mode)?;
    let tl = short_lang_code(target_lang);
    let key = api_key.unwrap_or("");

    match norm.as_str() {
        "local_offline" => Err(
            "OFFLINE_ENGINE_UNAVAILABLE: nenhum modelo neural de tradução offline está instalado localmente."
                .into(),
        ),
        "openai" | "openrouter" | "groq" | "deepseek" | "grok" | "custom" => {
            let ep = endpoint_url
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| openai_default_endpoint(&norm));
            let mdl = model
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| openai_default_model(&norm));
            translate_openai_compatible_with_opts(
                client,
                &norm,
                ep,
                key,
                mdl,
                text,
                target_lang,
                opts.temperature,
                opts.max_output_tokens,
                norm != "custom",
            )
            .await
        }
        "anthropic" => {
            let mdl = model
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("claude-3-5-haiku-latest");
            translate_anthropic(
                client,
                endpoint_url,
                key,
                mdl,
                text,
                target_lang,
                opts.temperature,
                opts.max_output_tokens,
            )
            .await
        }
        "gemini" => {
            let mdl = model
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .unwrap_or("gemini-2.5-flash");
            translate_gemini(
                client,
                endpoint_url,
                key,
                mdl,
                text,
                target_lang,
                opts.temperature,
                opts.max_output_tokens,
            )
            .await
        }
        "deepl" => {
            translate_deepl(client, endpoint_url, key, text, source_lang, target_lang).await
        }
        "azure" => {
            translate_azure(
                client,
                endpoint_url,
                opts.azure_region.as_deref(),
                key,
                text,
                source_lang,
                target_lang,
            )
            .await
        }
        "libretranslate" => {
            translate_libretranslate(client, endpoint_url, api_key, text, source_lang, target_lang)
                .await
        }
        "mymemory" => {
            translate_mymemory_with_email(
                client,
                text,
                source_lang,
                &tl,
                opts.mymemory_email.as_deref(),
            )
            .await
        }
        "google_free" | "ultra" => translate_google_free(client, text, source_lang, &tl).await,
        other => Err(format!("Provedor de tradução não suportado: '{other}'.")),
    }
}

/// Ultra Tradução consensus orchestrator matching Android's MegaTranslator.
pub async fn translate_batch_ultra(req: &TranslationRequest) -> Result<TranslationResult, String> {
    let opts = TranslationOptions::from_request(req);
    translate_batch_with_options(req, &opts).await
}

/// Orchestrates batch translation with full extended options (strict offline gate,
/// paid fallback guard, HTML tag protection, glossary placeholders, and multi-provider routing).
pub async fn translate_batch_with_options(
    req: &TranslationRequest,
    opts: &TranslationOptions,
) -> Result<TranslationResult, String> {
    let primary = normalize_provider_id(&req.provider_id);
    check_strict_offline_gate(&primary, req.endpoint_url.as_deref(), opts.strict_offline_mode)?;
    if primary == "local_offline" {
        return Err(
            "OFFLINE_ENGINE_UNAVAILABLE: nenhum modelo neural de tradução offline está instalado localmente."
                .into(),
        );
    }

    let mut merged_glossary = req.glossary.clone();
    for (k, v) in &opts.glossary {
        merged_glossary.insert(k.clone(), v.clone());
    }

    let fallback_norm = opts
        .fallback_engine
        .as_deref()
        .map(normalize_provider_id)
        .filter(|s| !s.is_empty() && s != &primary && s != "local_offline");

    let client = reqwest::Client::builder()
        .user_agent("ProjectNoxDesktop/0.4.1")
        .build()
        .map_err(|e| format!("HTTP client error: {e}"))?;

    let is_pt = short_lang_code(&req.target_lang) == "pt";
    let mut results = Vec::with_capacity(req.texts.len());
    let mut fallback_used = false;
    let mut provider_used = primary.clone();

    for raw in &req.texts {
        if raw.trim().is_empty() {
            results.push(String::new());
            continue;
        }

        let (html_masked, html_map) = if opts.preserve_html {
            apply_html_placeholders(raw)
        } else {
            (raw.clone(), Vec::new())
        };
        let (masked, glossary_map) = apply_glossary_placeholders(&html_masked, &merged_glossary);

        let primary_attempt = dispatch_single_provider(
            &client,
            &primary,
            req.api_key.as_deref(),
            req.endpoint_url.as_deref(),
            req.model.as_deref(),
            &masked,
            &req.source_lang,
            &req.target_lang,
            opts,
        )
        .await;

        let translated = match primary_attempt {
            Ok(cand) if primary != "ultra" || is_valid_translation(&masked, &cand) => cand,
            Ok(_weak_ultra) => {
                let fb = fallback_norm.as_deref().unwrap_or("mymemory");
                check_paid_fallback_allowed(fb, opts.allow_paid_key_fallback)?;
                let fb_key = if fb == "mymemory" && fallback_norm.is_none() {
                    None
                } else {
                    opts.fallback_api_key.as_deref()
                };
                let fb_ep = if fb == "mymemory" && fallback_norm.is_none() {
                    None
                } else {
                    opts.fallback_endpoint_url.as_deref()
                };
                let fb_model = if fb == "mymemory" && fallback_norm.is_none() {
                    None
                } else {
                    opts.fallback_model.as_deref()
                };
                fallback_used = true;
                provider_used = if fallback_norm.is_none() {
                    "ultra_mymemory_rescue".into()
                } else {
                    fb.to_string()
                };
                dispatch_single_provider(
                    &client,
                    fb,
                    fb_key,
                    fb_ep,
                    fb_model,
                    &masked,
                    &req.source_lang,
                    &req.target_lang,
                    opts,
                )
                .await?
            }
            Err(primary_err) => {
                if let Some(fb) = fallback_norm.as_deref() {
                    check_paid_fallback_allowed(fb, opts.allow_paid_key_fallback)?;
                    fallback_used = true;
                    provider_used = fb.to_string();
                    dispatch_single_provider(
                        &client,
                        fb,
                        opts.fallback_api_key.as_deref(),
                        opts.fallback_endpoint_url.as_deref(),
                        opts.fallback_model.as_deref(),
                        &masked,
                        &req.source_lang,
                        &req.target_lang,
                        opts,
                    )
                    .await
                    .map_err(|fb_err| format!("{primary_err} | fallback '{fb}' falhou: {fb_err}"))?
                } else if primary == "ultra" || primary == "google_free" {
                    // Ultra / Google Free only rescues using free MyMemory, never a paid provider.
                    fallback_used = true;
                    provider_used = if primary == "ultra" {
                        "ultra_mymemory_rescue".into()
                    } else {
                        "mymemory_rescue".into()
                    };
                    translate_mymemory_with_email(
                        &client,
                        &masked,
                        &req.source_lang,
                        &short_lang_code(&req.target_lang),
                        opts.mymemory_email.as_deref(),
                    )
                    .await
                    .map_err(|fb_err| format!("{primary_err} | rescue MyMemory falhou: {fb_err}"))?
                } else {
                    return Err(primary_err);
                }
            }
        };

        // Post-edit before restoring sentinel tokens so HTML tags and glossary terms stay exact.
        let edited = if is_pt {
            post_edit_pt_br(&translated)
        } else {
            translated
        };
        let glossary_restored = restore_glossary_placeholders(&edited, &glossary_map);
        let final_txt = if opts.preserve_html {
            restore_html_placeholders(&glossary_restored, &html_map)
        } else {
            glossary_restored
        };
        results.push(final_txt);
    }

    Ok(TranslationResult {
        provider_used,
        translations: results,
        fallback_used,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn loopback_endpoint_parser_rejects_spoofed_hosts() {
        assert!(is_loopback_endpoint("http://127.0.0.1:11434/v1/chat/completions"));
        assert!(is_loopback_endpoint("http://localhost:5000/translate"));
        assert!(is_loopback_endpoint("http://[::1]:8080/v1/chat/completions"));
        assert!(is_loopback_endpoint("https://127.0.0.5/translate"));
        assert!(!is_loopback_endpoint("http://127.0.0.1.evil.com/translate"));
        assert!(!is_loopback_endpoint("https://localhost.attacker.io/v1"));
        assert!(!is_loopback_endpoint("https://api.openai.com/v1/chat/completions"));
        assert!(!is_loopback_endpoint(""));
    }

    #[test]
    fn strict_offline_mode_blocks_remote_and_allows_loopback() {
        assert!(check_strict_offline_gate("google_free", None, true).is_err());
        assert!(check_strict_offline_gate("openai", None, true).is_err());
        assert!(check_strict_offline_gate("anthropic", None, true).is_err());
        assert!(check_strict_offline_gate("deepl", None, true).is_err());
        assert!(check_strict_offline_gate("azure", None, true).is_err());
        assert!(check_strict_offline_gate("gemini", None, true).is_err());
        assert!(check_strict_offline_gate("libretranslate", None, true).is_err());
        assert!(
            check_strict_offline_gate("libretranslate", Some("http://127.0.0.1:5000/translate"), true)
                .is_ok()
        );
        assert!(
            check_strict_offline_gate(
                "custom",
                Some("http://localhost:11434/v1/chat/completions"),
                true
            )
            .is_ok()
        );
        assert!(check_strict_offline_gate("local_offline", None, true).is_ok());
        assert!(check_strict_offline_gate("openai", None, false).is_ok());
    }

    #[test]
    fn allow_paid_key_fallback_blocks_silent_paid_escalation() {
        assert!(check_paid_fallback_allowed("openai", false).is_err());
        assert!(check_paid_fallback_allowed("anthropic", false).is_err());
        assert!(check_paid_fallback_allowed("gemini", false).is_err());
        assert!(check_paid_fallback_allowed("deepl", false).is_err());
        assert!(check_paid_fallback_allowed("azure", false).is_err());
        assert!(check_paid_fallback_allowed("openai", true).is_ok());
        assert!(check_paid_fallback_allowed("google_free", false).is_ok());
        assert!(check_paid_fallback_allowed("mymemory", false).is_ok());
    }

    #[test]
    fn auth_required_errors_when_api_key_missing() {
        assert!(build_anthropic_request(None, "", "claude-3-5-haiku-latest", "hi", "pt-BR", 0.3, 1024)
            .unwrap_err()
            .contains("AUTH_REQUIRED"));
        assert!(build_deepl_request(None, "   ", "hi", "en", "pt-BR")
            .unwrap_err()
            .contains("AUTH_REQUIRED"));
        assert!(build_azure_request(None, Some("global"), "", "hi", "en", "pt-BR")
            .unwrap_err()
            .contains("AUTH_REQUIRED"));
        assert!(build_gemini_request(None, "", "gemini-2.5-flash", "hi", "pt-BR", 0.3, 1024)
            .unwrap_err()
            .contains("AUTH_REQUIRED"));
        assert!(build_openai_compatible_request(
            "openai",
            "https://api.openai.com/v1/chat/completions",
            "",
            "gpt-4.1-mini",
            "hi",
            "pt-BR",
            0.3,
            1024,
            true
        )
        .unwrap_err()
        .contains("AUTH_REQUIRED"));
    }

    #[test]
    fn request_builders_format_all_providers_properly() {
        let ant = build_anthropic_request(
            None,
            "ant-key-123",
            "claude-3-5-haiku-latest",
            "Hello",
            "pt-BR",
            0.4,
            2048,
        )
        .unwrap();
        assert_eq!(ant.url, "https://api.anthropic.com/v1/messages");
        assert!(ant.headers.iter().any(|(k, v)| k == "x-api-key" && v == "ant-key-123"));
        assert!(ant.headers.iter().any(|(k, v)| k == "anthropic-version" && v == "2023-06-01"));
        assert_eq!(ant.body_json.unwrap()["max_tokens"], 2048);

        let dl = build_deepl_request(None, "abc123:fx", "Hello", "en", "pt-BR").unwrap();
        assert_eq!(dl.url, "https://api-free.deepl.com/v2/translate");
        assert!(dl.headers.iter().any(|(k, v)| k == "Authorization" && v == "DeepL-Auth-Key abc123:fx"));
        let dl_body = dl.body_json.unwrap();
        assert_eq!(dl_body["target_lang"], "PT-BR");
        assert_eq!(dl_body["source_lang"], "EN");

        let az = build_azure_request(None, Some("brazilsouth"), "az-key", "Hello", "en", "pt-BR").unwrap();
        assert_eq!(az.url, "https://api.cognitive.microsofttranslator.com/translate");
        assert!(az.headers.iter().any(|(k, v)| k == "Ocp-Apim-Subscription-Region" && v == "brazilsouth"));
        assert!(az.query.iter().any(|(k, v)| k == "to" && v == "pt"));
        assert!(az.query.iter().any(|(k, v)| k == "from" && v == "en"));

        let lt = build_libretranslate_request(
            Some("http://127.0.0.1:5000/translate"),
            Some("lt-key"),
            "Hello",
            "auto",
            "pt-BR",
        )
        .unwrap();
        assert_eq!(lt.url, "http://127.0.0.1:5000/translate");
        assert_eq!(lt.body_json.unwrap()["api_key"], "lt-key");

        let gm = build_gemini_request(
            None,
            "gem-key",
            "gemini-2.5-flash",
            "Hello",
            "pt-BR",
            0.25,
            4096,
        )
        .unwrap();
        assert!(gm.url.contains("gemini-2.5-flash:generateContent"));
        assert!(!gm.url.contains("gem-key"));
        assert!(gm.headers.iter().any(|(k, v)| k == "x-goog-api-key" && v == "gem-key"));
        assert_eq!(gm.body_json.unwrap()["generationConfig"]["maxOutputTokens"], 4096);

        let mm = build_mymemory_request("Hello", "en", "pt", Some("dev@example.com"));
        assert!(mm.query.iter().any(|(k, v)| k == "de" && v == "dev@example.com"));
    }

    #[test]
    fn preserve_html_and_glossary_roundtrip_without_tag_corruption() {
        let mut glossary = HashMap::new();
        glossary.insert("Shadow Monarch".to_string(), "Monarca das Sombras".to_string());
        let src = r#"<p class="Shadow Monarch">Arise, <em>Shadow Monarch</em>! 1 < 2.</p>"#;
        let (html_masked, html_map) = apply_html_placeholders(src);
        assert!(!html_masked.contains("<p"));
        assert!(!html_masked.contains("<em>"));
        assert!(html_masked.contains("1 < 2."));
        let (both_masked, gmap) = apply_glossary_placeholders(&html_masked, &glossary);
        let fake_translated = both_masked.replace("Arise,", "Erga-se,");
        let after_g = restore_glossary_placeholders(&fake_translated, &gmap);
        let after_h = restore_html_placeholders(&after_g, &html_map);
        assert_eq!(
            after_h,
            r#"<p class="Shadow Monarch">Erga-se, <em>Monarca das Sombras</em>! 1 < 2.</p>"#
        );
    }

    #[test]
    fn response_parsers_extract_text_for_all_providers() {
        assert_eq!(
            parse_provider_response("anthropic", &serde_json::json!({"content":[{"type":"text","text":"Olá"}]})).unwrap(),
            "Olá"
        );
        assert_eq!(
            parse_provider_response("deepl", &serde_json::json!({"translations":[{"text":"Olá"}]})).unwrap(),
            "Olá"
        );
        assert_eq!(
            parse_provider_response("azure", &serde_json::json!([{"translations":[{"text":"Olá"}]}])).unwrap(),
            "Olá"
        );
        assert_eq!(
            parse_provider_response("libretranslate", &serde_json::json!({"translatedText":"Olá"})).unwrap(),
            "Olá"
        );
        assert_eq!(
            parse_provider_response("gemini", &serde_json::json!({"candidates":[{"content":{"parts":[{"text":"Ol"},{"text":"á"}]}}]})).unwrap(),
            "Olá"
        );
        assert_eq!(
            parse_provider_response("openai", &serde_json::json!({"choices":[{"message":{"content":"Olá"}}]})).unwrap(),
            "Olá"
        );
    }

    #[tokio::test]
    async fn translate_batch_with_options_enforces_strict_offline_before_network() {
        let req = TranslationRequest {
            texts: vec!["Hello world".into()],
            source_lang: "en".into(),
            target_lang: "pt-BR".into(),
            provider_id: "google_free".into(),
            api_key: None,
            endpoint_url: None,
            model: None,
            glossary: HashMap::new(),
            temperature: 0.3,
            max_output_tokens: 8192,
            mymemory_email: None,
            fallback_engine: None,
            azure_region: None,
            strict_offline_mode: true,
            allow_paid_key_fallback: false,
            preserve_html: false,
        };
        let err = translate_batch_ultra(&req).await.unwrap_err();
        assert!(err.contains("STRICT_OFFLINE"));
    }

    #[tokio::test]
    async fn translate_batch_with_options_returns_auth_required_without_paid_key() {
        let req = TranslationRequest {
            texts: vec!["Hello world".into()],
            source_lang: "en".into(),
            target_lang: "pt-BR".into(),
            provider_id: "anthropic".into(),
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
        };
        let err = translate_batch_ultra(&req).await.unwrap_err();
        assert!(err.contains("AUTH_REQUIRED"));
    }
}
