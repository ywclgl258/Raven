package com.raven.app.sites.gallery

internal object GallerySrcset {
    internal data class Candidate(val url: String, val descriptor: String = "")

    fun candidates(srcset: String): Sequence<Candidate> = sequence {
        var index = 0
        while (index < srcset.length) {
            while (index < srcset.length && (srcset[index].isWhitespace() || srcset[index] == ',')) index++
            val urlStart = index
            // Commas inside the URL token belong to the URL, including query values and data URLs.
            while (index < srcset.length && !srcset[index].isWhitespace()) index++
            if (index == urlStart) break
            val token = srcset.substring(urlStart, index)
            if (token.endsWith(',')) {
                yield(Candidate(token.trimEnd(',')))
                continue
            }

            val descriptorStart = index
            while (index < srcset.length && srcset[index] != ',') index++
            val descriptor = srcset.substring(descriptorStart, index).trim()
            yield(Candidate(token, descriptor))
        }
    }
}
