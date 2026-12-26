//! Renderer discovery. The packet sender, description host and control host
//! must all be the same literal RFC1918 address. Never resolve a device name.
use crate::{lan_http, network::https::runtime, put_int, put_text, wire::Reader};
use quick_xml::{escape::resolve_xml_entity, events::Event};
use reqwest::Url;
use std::{
    net::{IpAddr, Ipv4Addr},
    time::Duration,
};
use tokio::{
    net::UdpSocket,
    time::{timeout_at, Instant},
};

const PROBE: &str = concat!(
    "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n",
    "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"
);

fn private(host: &str) -> Option<Ipv4Addr> {
    host.parse::<Ipv4Addr>().ok().filter(Ipv4Addr::is_private)
}

fn device_url(raw: &str) -> Option<(Url, Ipv4Addr)> {
    if raw.len() > 8192
        || raw.contains(['\\', '#'])
        || raw.chars().any(|c| c.is_control() || c.is_whitespace())
    {
        return None;
    }
    let authority = raw.split_once("://")?.1.split(['/', '?']).next()?;
    let IpAddr::V4(host) = lan_http::socket::renderer(authority)?.ip() else {
        return None;
    };
    let url = Url::parse(raw).ok()?;
    (matches!(url.scheme(), "http" | "https") && url.host_str()? == host.to_string())
        .then_some((url, host))
}

fn location(packet: &str, sender: Option<Ipv4Addr>) -> Option<&str> {
    if packet.len() > 8192 {
        return None;
    }
    let mut lines = packet.lines();
    let mut status = lines.next()?.split_ascii_whitespace();
    if !matches!(status.next()?, "HTTP/1.0" | "HTTP/1.1") || status.next()? != "200" {
        return None;
    }
    let mut urls = lines.take_while(|s| !s.is_empty()).filter_map(|line| {
        let (key, value) = line.split_once(':')?;
        key.eq_ignore_ascii_case("location").then(|| value.trim())
    });
    let raw = urls.next()?;
    let (_, host) = device_url(raw)?;
    (urls.next().is_none() && sender.is_none_or(|ip| ip == host)).then_some(raw)
}

async fn discover(bind: Ipv4Addr, prefix: u32, ms: u64) -> std::io::Result<Vec<String>> {
    let socket = UdpSocket::bind((bind, 0)).await?;
    socket.set_multicast_ttl_v4(1)?;
    socket
        .send_to(PROBE.as_bytes(), (Ipv4Addr::new(239, 255, 255, 250), 1900))
        .await?;
    let until = Instant::now() + Duration::from_millis(ms);
    let mut buf = [0; 8193];
    let mut found = Vec::new();
    while found.len() < 32 && Instant::now() < until {
        let Ok(received) = timeout_at(until, socket.recv_from(&mut buf)).await else {
            break;
        };
        let (size, addr) = received?;
        let IpAddr::V4(ip) = addr.ip() else { continue };
        if (u32::from(ip) ^ u32::from(bind)).leading_zeros() < prefix {
            continue;
        }
        let Ok(raw) = std::str::from_utf8(&buf[..size]) else {
            continue;
        };
        if let Some(url) = location(raw, Some(ip)) {
            if !found.iter().any(|entry| entry == url) {
                found.push(url.to_owned())
            }
        }
    }
    Ok(found)
}

