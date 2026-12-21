package bench

import dalvik.system.DexClassLoader
import dalvik.system.PathClassLoader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

// Use the boot parent to exclude the copies of site and host classes in the benchmark JAR.
fun main(args: Array<String>) {
    val root = args.single()
    val host = PathClassLoader("$root/host.apk", root, ClassLoader.getSystemClassLoader().parent)
    val base = DexClassLoader("$root/base.dex", root, null, host)
    val bridge = host.loadClass("com.raven.app.core.common.RustParsers")
    check(bridge.getMethod("load").invoke(bridge.getField("INSTANCE").get(null)) == true)
    checkLanHttp(host)
    checkRegistry(host, base)

    fun plugin(name: String) = base.loadClass("com.raven.app.sites.$name").also {
        check(it.classLoader === base)
    }

    fun checkDirectory(type: Class<*>, method: String, key: String, body: String) {
        val target = type.getField("INSTANCE").get(null)
        val call = type.methods.single { it.name.substringBefore('$') == method }
        val result = call.invoke(target, key, body) as List<*>
        check(result.size == 1 && result.single()?.javaClass?.classLoader === host)
    }

    checkDirectory(plugin("audio.Asmr100DirectoryParsers"), "rustAuthors", "vas", """[{"name":"A","count":1}]""")
    checkDirectory(plugin("novel.LinovelibParsers"), "rustCatalog", "42", """
        <div id="volume-list"><div class="volume"><ul class="chapter-list">
        <li><a href="/novel/42/3.html">Chapter 3</a></li></ul></div></div>
    """.trimIndent())
    val search = plugin("comic.HitomiSearchKt").methods.single { it.name == "rustWordPage" }
    val bytes = ByteBuffer.allocate(12).putInt(2).putInt(1).putInt(3).array()
    val page = checkNotNull(search.invoke(null, bytes, 0, false))
    check(page.javaClass.getMethod("getIds").invoke(page) == listOf(3, 1))
    val protocol = plugin("comic.HitomiProtocol")
    val ids = protocol.getMethod("sortedNozomiIds", ByteArray::class.java)
        .invoke(protocol.getField("INSTANCE").get(null), bytes) as IntArray
    check(ids.toList() == listOf(1, 2, 3))
    val video = plugin("video.R34vParser")
    val recognizes = video.getMethod("recognizesPage", String::class.java)
    val parser = video.getField("INSTANCE").get(null)
    check(recognizes.invoke(parser, "list_channels_") == true)
    check(recognizes.invoke(parser, "CF-MITIGATED list_channels_") == false)
    val gallery = plugin("gallery.GalleryUrlUtils")
    val best = gallery.getMethod("pickBestSrcsetUrl", String::class.java, String::class.java)
    check(best.invoke(gallery.getField("INSTANCE").get(null), "a 1x, b 1900w", "https://example.org/") ==
        "https://example.org/b")
    println("host-ok")
}

private fun checkLanHttp(host: ClassLoader) {
    val method = host.loadClass("com.raven.app.core.media.cast.NativeLanHttp").getDeclaredMethod(
        "exchangeV1", InputStream::class.java, OutputStream::class.java, ByteArray::class.java,
        ByteArray::class.java, Runnable::class.java,
    ).also { it.isAccessible = true }
    val packet = ByteArrayOutputStream()
    DataOutputStream(packet).use { out ->
        listOf("GET", "/device.xml", "192.168.1.2").forEach {
            out.writeInt(it.length)
            out.writeBytes(it)
        }
        out.writeInt(0)
    }
    val reply = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n"
    val sent = ByteArrayOutputStream()
    val bytes = method.invoke(null, reply.byteInputStream(), sent, packet.toByteArray(), null, Runnable {}) as ByteArray
    check(ByteBuffer.wrap(bytes).int == 200 && bytes.decodeToString(4) == "abc")
    check(sent.toString("US-ASCII").startsWith("GET /device.xml HTTP/1.1\r\nHost: 192.168.1.2\r\n"))
}

private fun checkRegistry(host: ClassLoader, base: ClassLoader) {
    fun spi(name: String) = host.loadClass("com.raven.app.core.sitespi.$name")
    val adapter = spi("HttpClientAdapter")
    val http = Proxy.newProxyInstance(host, arrayOf(adapter)) { _, method, _ ->
        error("Unexpected HTTP adapter call ${method.name}")
    }
    val sessions = spi("InMemorySiteSessionStore").getDeclaredConstructor().newInstance()
    val create = base.loadClass("com.raven.app.tools.sitecanary.SiteBase")
        .getMethod("create", adapter, spi("SiteSessionStore"))
    val plugins = create.invoke(null, http, sessions) as List<*>
    val type = spi("SiteRegistry")
    val registry = type.getConstructor(Collection::class.java).newInstance(emptyList<Any>())
    type.getMethod("installBase", List::class.java).invoke(registry, plugins)
    val active = type.getMethod("allPlugins").invoke(registry) as List<*>
    check(active.size == 39)
    val find = type.getMethod("findForHost", String::class.java)
    check(find.invoke(registry, "cospie.xyz") == null)
    val plugin = spi("SitePlugin")
    val sections = spi("SiteChannelsKt").getMethod("featuredSections", plugin)
    val descriptors = active.map { plugin.getMethod("getDescriptor").invoke(it) }
    val descriptor = descriptors.first().javaClass
    val matches = descriptor.getMethod("matchesHost", String::class.java)
    for ((index, site) in active.withIndex()) {
        val hosts = descriptor.getMethod("getAllHosts").invoke(descriptors[index]) as List<*>
        for (name in hosts) {
            val expected = descriptors.indexOfFirst { matches.invoke(it, name) == true }
            check(find.invoke(registry, name) === active[expected])
        }
        check((sections.invoke(null, site) as List<*>).size <= 5)
    }
}
