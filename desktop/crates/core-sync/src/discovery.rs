use crate::protocol::{DiscoveryPeer, MDNS_SERVICE_TYPE, PROTOCOL_VERSION};
use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, UdpSocket};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread::JoinHandle;
use std::time::Duration;

pub const UDP_DISCOVERY_PORT: u16 = 49211;
const UDP_PROBE_MAGIC: &[u8] = b"NOX_DISCOVER_V1";

fn ipv4_priority_tier(v4: Ipv4Addr) -> Option<u8> {
    if v4.is_loopback() || v4.is_unspecified() || v4.is_multicast() || v4.is_link_local() || v4.is_broadcast() {
        return None;
    }
    let o = v4.octets();
    // Exclude Docker bridge from tier 0 (keep as last-resort fallback tier 2).
    if o[0] == 172 && o[1] == 17 {
        return Some(2);
    }
    // Tailscale / CGNAT (100.64.0.0/10) usable as tier 1 fallback when no RFC1918 LAN IP exists.
    if o[0] == 100 && (64..=127).contains(&o[1]) {
        return Some(1);
    }
    if o[0] == 192 && o[1] == 168 {
        return Some(0);
    }
    if o[0] == 10 || (o[0] == 172 && (16..=31).contains(&o[1])) {
        return Some(0);
    }
    Some(1)
}

#[cfg(unix)]
fn enumerate_system_ipv4() -> Vec<Ipv4Addr> {
    let mut addrs = Vec::new();
    unsafe {
        let mut ifap: *mut libc::ifaddrs = std::ptr::null_mut();
        if libc::getifaddrs(&mut ifap) != 0 {
            return addrs;
        }
        let mut cur = ifap;
        while !cur.is_null() {
            let ifa = &*cur;
            let is_up = (ifa.ifa_flags as i32 & libc::IFF_UP) != 0;
            let is_lo = (ifa.ifa_flags as i32 & libc::IFF_LOOPBACK) != 0;
            if is_up && !is_lo && !ifa.ifa_addr.is_null() && (*ifa.ifa_addr).sa_family as i32 == libc::AF_INET {
                let sin = &*(ifa.ifa_addr as *const libc::sockaddr_in);
                let ip = Ipv4Addr::from(u32::from_be(sin.sin_addr.s_addr));
                if !addrs.contains(&ip) {
                    addrs.push(ip);
                }
            }
            cur = ifa.ifa_next;
        }
        libc::freeifaddrs(ifap);
    }
    addrs
}

#[cfg(not(unix))]
fn enumerate_system_ipv4() -> Vec<Ipv4Addr> {
    let mut addrs = Vec::new();
    for target in ["192.0.2.1:80", "192.168.1.1:80", "10.255.255.1:80", "172.16.0.1:80"] {
        if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
            if sock.connect(target).is_ok() {
                if let Ok(addr) = sock.local_addr() {
                    if let IpAddr::V4(v4) = addr.ip() {
                        if !addrs.contains(&v4) {
                            addrs.push(v4);
                        }
                    }
                }
            }
        }
    }
    addrs
}

/// Returns candidate LAN IPv4 addresses sorted with RFC1918 LAN interfaces first,
/// VPN/Tailscale/public IPv4 next, and Docker bridges last — never loopback.
pub fn list_lan_ipv4_candidates() -> Vec<String> {
    let mut ranked: Vec<(u8, Ipv4Addr)> = Vec::new();
    for target in ["192.0.2.1:80", "192.168.1.1:80"] {
        if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
            if sock.connect(target).is_ok() {
                if let Ok(addr) = sock.local_addr() {
                    if let IpAddr::V4(v4) = addr.ip() {
                        if let Some(tier) = ipv4_priority_tier(v4) {
                            if !ranked.iter().any(|(_, e)| *e == v4) {
                                ranked.push((tier, v4));
                            }
                        }
                    }
                }
            }
        }
    }
    for v4 in enumerate_system_ipv4() {
        if let Some(tier) = ipv4_priority_tier(v4) {
            if !ranked.iter().any(|(_, e)| *e == v4) {
                ranked.push((tier, v4));
            }
        }
    }
    ranked.sort_by_key(|(tier, ip)| (*tier, ip.octets()));
    ranked.into_iter().map(|(_, ip)| ip.to_string()).collect()
}

pub fn is_usable_lan_ip(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            if o[0] == 100 && (64..=127).contains(&o[1]) {
                return false;
            }
            matches!(ipv4_priority_tier(*v4), Some(0 | 1))
        }
        IpAddr::V6(v6) => !v6.is_loopback() && !v6.is_unspecified() && !v6.is_multicast(),
    }
}