fn description(xml: &str, base: &str) -> Option<Vec<u8>> {
    let (url, host) = device_url(base)?;
    if xml.len() > lan_http::BODY {
        return None;
    }
    let mut reader = quick_xml::Reader::from_str(xml);
    reader.config_mut().expand_empty_elements = true;
    let (mut name, mut udn, mut service, mut control) =
        (String::new(), String::new(), String::new(), String::new());
    let mut selected = None;
    let mut depth = 0usize;
    let mut service_depth = None;
    let mut field = None;
    let mut started = false;
    loop {
        match reader.read_event().ok()? {
            Event::Start(node) => {
                let local = node.local_name();
                let tag = local.as_ref();
                if depth == 0 {
                    if started || tag != "root" {
                        return None;
                    }
                    started = true;
                }
                depth += 1;
                if depth > 64 || field.is_some() {
                    return None;
                }
                match tag {
                    "service" => {
                        if service_depth.replace(depth).is_some() {
                            return None;
                        }
                        service.clear();
                        control.clear();
                    }
                    "friendlyName" if name.is_empty() => field = Some(0),
                    "UDN" if udn.is_empty() => field = Some(1),
                    "serviceType" if service_depth == Some(depth - 1) => field = Some(2),
                    "controlURL" if service_depth == Some(depth - 1) => field = Some(3),
                    _ => {}
                }
            }
            Event::End(_) => {
                field = None;
                if service_depth == Some(depth) {
                    service_depth = None;
                    if selected.is_none()
                        && service
                            .trim()
                            .strip_prefix("urn:schemas-upnp-org:service:AVTransport:")
                            .is_some_and(|v| v.parse::<u32>().is_ok_and(|n| n > 0))
                    {
                        let target = control.trim();
                        if target.is_empty()
                            || target.contains('\\')
                            || target.chars().any(char::is_control)
                        {
                            return None;
                        }
                        let resolved = url.join(target).ok()?;
                        let (_, peer) = device_url(resolved.as_str())?;
                        if peer != host {
                            return None;
                        }
                        selected = Some(resolved);
                    }
                }
                depth = depth.checked_sub(1)?;
            }
            Event::DocType(_) => return None,
            Event::Eof if depth == 0 => break,
            Event::Eof => return None,
            other => {
                let mut buf = [0; 4];
                let text: &str = match &other {
                    Event::Text(t) => t,
                    Event::CData(t) => t,
                    Event::GeneralRef(r) => match r.resolve_char_ref().ok()? {
                        Some(c) => c.encode_utf8(&mut buf),
                        None => resolve_xml_entity(r)?,
                    },
                    _ => continue,
                };
                if depth == 0 && !text.trim().is_empty() {
                    return None;
                }
                let dest = match field {
                    Some(0) => &mut name,
                    Some(1) => &mut udn,
                    Some(2) => &mut service,
                    Some(3) => &mut control,
                    _ => continue,
                };
                if dest.len() + text.len() > 8192 {
                    return None;
                }
                dest.push_str(text);
            }
        }
    }
    let target = selected?;
    let host = host.to_string();
    let mut out = Vec::new();
    put_text(
        &mut out,
        if udn.trim().is_empty() {
            target.as_str()
        } else {
            udn.trim()
        },
    );
    put_text(
        &mut out,
        if name.trim().is_empty() {
            &host
        } else {
            name.trim()
        },
    );
    put_text(&mut out, target.as_str());
    put_text(&mut out, &host);
    Some(out)
}

pub(super) fn run(kind: i32, mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match kind {
        827 => {
            let bind = private(r.text()?)?;
            let prefix = u32::try_from(r.int()?)
                .ok()
                .filter(|p| (1..=32).contains(p))?;
            let ms = r.int()?.clamp(500, 5000);
            r.finish()?;
            let urls = runtime()
                .ok()?
                .block_on(discover(bind, prefix, ms as u64))
                .ok()?;
            put_int(&mut out, urls.len() as i32);
            for url in urls {
                put_text(&mut out, &url)
            }
            return Some(out);
        }
        828 if r.int()? == 1 => put_text(&mut out, PROBE),
        829 => {
            let raw = r.text()?;
            let sender = match r.text()? {
                "" => None,
                ip => Some(private(ip)?),
            };
            put_text(&mut out, location(raw, sender)?);
        }
        830 => out = description(r.text()?, r.text()?)?,
        831 => {
            let allowed = match r.int()? {
                0 => private(r.text()?).is_some(),
                1 => device_url(r.text()?).is_some(),
                _ => return None,
            };
            put_int(&mut out, i32::from(allowed));
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}
