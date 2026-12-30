//! Local OS-native Text-to-Speech backend for Light Novels (Linux espeak-ng/flite, Windows SAPI).
//! Text is always piped via stdin or temp UTF-8 file — never interpolated into shell arguments.

use base64::Engine as _;
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use tokio::io::AsyncWriteExt;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TtsStatusDto {
    pub available: bool,
    pub backend: String,
    pub binary_path: Option<String>,
    pub detail: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TtsVoiceDto {
    pub id: String,
    pub name: String,
    pub lang: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TtsAudioDto {
    pub mime: String,
    pub wav_base64: String,
    pub byte_len: usize,
    pub backend: String,
    pub voice: String,
}

fn candidate_tts_roots(resource_dir: Option<&Path>) -> Vec<PathBuf> {
    let mut roots = Vec::new();
    if let Some(rd) = resource_dir {
        roots.push(rd.join("tts"));
        roots.push(rd.join("resources").join("tts"));
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            roots.push(dir.join("tts"));
            roots.push(dir.join("resources").join("tts"));
            roots.push(dir.join("../share/project-nox-desktop/resources/tts"));
            roots.push(dir.join("../share/project-nox-desktop/tts"));
            roots.push(dir.join("../lib/project-nox-desktop/tts"));
        }
    }
    if let Ok(appdir) = std::env::var("APPDIR") {
        let base = PathBuf::from(&appdir);
        roots.push(base.join("usr/share/project-nox-desktop/resources/tts"));
        roots.push(base.join("usr/share/project-nox-desktop/tts"));
        roots.push(base.join("usr/lib/project-nox-desktop/resources/tts"));
        roots.push(base.join("usr/lib/project-nox-desktop/tts"));
    }
    roots.push(PathBuf::from("/app/share/project-nox-desktop/resources/tts"));
    roots
}

fn find_espeak_ng(resource_dir: Option<&Path>) -> Option<(PathBuf, Option<PathBuf>, Option<PathBuf>)> {
    for root in candidate_tts_roots(resource_dir) {
        let bin = root.join("espeak-ng");
        if bin.is_file() {
            let data = root.join("espeak-ng-data");
            let lib = root.join("lib");
            return Some((
                bin,
                if data.is_dir() { Some(data) } else { None },
                if lib.is_dir() { Some(lib) } else { None },
            ));
        }
    }
    let path_var = std::env::var_os("PATH")?;
    for dir in std::env::split_paths(&path_var) {
        let candidate = dir.join(if cfg!(windows) { "espeak-ng.exe" } else { "espeak-ng" });
        if candidate.is_file() {
            return Some((candidate, None, None));
        }
    }
    None
}

fn normalize_lang_for_espeak(lang: &str) -> String {
    let low = lang.trim().to_ascii_lowercase().replace('_', "-");
    if low.starts_with("pt-br") || low == "pt" {
        "pt-br".to_string()
    } else if low.starts_with("pt-pt") {
        "pt".to_string()
    } else if low.starts_with("es") {
        "es".to_string()
    } else if low.starts_with("en") {
        "en-us".to_string()
    } else if low.starts_with("ja") {
        "ja".to_string()
    } else if low.starts_with("fr") {
        "fr".to_string()
    } else {
        "pt-br".to_string()
    }
}

fn sanitize_voice_id(voice: Option<&str>, lang: &str) -> String {
    if let Some(v) = voice {
        let trimmed = v.trim();
        if !trimmed.is_empty()
            && trimmed.len() <= 48
            && trimmed
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'+'))
        {
            return trimmed.to_string();
        }
    }
    normalize_lang_for_espeak(lang)
}

pub fn get_status(resource_dir: Option<&Path>) -> TtsStatusDto {
    if let Some((bin, data, _lib)) = find_espeak_ng(resource_dir) {
        let bundled = data.is_some();
        return TtsStatusDto {
            available: true,
            backend: if bundled { "espeak-ng-bundled" } else { "espeak-ng" }.to_string(),
            binary_path: Some(bin.to_string_lossy().to_string()),
            detail: "Síntese local de voz pronta (espeak-ng).".to_string(),
        };
    }
    #[cfg(target_os = "windows")]
    {
        return TtsStatusDto {
            available: true,
            backend: "windows-sapi".to_string(),
            binary_path: None,
            detail: "Síntese nativa do Windows pronta (SAPI 5).".to_string(),
        };
    }
    #[allow(unreachable_code)]
    TtsStatusDto {
        available: false,
        backend: "none".to_string(),
        binary_path: None,
        detail: "Nenhum sintetizador de voz local disponível neste ambiente.".to_string(),
    }
}

