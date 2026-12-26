package com.raven.app.testing;

import org.robolectric.config.AndroidConfigurer;
import org.robolectric.internal.bytecode.InstrumentationConfiguration;
import org.robolectric.internal.bytecode.Interceptors;
import org.robolectric.internal.bytecode.ShadowProviders;

/**
 * Keeps JNI-bearing Rust bridge classes on the parent/system ClassLoader across Robolectric
 * sandboxes so {@code System.loadLibrary("raven_parsers")} binds once per test JVM instead of
 * failing with "already loaded in another classloader".
 */
public class RavenRustAndroidConfigurer extends AndroidConfigurer {
    public RavenRustAndroidConfigurer(ShadowProviders shadowProviders) {
        super(shadowProviders);
    }

    @Override
    public void configure(InstrumentationConfiguration.Builder builder, Interceptors interceptors) {
        super.configure(builder, interceptors);
        builder.doNotAcquireClass("com.raven.app.core.common.RustParsers");
        builder.doNotAcquireClass("com.raven.app.core.common.RustParsers$Packet");
        builder.doNotAcquireClass("com.raven.app.core.common.RustParsers$Frame");
        builder.doNotAcquireClass("com.raven.app.core.common.RustParsers$ContractFrame");
        builder.doNotAcquireClass("com.raven.app.core.common.RustParsers$PacketTooLarge");
        builder.doNotAcquireClass("com.raven.app.core.common.NativeHttpBridge");
        builder.doNotAcquireClass("com.raven.app.core.common.ResponseStreams");
        builder.doNotAcquireClass("com.raven.app.core.network.NativePublicHttp");
        builder.doNotAcquireClass("com.raven.app.core.network.NativePublicRead");
        builder.doNotAcquireClass("com.raven.app.core.network.NativeSiteExchange");
        builder.doNotAcquireClass("com.raven.app.core.database.NativeWriter");
        builder.doNotAcquireClass("com.raven.app.core.media.NativeMediaCommands");
        builder.doNotAcquireClass("com.raven.app.core.media.cast.NativeLanHttp");
        builder.doNotAcquireClass("com.raven.app.core.media.reader.NativeImageStructure");
    }
}
