package com.raven.app.core.media.reader

import java.io.File
import java.util.zip.ZipFile

/** Only the eight FP32 tensors of the two digest-pinned checkpoints are read. Never load data.pkl. */
internal fun installQuickSrNet(checkpoint: File, directory: File, entry: UpscaleModelEntry) {
    val scale = entry.scale
    require(scale == 2 || scale == 4)
    require(entry.inputName == "x0" && entry.outputName == "output" && entry.prePad == 4 && !entry.internalCrop)
    val layers = listOf(3, 32, 32, 32, 3 * scale * scale).zipWithNext()
    val graph = buildString {
        appendLine("7767517")
        appendLine("6 6")
        appendLine("Input in 0 1 ${entry.inputName}")
        layers.forEachIndexed { i, (inputs, outputs) ->
            append("Convolution c$i 1 1 x$i x${i + 1} 0=$outputs 1=3 4=1 5=1 ")
            appendLine("6=${inputs * outputs * 9} 9=3 -23310=2,0.0,1.0")
        }
        appendLine("PixelShuffle up 1 1 x4 ${entry.outputName} 0=$scale 1=0")
    }
    File(directory, entry.paramName).writeText(graph)
    ZipFile(checkpoint).use { zip ->
        File(directory, entry.binName).outputStream().buffered().use { output ->
            layers.forEachIndexed { i, (inputs, outputs) ->
                output.write(ByteArray(4)) // ncnn FP32 tag
                output.write(zip.tensor(i * 2, inputs * outputs * 9))
                output.write(zip.tensor(i * 2 + 1, outputs))
            }
        }
    }
}

private fun ZipFile.tensor(index: Int, floats: Int): ByteArray {
    val entry = checkNotNull(getEntry("archive/data/$index")) { "Missing tensor $index" }
    check(entry.size == floats * 4L) { "Unexpected tensor size at $index" }
    return getInputStream(entry).use { it.readBytes() }.also { check(it.size == floats * 4) }
}
