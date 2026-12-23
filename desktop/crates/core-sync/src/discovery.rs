use crate::protocol::{DiscoveryPeer, MDNS_SERVICE_TYPE, PROTOCOL_VERSION};
use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use std::collections::HashMap;
use std::net::IpAddr;
use std::time::Duration;

/// Returns candidate LAN IPv4 addresses while filtering out loopback, Docker bridges,
/// and common VPN tunnels so manual IP:port fallback shows real LAN interfaces first.
pub fn list_lan_ipv4_candidates() -> Vec<String> {
    let mut out = Vec::new();
    // Connect a UDP socket (sends zero packets) to learn the OS default LAN route IP.
    if let Ok(sock) = std::net::UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("192.0.2.1:80").is_ok() {
            if let Ok(addr) = sock.local_addr() {
                let ip = addr.ip();
                if is_usable_lan_ip(&ip) {
                    out.push(ip.to_string());
                }
            }
        }
    }
    out
}

pub fn is_usable_lan_ip(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => {
            if v4.is_loopback() || v4.is_unspecified() || v4.is_multicast() || v4.is_link_local() {
                return false;
            }
            let o = v4.octets();
            // Exclude common Docker bridge 172.17.0.0/16 and CGNAT/Tailscale 100.64.0.0/10
            if o[0] == 172 && o[1] == 17 {
                return false;
            }
            if o[0] == 100 && (64..=127).contains(&o[1]) {
                return false;
            }
            true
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

/// Performs a bounded mDNS browse for `_projectnox._tcp.local.` peers.
pub fn discover_lan_peers(timeout: Duration) -> Result<Vec<DiscoveryPeer>, String> {
    let daemon = ServiceDaemon::new().map_err(|e| format!("mDNS daemon error: {e}"))?;
    let rx = daemon
        .browse(MDNS_SERVICE_TYPE)
        .map_err(|e| format!("mDNS browse error: {e}"))?;
    let deadline = std::time::Instant::now() + timeout;
    let mut found: HashMap<String, DiscoveryPeer> = HashMap::new();

    while std::time::Instant::now() < deadline {
        let rem = deadline.saturating_duration_since(std::time::Instant::now());
        match rx.recv_timeout(rem.min(Duration::from_millis(200))) {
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
                found.insert(
                    device_id.clone(),
                    DiscoveryPeer {
                        device_id,
                        display_name,
                        platform,
                        protocol_version,
                        host,
                        port: info.get_port(),
                        capabilities: caps,
                        fingerprint_short: fp,
                    },
                );
            }
            Ok(_) => {}
            Err(_) => break,
        }
    }
    let _ = daemon.shutdown();
    Ok(found.into_values().collect())
}
