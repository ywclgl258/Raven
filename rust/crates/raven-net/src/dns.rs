use std::net::SocketAddr;

use reqwest::dns::{Addrs, Name, Resolve, Resolving};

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

    fn v4(a: u8, b: u8, c: u8, d: u8, port: u16) -> SocketAddr {
        SocketAddr::new(IpAddr::V4(Ipv4Addr::new(a, b, c, d)), port)
    }

    fn v6(last: u16, port: u16) -> SocketAddr {
        SocketAddr::new(IpAddr::V6(Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, last)), port)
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
