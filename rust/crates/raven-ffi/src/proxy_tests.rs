use super::*;

#[test]
fn playback_observes_proxy_changes_and_bypass_without_restart(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    let engine = RavenCoreEngine::open(":memory:".into())?;
    let runtime = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()?;
    runtime.block_on(async {
        let origin = TcpListener::bind("127.0.0.1:0").await?;
        let proxy = TcpListener::bind("127.0.0.1:0").await?;
        let address = format!("http://{}", proxy.local_addr()?);
        engine.start_media_proxy().await?;
        for (index, (route, bypass)) in [
            (Some(address.clone()), vec![]),
            (Some(address), vec!["127.0.0.1".into()]),
            (None, vec![]),
        ].into_iter().enumerate() {
            engine.set_system_proxy(route, bypass)?;
            let url = engine.register_proxy_stream(FfiProxyStreamRegistration {
                site_id: None,
                stream_id: format!("track-{index}"),
                target_url: format!("http://{}/sample.wav", origin.local_addr()?),
                headers_json: "{}".into(),
                content_type: Some("audio/wav".into()),
                incognito: true,
                stream_cache_enabled: false,
                seek_cache_enabled: false,
                allow_upstream: true,
            }).await?;
            let serve = async {
                let (mut socket, via_proxy) = tokio::select! {
                    req = origin.accept() => (req?.0, false),
                    req = proxy.accept() => (req?.0, true),
                };
                let mut head = vec![];
                while !head.ends_with(b"\r\n\r\n") {
                    head.push(socket.read_u8().await?);
                    assert!(head.len() < 16384);
                }
                assert!(!String::from_utf8_lossy(&head).contains("token="));
                socket.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: 4\r\nConnection: close\r\n\r\nRIFF").await?;
                Ok::<_,std::io::Error>(via_proxy)
            };
            let client = engine.http_pool.client(raven_net::ClientProfile::Lan);
            let (response, proxied) = tokio::time::timeout(std::time::Duration::from_secs(5), async {
                tokio::join!(client.get(url).send(), serve)
            }).await?;
            assert_eq!(proxied?, index == 0, "unexpected route for stream {index}");
            assert_eq!(&response?.bytes().await?[..], b"RIFF");
        }
        engine.stop_media_proxy().await?;
        Ok::<(),Box<dyn std::error::Error>>(())
    })
}

#[test]
fn proxy_unwraps_hls_only_for_sites_declaring_the_transport(
) -> Result<(), Box<dyn std::error::Error>> {
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    let engine = RavenCoreEngine::open(":memory:".into())?;
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../../shared/core-bridge/build/generated/wasm-plugins/v2-plugins");
    for site in ["rouvideo", "hanime1"] {
        engine
            .plugin_host
            .load_component(&std::fs::read(dir.join(format!("{site}.wasm")))?)?;
    }
    tokio::runtime::Builder::new_current_thread().enable_all().build()?.block_on(async {
        let origin = TcpListener::bind("127.0.0.1:0").await?;
        engine.start_media_proxy().await?;
        let request = |site: &str| -> Result<_,std::io::Error> { Ok(FfiProxyStreamRegistration {
            site_id: Some(site.to_owned()),
            stream_id: site.to_owned(),
            target_url: format!("http://{}/list", origin.local_addr()?),
            headers_json: "{}".into(),
            content_type: Some("application/vnd.apple.mpegurl".into()),
            incognito: true,
            stream_cache_enabled: false,
            seek_cache_enabled: false,
            allow_upstream: true,
        }) };
        for site in ["rouvideo", "hanime1"] {
            let url = engine.register_proxy_stream(request(site)?).await?;
            let serve = async {
                let (mut socket, _) = origin.accept().await?;
                let mut head = vec![];
                while !head.ends_with(b"\r\n\r\n") {
                    head.push(socket.read_u8().await?);
                    assert!(head.len() < 16384);
                }
                let data = b"\x89PNG\r\n\x1a\n\0\0\0\0IEND\0\0\0\0#EXTM3U\n#EXTINF:4,\npart.ts?sign=abc\n#EXT-X-ENDLIST\n";
                socket.write_all(format!("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",data.len()).as_bytes()).await?;
                socket.write_all(data).await
            };
            let client = engine.http_pool.client(raven_net::ClientProfile::Lan);
            let (result, served) = tokio::time::timeout(std::time::Duration::from_secs(5), async {
                tokio::join!(client.get(url).send(), serve)
            }).await?;
            served?;
            let response = result?;
            if site == "rouvideo" {
                assert!(response.status().is_success());
                let body = response.text().await?;
                assert!(body.starts_with("#EXTM3U") && body.contains("/hls/") && !body.contains("sign=abc"));
            } else {
                assert!(!response.status().is_success());
            }
        }
        engine.set_site_hidden("rouvideo".into(), true)?;
        assert!(engine.register_proxy_stream(request("rouvideo")?).await.is_err());
        engine.stop_media_proxy().await?;
        Ok::<(), Box<dyn std::error::Error>>(())
    })
}
