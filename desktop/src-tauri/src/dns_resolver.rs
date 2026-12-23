use reqwest::dns::{Addrs, Name, Resolve, Resolving};
use serde::Deserialize;
use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

const CACHE_TTL: Duration = Duration::from_secs(300);

struct CacheEntry {
    ips: Vec<IpAddr>,
    expires_at: Instant,
}

static DNS_CACHE: OnceLock<Mutex<HashMap<String, CacheEntry>>> = OnceLock::new();
static DOH_CLIENT: OnceLock<reqwest::Client> = OnceLock::new();

fn cache() -> &'static Mutex<HashMap<String, CacheEntry>> {
    DNS_CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn doh_client() -> &'static reqwest::Client {
    DOH_CLIENT.get_or_init(|| {
        reqwest::Client::builder()
            .timeout(Duration::from_secs(5))
            .connect_timeout(Duration::from_secs(3))
            .user_agent("ProjectNoxDesktop/0.4.1")
            .build()
            .expect("failed to build DoH client")
    })
}

fn sort_ipv4_first(mut ips: Vec<IpAddr>) -> Vec<IpAddr> {
    ips.sort_by_key(|ip| match ip {
        IpAddr::V4(_) => 0,
        IpAddr::V6(_) => 1,
    });
    ips.dedup();
    ips
}

#[derive(Deserialize)]
struct DohResponse {
    #[serde(rename = "Answer", default)]
    answer: Vec<DohAnswer>,
}

#[derive(Deserialize)]
struct DohAnswer {
    #[serde(rename = "type")]
    rtype: u16,
    data: String,
}

async fn resolve_via_doh(host: &str) -> Result<Vec<IpAddr>, String> {
    // Strict TLS over direct well-known DoH endpoints (never modifies host /etc/resolv.conf).
    let endpoints = [
        format!("https://1.1.1.1/dns-query?name={host}&type=A"),
        format!("https://9.9.9.9/dns-query?name={host}&type=A"),
    ];
    let mut last_err = String::from("DoH não retornou registros A válidos");
    for url in endpoints {
        match doh_client()
            .get(&url)
            .header("Accept", "application/dns-json")
            .send()
            .await
        {
            Ok(resp) if resp.status().is_success() => {
                if let Ok(parsed) = resp.json::<DohResponse>().await {
                    let ips: Vec<IpAddr> = parsed
                        .answer
                        .into_iter()
                        .filter(|a| a.rtype == 1)
                        .filter_map(|a| a.data.parse::<IpAddr>().ok())
                        .collect();
                    if !ips.is_empty() {
                        return Ok(sort_ipv4_first(ips));
                    }
                }
            }
            Ok(resp) => last_err = format!("DoH HTTP {}", resp.status().as_u16()),
            Err(e) => last_err = format!("DoH erro: {e}"),
        }
    }
    Err(last_err)
}

/// Resolve host preferring IPv4 via system DNS, falling back transparently to strict-TLS DoH
/// (1.1.1.1 / 9.9.9.9) if system resolver fails (e.g. broken ISP/stub resolver).
pub async fn resolve_host_ips(host: &str) -> Result<(Vec<IpAddr>, bool), String> {
    let key = host.trim().to_ascii_lowercase();
    if let Ok(ip) = key.parse::<IpAddr>() {
        return Ok((vec![ip], false));
    }
    if let Ok(guard) = cache().lock() {
        if let Some(entry) = guard.get(&key) {
            if Instant::now() < entry.expires_at && !entry.ips.is_empty() {
                return Ok((entry.ips.clone(), false));
            }
        }
    }

    // 1. System DNS (IPv4 sorted first)
    if let Ok(iter) = tokio::net::lookup_host((key.as_str(), 443)).await {
        let ips = sort_ipv4_first(iter.map(|s| s.ip()).collect());
        if !ips.is_empty() {
            if let Ok(mut guard) = cache().lock() {
                guard.insert(
                    key.clone(),
                    CacheEntry {
                        ips: ips.clone(),
                        expires_at: Instant::now() + CACHE_TTL,
                    },
                );
            }
            return Ok((ips, false));
        }
    }

    // 2. Fallback: DoH over strict TLS (1.1.1.1 / 9.9.9.9)
    let doh_ips = resolve_via_doh(&key).await?;
    if let Ok(mut guard) = cache().lock() {
        guard.insert(
            key,
            CacheEntry {
                ips: doh_ips.clone(),
                expires_at: Instant::now() + CACHE_TTL,
            },
        );
    }
    Ok((doh_ips, true))
}

#[derive(Debug, Default, Clone)]
pub struct NoxDnsResolver;

impl Resolve for NoxDnsResolver {
    fn resolve(&self, name: Name) -> Resolving {
        let host = name.as_str().to_string();
        Box::pin(async move {
            let (ips, _) = resolve_host_ips(&host)
                .await
                .map_err(|e| -> Box<dyn std::error::Error + Send + Sync> {
                    Box::new(std::io::Error::new(std::io::ErrorKind::Other, format!("DNS falhou para {host}: {e}")))
                })?;
            let addrs: Vec<SocketAddr> = ips.into_iter().map(|ip| SocketAddr::new(ip, 0)).collect();
            let iter: Addrs = Box::new(addrs.into_iter());
            Ok(iter)
        })
    }
}