pub async fn list_voices(resource_dir: Option<&Path>) -> Vec<TtsVoiceDto> {
    if let Some((bin, data, lib)) = find_espeak_ng(resource_dir) {
        let mut cmd = tokio::process::Command::new(&bin);
        cmd.arg("--voices=pt");
        if let Some(ref d) = data {
            if let Some(parent) = d.parent() {
                cmd.current_dir(parent);
                cmd.env("ESPEAK_DATA_PATH", "espeak-ng-data");
            } else {
                cmd.env("ESPEAK_DATA_PATH", d);
            }
        }
        if let Some(ref l) = lib {
            let prev = std::env::var("LD_LIBRARY_PATH").unwrap_or_default();
            let next = if prev.is_empty() {
                l.to_string_lossy().to_string()
            } else {
                format!("{}:{prev}", l.to_string_lossy())
            };
            cmd.env("LD_LIBRARY_PATH", next);
        }
        if let Ok(out) = cmd.output().await {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout);
                let mut voices = Vec::new();
                for line in text.lines().skip(1) {
                    let cols: Vec<&str> = line.split_whitespace().collect();
                    if cols.len() >= 4 {
                        voices.push(TtsVoiceDto {
                            id: cols[1].to_string(),
                            name: cols[3].replace('_', " "),
                            lang: cols[1].to_string(),
                        });
                    }
                }
                if !voices.is_empty() {
                    return voices;
                }
            }
        }
        return vec![
            TtsVoiceDto { id: "pt-br".into(), name: "Português (Brasil)".into(), lang: "pt-BR".into() },
            TtsVoiceDto { id: "pt".into(), name: "Português (Portugal)".into(), lang: "pt-PT".into() },
            TtsVoiceDto { id: "en-us".into(), name: "English (US)".into(), lang: "en-US".into() },
            TtsVoiceDto { id: "es".into(), name: "Español".into(), lang: "es".into() },
        ];
    }
    #[cfg(target_os = "windows")]
    {
        return vec![
            TtsVoiceDto { id: "pt-BR".into(), name: "Voz do sistema (Português BR)".into(), lang: "pt-BR".into() },
            TtsVoiceDto { id: "en-US".into(), name: "System Voice (English US)".into(), lang: "en-US".into() },
        ];
    }
    #[allow(unreachable_code)]
    Vec::new()
}

pub async fn synthesize_wav(
    resource_dir: Option<&Path>,
    text: &str,
    lang: &str,
    rate: f32,
    voice: Option<&str>,
) -> Result<TtsAudioDto, String> {
    let clean = text.trim();
    if clean.is_empty() {
        return Err("Texto vazio para síntese de voz.".into());
    }
    let clipped: String = clean.chars().take(4000).collect();
    let clamped_rate = rate.clamp(0.6, 2.2);
    let wpm = (165.0 * clamped_rate).round().clamp(80.0, 420.0) as u32;
    let voice_id = sanitize_voice_id(voice, lang);

    if let Some((bin, data, lib)) = find_espeak_ng(resource_dir) {
        let mut cmd = tokio::process::Command::new(&bin);
        cmd.args(["--stdout", "--stdin", "-v", &voice_id, "-s", &wpm.to_string()]);
        if let Some(ref d) = data {
            if let Some(parent) = d.parent() {
                cmd.current_dir(parent);
                cmd.env("ESPEAK_DATA_PATH", "espeak-ng-data");
            } else {
                cmd.env("ESPEAK_DATA_PATH", d);
            }
        }
        if let Some(ref l) = lib {
            let prev = std::env::var("LD_LIBRARY_PATH").unwrap_or_default();
            let next = if prev.is_empty() {
                l.to_string_lossy().to_string()
            } else {
                format!("{}:{prev}", l.to_string_lossy())
            };
            cmd.env("LD_LIBRARY_PATH", next);
        }
        cmd.stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::piped());
        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Falha ao iniciar espeak-ng: {e}"))?;
        if let Some(mut stdin) = child.stdin.take() {
            stdin
                .write_all(clipped.as_bytes())
                .await
                .map_err(|e| format!("Falha enviando texto ao espeak-ng: {e}"))?;
            let _ = stdin.shutdown().await;
        }
        let out = tokio::time::timeout(std::time::Duration::from_secs(20), child.wait_with_output())
            .await
            .map_err(|_| "Tempo esgotado na síntese de voz.".to_string())?
            .map_err(|e| format!("Erro aguardando espeak-ng: {e}"))?;
        if !out.status.success() || out.stdout.len() <= 44 || &out.stdout[..4] != b"RIFF" {
            let err_s = String::from_utf8_lossy(&out.stderr);
            return Err(format!(
                "Síntese espeak-ng falhou (code={:?}, bytes={}): {}",
                out.status.code(),
                out.stdout.len(),
                err_s.trim()
            ));
        }
        let byte_len = out.stdout.len();
        return Ok(TtsAudioDto {
            mime: "audio/wav".to_string(),
            wav_base64: base64::engine::general_purpose::STANDARD.encode(&out.stdout),
            byte_len,
            backend: if data.is_some() { "espeak-ng-bundled" } else { "espeak-ng" }.to_string(),
            voice: voice_id,
        });
    }

    #[cfg(target_os = "windows")]
    {
        return synthesize_windows_sapi(&clipped, lang, clamped_rate).await;
    }

    #[allow(unreachable_code)]
    Err("Nenhum backend TTS local disponível no sistema.".into())
}

