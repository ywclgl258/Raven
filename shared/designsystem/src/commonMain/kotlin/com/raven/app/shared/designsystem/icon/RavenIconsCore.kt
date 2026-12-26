package com.raven.app.shared.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

/** Core navigation and general action vector icons (`24f x 24f` stroke geometry). */
internal object RavenIconsCore {
    val Home: ImageVector by lazy {
        ravenIcon("Home") {
            strokePath {
                moveTo(3.5f, 10.5f)
                lineTo(12f, 3.8f)
                lineTo(20.5f, 10.5f)
                moveTo(5.8f, 9.8f)
                lineTo(5.8f, 19.2f)
                arcTo(1.2f, 1.2f, 0f, false, false, 7f, 20.4f)
                lineTo(17f, 20.4f)
                arcTo(1.2f, 1.2f, 0f, false, false, 18.2f, 19.2f)
                lineTo(18.2f, 9.8f)
                moveTo(9.8f, 20.4f)
                lineTo(9.8f, 14.2f)
                lineTo(14.2f, 14.2f)
                lineTo(14.2f, 20.4f)
            }
        }
    }

    val Search: ImageVector by lazy {
        ravenIcon("Search") {
            strokePath {
                circle(10.8f, 10.8f, 6.2f)
                line(15.4f, 15.4f, 20.2f, 20.2f)
            }
        }
    }

    val Library: ImageVector by lazy {
        ravenIcon("Library") {
            strokePath {
                roundRect(4f, 4.5f, 8.2f, 19.5f, 1.1f)
                roundRect(10f, 4.5f, 14.2f, 19.5f, 1.1f)
                moveTo(15.8f, 6.2f)
                lineTo(19.6f, 5.2f)
                lineTo(21f, 18.6f)
                lineTo(17.2f, 19.6f)
                close()
            }
        }
    }

