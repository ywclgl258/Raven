package com.raven.app.core.designsystem.motion

/** The swept roof, quill and nest shapes used by Raven's primary destinations. */
internal object RavenTopNavigationGlyphs {
    val HomeOutline = home("home_outline", filled = false)
    val HomeActive = home("home_active", filled = true)
    val ExploreOutline = compass("explore_outline", filled = false)
    val ExploreActive = compass("explore_active", filled = true)
    val SearchOutline = search("search_outline", lensRadius = 6.15f, filled = false)
    val SearchActive = search("search_active", lensRadius = 6.65f, filled = true)
    val LibraryOutline = nest("library_outline", lowerArcY = 20f, filled = false)
    val LibraryActive = nest("library_active", lowerArcY = 20.5f, filled = true)
    val ProfileOutline = profile("profile_outline", filled = false)
    val ProfileActive = profile("profile_active", filled = true)

    private fun home(id: String, filled: Boolean): RavenMorphGlyph = RavenMorphGlyph(
        id = id,
        strokes = listOf(
            MorphStroke.build(closed = true, fill = filled) {
                moveTo(3f, 10.6f)
                quadTo(7.5f, 9.5f, 12f, 4f)
                quadTo(16.5f, 9.5f, 21f, 10.6f)
                quadTo(19.5f, 11.5f, 18.5f, 11.5f)
                lineTo(18.5f, 18.7f)
                quadTo(18.5f, 20f, 17.2f, 20f)
                lineTo(14.2f, 20f)
                lineTo(14.2f, 16.4f)
                quadTo(14.2f, 14.2f, 12f, 14.2f)
                quadTo(9.8f, 14.2f, 9.8f, 16.4f)
                lineTo(9.8f, 20f)
                lineTo(6.8f, 20f)
                quadTo(5.5f, 20f, 5.5f, 18.7f)
                lineTo(5.5f, 11.5f)
                quadTo(4.5f, 11.5f, 3f, 10.6f)
                close()
            },
        ),
    )

    private fun compass(id: String, filled: Boolean): RavenMorphGlyph = RavenMorphGlyph(
        id = id,
        strokes = listOf(
            MorphStroke.circle(12f, 12f, 8.6f, fill = false),
            MorphStroke.build(closed = true, fill = filled) {
                moveTo(16.2f, 7.8f)
                quadTo(15.4f, 11.6f, 13.7f, 13.7f)
                quadTo(11.6f, 15.4f, 7.8f, 16.2f)
                lineTo(10.3f, 10.3f)
                close()
            },
        ),
    )

    private fun search(id: String, lensRadius: Float, filled: Boolean): RavenMorphGlyph = RavenMorphGlyph(
        id = id,
        strokes = listOf(
            MorphStroke.circle(10.5f, 10.5f, lensRadius, fill = filled),
            MorphStroke.build(closed = false, fill = false) {
                moveTo(15.4f, 15.4f)
                quadTo(18.6f, 17.6f, 20.5f, 20.6f)
            },
        ),
    )

    private fun nest(id: String, lowerArcY: Float, filled: Boolean): RavenMorphGlyph = RavenMorphGlyph(
        id = id,
        strokes = listOf(
            MorphStroke.build(closed = false, fill = false) {
                moveTo(3f, 12.7f)
                cubicTo(3f, 17f, 6.8f, lowerArcY, 12f, lowerArcY)
                cubicTo(17.2f, lowerArcY, 21f, 17f, 21f, 12.7f)
            },
            MorphStroke.build(closed = false, fill = false) {
                moveTo(5.8f, 11.8f)
                quadTo(6.5f, 16.7f, 12f, 16.7f)
                quadTo(17.5f, 16.7f, 18.2f, 11.8f)
            },
            MorphStroke.build(closed = true, fill = filled) {
                moveTo(10.5f, 4f)
                lineTo(16.2f, 7.4f)
                lineTo(10.5f, 10.8f)
                close()
            },
        ),
    )

    private fun profile(id: String, filled: Boolean): RavenMorphGlyph = RavenMorphGlyph(
        id = id,
        strokes = listOf(
            MorphStroke.circle(12f, 7.8f, 3.6f, fill = filled),
            MorphStroke.build(closed = true, fill = filled) {
                moveTo(5f, 19.1f)
                cubicTo(5f, 15.5f, 8.3f, 13.7f, 12f, 13.7f)
                quadTo(15.5f, 13.7f, 17.3f, 15.5f)
                quadTo(14.2f, 16.7f, 11.8f, 20f)
                lineTo(5.9f, 20f)
                quadTo(5f, 20f, 5f, 19.1f)
                close()
            },
            MorphStroke.build(closed = true, fill = filled) {
                moveTo(15.5f, 20f)
                quadTo(17.1f, 17.9f, 18.8f, 17.2f)
                quadTo(19.5f, 18.1f, 19.5f, 19.2f)
                quadTo(19.5f, 20f, 18.7f, 20f)
                close()
            },
        ),
    )
}