#[cfg(target_os = "windows")]
async fn synthesize_windows_sapi(text: &str, lang: &str, rate: f32) -> Result<TtsAudioDto, String> {
    let tmp_dir = std::env::temp_dir();
    let stamp = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let txt_path = tmp_dir.join(format!("nox_tts_{stamp}.txt"));
    let wav_path = tmp_dir.join(format!("nox_tts_{stamp}.wav"));
    std::fs::write(&txt_path, text.as_bytes())
        .map_err(|e| format!("Falha preparando texto TTS: {e}"))?;
    let sapi_rate = ((rate - 1.0) * 8.0).round().clamp(-10.0, 10.0) as i32;
    let ps = format!(
        "Add-Type -AssemblyName System.Speech; \
         $s = New-Object System.Speech.Synthesis.SpeechSynthesizer; \
         $s.Rate = {sapi_rate}; \
         try {{ $s.SelectVoiceByHints([System.Speech.Synthesis.VoiceGender]::NotSet, [System.Speech.Synthesis.VoiceAge]::NotSet, 0, (New-Object System.Globalization.CultureInfo('{lang}'))) }} catch {{}}; \
         $s.SetOutputToWaveFile('{wav}'); \
         $t = [System.IO.File]::ReadAllText('{txt}', [System.Text.Encoding]::UTF8); \
         $s.Speak($t); \
         $s.Dispose()",
        wav = wav_path.to_string_lossy().replace('\'', "''"),
        txt = txt_path.to_string_lossy().replace('\'', "''"),
        lang = lang.replace('\'', ""),
    );
    let mut cmd = tokio::process::Command::new("powershell");
    cmd.args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", &ps]);
    let res = tokio::time::timeout(std::time::Duration::from_secs(25), cmd.output()).await;
    let _ = std::fs::remove_file(&txt_path);
    let out = match res {
        Ok(Ok(o)) => o,
        Ok(Err(e)) => {
            let _ = std::fs::remove_file(&wav_path);
            return Err(format!("Falha iniciando SAPI Windows: {e}"));
        }
        Err(_) => {
            let _ = std::fs::remove_file(&wav_path);
            return Err("Tempo esgotado no SAPI Windows.".into());
        }
    };
    let wav = std::fs::read(&wav_path).unwrap_or_default();
    let _ = std::fs::remove_file(&wav_path);
    if !out.status.success() || wav.len() <= 44 || &wav[..4] != b"RIFF" {
        return Err(format!(
            "SAPI Windows falhou (bytes={}): {}",
            wav.len(),
            String::from_utf8_lossy(&out.stderr).trim()
        ));
    }
    let byte_len = wav.len();
    Ok(TtsAudioDto {
        mime: "audio/wav".to_string(),
        wav_base64: base64::engine::general_purpose::STANDARD.encode(&wav),
        byte_len,
        backend: "windows-sapi".to_string(),
        voice: lang.to_string(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn voice_and_lang_sanitization_blocks_injection() {
        assert_eq!(normalize_lang_for_espeak("pt-BR"), "pt-br");
        assert_eq!(normalize_lang_for_espeak("en_US"), "en-us");
        assert_eq!(sanitize_voice_id(Some("pt-br+f3"), "pt-BR"), "pt-br+f3");
        assert_eq!(sanitize_voice_id(Some("bad;rm -rf /"), "pt-BR"), "pt-br");
    }
}
