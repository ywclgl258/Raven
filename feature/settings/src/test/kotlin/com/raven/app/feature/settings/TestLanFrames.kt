package com.raven.app.feature.settings

import com.raven.app.feature.settings.lansync.LanBinding
import com.raven.app.feature.settings.lansync.LanPeer

internal inline fun <T> withLanTestPeers(block: (LanPeer, LanPeer) -> T): T =
    LanBinding.bind(0, loopback = true, capacity = 1, timeoutMs = 5_000L).use { listener ->
        LanPeer.connect("127.0.0.1", listener.localPort, loopback = true).use { client ->
            requireNotNull(listener.accept()).use { server ->
                client.authenticated(5_000)
                server.authenticated(5_000)
                block(client, server)
            }
        }
    }
