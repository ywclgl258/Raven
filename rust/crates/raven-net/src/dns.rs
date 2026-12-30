use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::{Arc, RwLock};

use reqwest::dns::{Addrs, Name, Resolve, Resolving};

use crate::client::{is_proxy_domain, DynamicProxyConfig};

/// Restrict untrusted media destinations to public unicast. Apply the IPv4
/// policy to mapped addresses and the well-known NAT64 prefix as well.
pub fn is_public_media_ip(ip: IpAddr) -> bool {
    match ip.to_canonical() {
        IpAddr::V4(v4) => {
            !v4.is_private()
                && !v4.is_loopback()
                && !v4.is_link_local()
                && !v4.is_documentation()
                && !matches!(
                    v4.octets(),
                    [0 | 224..=255, ..]
                        | [100, 64..=127, ..]
                        | [192, 0, 0, _]
                        | [192, 88, 99, _]
                        | [198, 18..=19, ..]
                )
        }
        IpAddr::V6(v6) => match v6.segments() {
            [0x64, 0xff9b, 0, 0, 0, 0, high, low] => {
                is_public_media_ip(Ipv4Addr::from((u32::from(high) << 16) | u32::from(low)).into())
            }
            // Exclude protocol assignments (including Teredo), documentation and 6to4.
            [0x2001, 0..=0x01ff | 0x0db8, ..] | [0x2002, ..] | [0x3fff, 0..=0x0fff, ..] => false,
            [0x2000..=0x3fff, ..] => true,
            _ => false,
        },
    }
}

/// DNS resolver that stably places IPv4 (`SocketAddr::V4`) results ahead of IPv6
/// (`SocketAddr::V6`), matching v1 `Ipv4FirstDns`.
///
/// Prevents dual-stack sites with unreachable AAAA records from exhausting connect timeouts
/// before attempting IPv4, while falling back cleanly on IPv6-only networks.
#[derive(Debug, Default, Clone, Copy)]
pub struct Ipv4FirstResolver;

impl Resolve for Ipv4FirstResolver {
    fn resolve(&self, name: Name) -> Resolving {
        let host = name.as_str().to_owned();
        Box::pin(async move {
            let iter = tokio::net::lookup_host((host.as_str(), 0)).await?;
            let ordered = sort_ipv4_first(iter.collect());
            let addrs: Addrs = Box::new(ordered.into_iter());
            Ok(addrs)
        })
    }
}

/// Filter the actual addresses handed to the connector. A separate preliminary
/// lookup would allow a subsequent lookup to return a different destination.
pub(crate) struct MediaResolver(pub Arc<RwLock<Option<DynamicProxyConfig>>>);

impl Resolve for MediaResolver {
    fn resolve(&self, name: Name) -> Resolving {
        let is_proxy = is_proxy_domain(&self.0, name.as_str());
        let lookup = Ipv4FirstResolver.resolve(name);
        if is_proxy {
            // An explicit system proxy can run on a local host and is
            // responsible for resolving the upstream destination itself.
            return lookup;
        }
        Box::pin(async move {
            let mut public = lookup
                .await?
                .filter(|addr| is_public_media_ip(addr.ip()))
                .peekable();
            if public.peek().is_none() {
                return Err(std::io::Error::new(
                    std::io::ErrorKind::PermissionDenied,
                    "Media host has no public address",
                )
                .into());
            }
            Ok(Box::new(public) as Addrs)
        })
    }
}

/// Stably orders all `SocketAddr::V4` entries ahead of `SocketAddr::V6`, preserving original
/// relative order within each address family.
pub fn sort_ipv4_first(mut addrs: Vec<SocketAddr>) -> Vec<SocketAddr> {
    if addrs.len() >= 2 {
        addrs.sort_by_key(|addr| if addr.is_ipv4() { 0u8 } else { 1u8 });
    }
    addrs
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

    #[test]
    fn media_rejects_local_special_and_translated_non_public_destinations() {
        for raw in [
            "0.1.2.3",
            "10.1.2.3",
            "100.64.0.1",
            "100.127.255.255",
            "127.0.0.1",
            "169.254.169.254",
            "172.16.1.2",
            "192.0.0.1",
            "192.0.2.3",
            "192.88.99.1",
            "192.168.1.2",
            "198.18.0.1",
            "198.19.255.255",
            "198.51.100.1",
            "203.0.113.1",
            "224.1.2.3",
            "240.1.2.3",
            "255.255.255.255",
            "::",
            "::1",
            "::ffff:127.0.0.1",
            "64:ff9b::192.168.0.1",
            "64:ff9b:1::1",
            "100::1",
            "2001::1",
            "2001:db8::1",
            "2002::1",
            "3fff:fff::1",
            "fc00::1",
            "fe80::1",
            "ff02::1",
        ] {
            assert!(!is_public_media_ip(raw.parse().expect("address")), "{raw}");
        }
        for raw in [
            "8.8.8.8",
            "100.63.255.255",
            "100.128.0.1",
            "172.32.0.1",
            "198.20.0.1",
            "::ffff:8.8.8.8",
            "64:ff9b::8.8.8.8",
            "2001:4860:4860::8888",
        ] {
            assert!(is_public_media_ip(raw.parse().expect("address")), "{raw}");
        }
    }

    fn v4(a: u8, b: u8, c: u8, d: u8, port: u16) -> SocketAddr {
        SocketAddr::new(IpAddr::V4(Ipv4Addr::new(a, b, c, d)), port)
    }

    fn v6(last: u16, port: u16) -> SocketAddr {
        SocketAddr::new(
            IpAddr::V6(Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, last)),
            port,
        )
    }

    #[test]
    fn sort_ipv4_first_is_stable_for_mixed_families() {
        let input = vec![
            v6(1, 443),
            v4(10, 0, 0, 2, 443),
            v6(2, 443),
            v4(10, 0, 0, 1, 443),
            v6(3, 80),
            v4(192, 168, 1, 1, 80),
        ];
        let expected = vec![
            v4(10, 0, 0, 2, 443),
            v4(10, 0, 0, 1, 443),
            v4(192, 168, 1, 1, 80),
            v6(1, 443),
            v6(2, 443),
            v6(3, 80),
        ];
        assert_eq!(sort_ipv4_first(input), expected);
    }

    #[test]
    fn sort_ipv4_first_handles_empty_single_and_single_family() {
        assert!(sort_ipv4_first(vec![]).is_empty());
        assert_eq!(sort_ipv4_first(vec![v6(1, 443)]), vec![v6(1, 443)]);
        let only_v6 = vec![v6(3, 443), v6(1, 443), v6(2, 443)];
        assert_eq!(sort_ipv4_first(only_v6.clone()), only_v6);
    }
}
