package com.raven.app.tools.sitecanary

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.GZIPOutputStream
import javax.tools.ToolProvider

/** Keep a standard DEX and bind the parser bytes to the same two signatures as the worker.
 * DEX strings are chunked below javac's constant pool limit. */
internal fun buildSiteModuleClass(module: File, output: File, channels: String): File {
    require(module.length() in 8L..(6L shl 20))
    val bytes = module.readBytes()
    require(bytes.take(8) == listOf<Byte>(0, 97, 115, 109, 1, 0, 0, 0))
    val buffer = ByteArrayOutputStream()
    GZIPOutputStream(buffer).use { it.write(bytes) }
    val encoded = Base64.getEncoder().encodeToString(buffer.toByteArray())
    val chunks = encoded.chunked(48000).joinToString(",\n") { "\"$it\"" }
    val menu = Base64.getEncoder().encodeToString(channels.encodeToByteArray()).chunked(48000)
        .joinToString(",\n") { "\"$it\"" }
    val source = output.resolve("SiteModule.java")
    source.writeText(
        """
        package com.raven.app.tools.sitecanary;
        public final class SiteModule {
            public static String channels() {
                String[] parts = { $menu };
                return new String(java.util.Base64.getDecoder().decode(String.join("", parts)),
                    java.nio.charset.StandardCharsets.UTF_8);
            }
            public static byte[] bytes() throws java.io.IOException {
                String[] chunks = { $chunks };
                byte[] compressed = java.util.Base64.getDecoder().decode(String.join("", chunks));
                byte[] result = new byte[${bytes.size}];
                try (java.io.DataInputStream input = new java.io.DataInputStream(
                    new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(compressed)))) {
                    input.readFully(result);
                    if (input.read() != -1) throw new java.io.IOException("Trailing parser data");
                }
                return result;
            }
        }
        """.trimIndent(),
    )
    val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler()) { "Packaging requires JDK 17" }
    check(compiler.run(null, null, null, "--release", "8", "-g:none", source.path) == 0)
    return output.resolve("SiteModule.class")
}