pub struct MdnsAdvertiser {
    daemon: ServiceDaemon,
    fullname: String,
}

impl MdnsAdvertiser {
    /// Advertises this Nox Sync peer on the LAN with non-sensitive metadata ONLY.
    pub fn start(peer: &DiscoveryPeer) -> Result<Self, String> {
        let daemon = ServiceDaemon::new().map_err(|e| format!("mDNS daemon error: {e}"))?;
        let mut props = HashMap::new();
        props.insert("id".to_string(), peer.device_id.clone());
        props.insert("name".to_string(), peer.display_name.clone());
        props.insert("plat".to_string(), peer.platform.clone());
        props.insert("ver".to_string(), peer.protocol_version.to_string());
        props.insert("fp".to_string(), peer.fingerprint_short.clone());
        props.insert("caps".to_string(), peer.capabilities.join(","));

        let instance = format!("Nox-{}", &peer.device_id.chars().take(8).collect::<String>());
        let host_name = format!("{}.local.", instance.to_lowercase());
        let service_info = ServiceInfo::new(
            MDNS_SERVICE_TYPE,
            &instance,
            &host_name,
            &peer.host,
            peer.port,
            props,
        )
        .map_err(|e| format!("mDNS service info error: {e}"))?;
        let fullname = service_info.get_fullname().to_string();
        daemon
            .register(service_info)
            .map_err(|e| format!("mDNS register error: {e}"))?;
        Ok(Self { daemon, fullname })
    }

    pub fn stop(self) {
        let _ = self.daemon.unregister(&self.fullname);
        let _ = self.daemon.shutdown();
    }
}