    val Downloads: ImageVector by lazy {
        ravenIcon("Downloads") {
            strokePath {
                line(12f, 4f, 12f, 14.8f)
                moveTo(7.8f, 11f)
                lineTo(12f, 15.2f)
                lineTo(16.2f, 11f)
                moveTo(4.5f, 16.8f)
                lineTo(4.5f, 18.6f)
                arcTo(1.6f, 1.6f, 0f, false, false, 6.1f, 20.2f)
                lineTo(17.9f, 20.2f)
                arcTo(1.6f, 1.6f, 0f, false, false, 19.5f, 18.6f)
                lineTo(19.5f, 16.8f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        ravenIcon("Settings") {
            strokePath {
                circle(12f, 12f, 3.1f)
                circle(12f, 12f, 7.2f)
                line(12f, 2.8f, 12f, 4.8f)
                line(12f, 19.2f, 12f, 21.2f)
                line(2.8f, 12f, 4.8f, 12f)
                line(19.2f, 12f, 21.2f, 12f)
            }
        }
    }

    val Back: ImageVector by lazy {
        ravenIcon("Back", autoMirror = true) {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(10.5f, 5.5f)
                lineTo(4.5f, 12f)
                lineTo(10.5f, 18.5f)
                line(5f, 12f, 20f, 12f)
            }
        }
    }

    val Close: ImageVector by lazy {
        ravenIcon("Close") {
            strokePath(RAVEN_STROKE_BOLD) {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
        }
    }

    val ChevronLeft: ImageVector by lazy {
        ravenIcon("ChevronLeft", autoMirror = true) {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(15f, 5.5f)
                lineTo(8.5f, 12f)
                lineTo(15f, 18.5f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        ravenIcon("ChevronRight", autoMirror = true) {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(9f, 5.5f)
                lineTo(15.5f, 12f)
                lineTo(9f, 18.5f)
            }
        }
    }

    val ChevronDown: ImageVector by lazy {
        ravenIcon("ChevronDown") {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(5.5f, 9f)
                lineTo(12f, 15.5f)
                lineTo(18.5f, 9f)
            }
        }
    }

    val MoreVert: ImageVector by lazy {
        ravenIcon("MoreVert") {
            opticalDot(12f, 5.5f, 1.5f)
            opticalDot(12f, 12f, 1.5f)
            opticalDot(12f, 18.5f, 1.5f)
        }
    }

    val Menu: ImageVector by lazy {
        ravenIcon("Menu") {
            strokePath(RAVEN_STROKE_BOLD) {
                line(4f, 6.5f, 20f, 6.5f)
                line(4f, 12f, 20f, 12f)
                line(4f, 17.5f, 20f, 17.5f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        ravenIcon("Refresh") {
            strokePath {
                moveTo(19.5f, 12f)
                arcTo(7.5f, 7.5f, 0f, true, true, 16.8f, 6.2f)
                moveTo(14.5f, 3.8f)
                lineTo(17.5f, 6.4f)
                lineTo(14.2f, 8.8f)
            }
        }
    }

    val Add: ImageVector by lazy {
        ravenIcon("Add") {
            strokePath(RAVEN_STROKE_BOLD) {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
        }
    }

    val Delete: ImageVector by lazy {
        ravenIcon("Delete") {
            strokePath {
                line(4.5f, 7f, 19.5f, 7f)
                moveTo(9f, 7f)
                lineTo(9.8f, 4.4f)
                lineTo(14.2f, 4.4f)
                lineTo(15f, 7f)
                moveTo(6.5f, 7f)
                lineTo(7.4f, 19.2f)
                arcTo(1.2f, 1.2f, 0f, false, false, 8.6f, 20.3f)
                lineTo(15.4f, 20.3f)
                arcTo(1.2f, 1.2f, 0f, false, false, 16.6f, 19.2f)
                lineTo(17.5f, 7f)
                line(10.3f, 10.6f, 10.3f, 16.5f)
                line(13.7f, 10.6f, 13.7f, 16.5f)
            }
        }
    }

    val Check: ImageVector by lazy {
        ravenIcon("Check") {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(4.8f, 12.6f)
                lineTo(9.6f, 17.4f)
                lineTo(19.2f, 6.8f)
            }
        }
    }

    val Warning: ImageVector by lazy {
        ravenIcon("Warning") {
            strokePath {
                moveTo(12f, 3.8f)
                lineTo(20.6f, 19.2f)
                lineTo(3.4f, 19.2f)
                close()
                line(12f, 9.6f, 12f, 14.1f)
            }
            opticalDot(12f, 16.8f, 0.95f)
        }
    }

    val Filter: ImageVector by lazy {
        ravenIcon("Filter") {
            strokePath {
                moveTo(4f, 5.5f)
                lineTo(20f, 5.5f)
                lineTo(13.8f, 12.6f)
                lineTo(13.8f, 18.8f)
                lineTo(10.2f, 16.8f)
                lineTo(10.2f, 12.6f)
                close()
            }
        }
    }

    val Sort: ImageVector by lazy {
        ravenIcon("Sort") {
            strokePath {
                line(4f, 7f, 16f, 7f)
                line(4f, 12f, 13f, 12f)
                line(4f, 17f, 9.5f, 17f)
                line(17.5f, 7f, 17.5f, 18f)
                moveTo(14.8f, 15.2f)
                lineTo(17.5f, 18f)
                lineTo(20.2f, 15.2f)
            }
        }
    }

    val Share: ImageVector by lazy {
        ravenIcon("Share") {
            strokePath {
                circle(17.5f, 5.8f, 2.3f)
                circle(6.5f, 12f, 2.3f)
                circle(17.5f, 18.2f, 2.3f)
                line(8.6f, 10.8f, 15.4f, 7f)
                line(8.6f, 13.2f, 15.4f, 17f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        ravenIcon("Edit") {
            strokePath {
                moveTo(4.5f, 19.5f)
                lineTo(8.5f, 18.8f)
                lineTo(18.8f, 8.5f)
                lineTo(15.5f, 5.2f)
                lineTo(5.2f, 15.5f)
                close()
                line(13.4f, 7.3f, 16.7f, 10.6f)
            }
        }
    }

    val Info: ImageVector by lazy {
        ravenIcon("Info") {
            strokePath {
                circle(12f, 12f, 8.4f)
                line(12f, 10.6f, 12f, 16.2f)
            }
            opticalDot(12f, 7.8f, 1.0f)
        }
    }
}
