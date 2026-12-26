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
    val menu = channels.encodeToByteArray()
    val source = output.resolve("SiteModule.java")
    source.writeText(
        """
        package com.raven.app.tools.sitecanary;
        public final class SiteModule {
            public static String channels() throws java.io.IOException {
                return new String(unpack(${menu.size}, ${compressedChunks(menu)}), java.nio.charset.StandardCharsets.UTF_8);
            }
            public static byte[] bytes() throws java.io.IOException {
                return unpack(${bytes.size}, ${compressedChunks(bytes)});
            }
            private static byte[] unpack(int size, String... chunks) throws java.io.IOException {
                java.util.List<java.io.InputStream> parts = new java.util.ArrayList<>(chunks.length);
                for (String chunk : chunks) {
                    parts.add(new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(chunk)));
                }
                byte[] result = new byte[size];
                java.io.InputStream compressed = new java.io.SequenceInputStream(java.util.Collections.enumeration(parts));
                try (java.io.DataInputStream input = new java.io.DataInputStream(
                    new java.util.zip.GZIPInputStream(compressed, 8192))) {
                    input.readFully(result);
                    if (input.read() != -1) throw new java.io.IOException("Trailing module data");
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

// Each chunk ends on a Base64 quartet so the worker can decode it without joining a megabyte string.
private fun compressedChunks(bytes: ByteArray): String {
    val buffer = ByteArrayOutputStream()
    GZIPOutputStream(buffer).use { it.write(bytes) }
    val encoded = Base64.getEncoder().encodeToString(buffer.toByteArray())
    return encoded.chunked(48000).joinToString(",\n") { "\"$it\"" }
}