/// Lightweight UDP broadcast responder used as automatic fallback on networks where mDNS multicast is blocked.
pub struct UdpBeaconResponder {
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl UdpBeaconResponder {
    pub fn start(peer: &DiscoveryPeer) -> Result<Self, String> {
        let sock = UdpSocket::bind(("0.0.0.0", UDP_DISCOVERY_PORT))
            .map_err(|e| format!("UDP beacon bind error: {e}"))?;
        let _ = sock.set_read_timeout(Some(Duration::from_millis(250)));
        let _ = sock.set_broadcast(true);
        let payload = serde_json::to_vec(peer).map_err(|e| e.to_string())?;
        let stop = Arc::new(AtomicBool::new(false));
        let stop_c = stop.clone();
        let handle = std::thread::Builder::new()
            .name("nox-sync-udp-beacon".into())
            .spawn(move || {
                let mut buf = [0u8; 256];
                while !stop_c.load(Ordering::Relaxed) {
                    if let Ok((n, src)) = sock.recv_from(&mut buf) {
                        if &buf[..n] == UDP_PROBE_MAGIC {
                            let _ = sock.send_to(&payload, src);
                        }
                    }
                }
            })
            .map_err(|e| e.to_string())?;
        Ok(Self {
            stop,
            handle: Some(handle),
        })
    }

    pub fn stop(mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

fn discover_udp_peers(timeout: Duration) -> Vec<DiscoveryPeer> {
    let mut found: HashMap<String, DiscoveryPeer> = HashMap::new();
    let Ok(sock) = UdpSocket::bind("0.0.0.0:0") else {
        return Vec::new();
    };
    let _ = sock.set_broadcast(true);
    let _ = sock.set_read_timeout(Some(Duration::from_millis(120)));

    let mut targets = vec![format!("255.255.255.255:{UDP_DISCOVERY_PORT}")];
    for ip_s in list_lan_ipv4_candidates() {
        if let Ok(v4) = ip_s.parse::<Ipv4Addr>() {
            let o = v4.octets();
            targets.push(format!("{}.{}.{}.255:{UDP_DISCOVERY_PORT}", o[0], o[1], o[2]));
        }
    }
    for t in targets {
        let _ = sock.send_to(UDP_PROBE_MAGIC, &t);
    }

    let deadline = std::time::Instant::now() + timeout;
    let mut buf = [0u8; 2048];
    while std::time::Instant::now() < deadline {
        match sock.recv_from(&mut buf) {
            Ok((n, src)) => {
                if let Ok(mut peer) = serde_json::from_slice::<DiscoveryPeer>(&buf[..n]) {
                    if peer.device_id.is_empty() {
                        continue;
                    }
                    if peer.host.is_empty() || peer.host == "127.0.0.1" {
                        peer.host = src.ip().to_string();
                    }
                    found.insert(peer.device_id.clone(), peer);
                }
            }
            Err(e) if matches!(e.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::TimedOut) => continue,
            Err(_) => break,
        }
    }
    found.into_values().collect()
}

/// Performs a bounded parallel mDNS + UDP broadcast LAN discovery for `_projectnox._tcp.local.` peers.
pub fn discover_lan_peers(timeout: Duration) -> Result<Vec<DiscoveryPeer>, String> {
    let mut found: HashMap<String, DiscoveryPeer> = HashMap::new();
    let budget = timeout.max(Duration::from_millis(300));

    let (mdns_peers, udp_peers) = std::thread::scope(|s| {
        let h_udp = s.spawn(|| discover_udp_peers(budget));
        let h_mdns = s.spawn(|| {
            let mut local: Vec<DiscoveryPeer> = Vec::new();
            if let Ok(daemon) = ServiceDaemon::new() {
                if let Ok(rx) = daemon.browse(MDNS_SERVICE_TYPE) {
                    let deadline = std::time::Instant::now() + budget;
                    while std::time::Instant::now() < deadline {
                        let rem = deadline.saturating_duration_since(std::time::Instant::now());
                        match rx.recv_timeout(rem.min(Duration::from_millis(150))) {
                            Ok(ServiceEvent::ServiceResolved(info)) => {
                                let props = info.get_properties();
                                let device_id = props.get_property_val_str("id").unwrap_or("").to_string();
                                if device_id.is_empty() {
                                    continue;
                                }
                                let display_name = props
                                    .get_property_val_str("name")
                                    .unwrap_or("Project Nox")
                                    .to_string();
                                let platform = props
                                    .get_property_val_str("plat")
                                    .unwrap_or("unknown")
                                    .to_string();
                                let protocol_version = props
                                    .get_property_val_str("ver")
                                    .and_then(|s| s.parse::<u16>().ok())
                                    .unwrap_or(PROTOCOL_VERSION);
                                let fp = props.get_property_val_str("fp").unwrap_or("").to_string();
                                let caps = props
                                    .get_property_val_str("caps")
                                    .map(|s| s.split(',').filter(|x| !x.is_empty()).map(|x| x.to_string()).collect())
                                    .unwrap_or_default();
                                let host = info
                                    .get_addresses()
                                    .iter()
                                    .find(|ip| is_usable_lan_ip(ip))
                                    .or_else(|| info.get_addresses().iter().next())
                                    .map(|ip| ip.to_string())
                                    .unwrap_or_default();
                                if host.is_empty() {
                                    continue;
                                }
                                local.push(DiscoveryPeer {
                                    device_id,
                                    display_name,
                                    platform,
                                    protocol_version,
                                    host,
                                    port: info.get_port(),
                                    capabilities: caps,
                                    fingerprint_short: fp,
                                });
                            }
                            Ok(_) => {}
                            Err(_) => break,
                        }
                    }
                }
                let _ = daemon.shutdown();
            }
            local
        });
        (
            h_mdns.join().unwrap_or_default(),
            h_udp.join().unwrap_or_default(),
        )
    });

    for peer in mdns_peers {
        found.insert(peer.device_id.clone(), peer);
    }
    for peer in udp_peers {
        found.entry(peer.device_id.clone()).or_insert(peer);
    }
    Ok(found.into_values().collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn list_lan_ipv4_candidates_never_includes_loopback() {
        for ip in list_lan_ipv4_candidates() {
            assert_ne!(ip, "127.0.0.1");
            assert!(!ip.starts_with("127."));
        }
    }

    #[test]
    fn lan_ip_tier_prefers_rfc1918_over_vpn_and_docker() {
        assert_eq!(ipv4_priority_tier("127.0.0.1".parse().unwrap()), None);
        assert_eq!(ipv4_priority_tier("169.254.1.2".parse().unwrap()), None);
        assert_eq!(ipv4_priority_tier("192.168.18.10".parse().unwrap()), Some(0));
        assert_eq!(ipv4_priority_tier("10.0.0.5".parse().unwrap()), Some(0));
        assert_eq!(ipv4_priority_tier("100.64.0.1".parse().unwrap()), Some(1));
        assert_eq!(ipv4_priority_tier("172.17.0.1".parse().unwrap()), Some(2));
    }

    #[test]
    fn udp_beacon_json_contains_no_secrets() {
        let p = DiscoveryPeer {
            device_id: "desk_test".into(),
            display_name: "Project Nox".into(),
            platform: "linux".into(),
            protocol_version: PROTOCOL_VERSION,
            host: "192.168.18.10".into(),
            port: 49210,
            capabilities: vec!["delta".into()],
            fingerprint_short: "ABCD".into(),
        };
        let js = serde_json::to_string(&p).unwrap().to_lowercase();
        assert!(!js.contains("token"));
        assert!(!js.contains("secret"));
        assert!(!js.contains("password"));
    }
}
