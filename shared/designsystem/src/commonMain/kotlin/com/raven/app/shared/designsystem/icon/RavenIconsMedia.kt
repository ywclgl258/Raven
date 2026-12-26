package com.raven.app.shared.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector

/** Media playback, content kind, reader, and privacy/security vector icons (`24f x 24f`). */
internal object RavenIconsMedia {
    val Play: ImageVector by lazy {
        ravenIcon("Play") {
            fillPath {
                moveTo(7.5f, 5.2f)
                lineTo(19.2f, 12f)
                lineTo(7.5f, 18.8f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        ravenIcon("Pause") {
            fillPath {
                roundRect(6.2f, 5f, 10.4f, 19f, 1.2f)
                roundRect(13.6f, 5f, 17.8f, 19f, 1.2f)
            }
        }
    }

    val Fullscreen: ImageVector by lazy {
        ravenIcon("Fullscreen") {
            strokePath {
                moveTo(4.5f, 9f); lineTo(4.5f, 4.5f); lineTo(9f, 4.5f)
                moveTo(15f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 9f)
                moveTo(19.5f, 15f); lineTo(19.5f, 19.5f); lineTo(15f, 19.5f)
                moveTo(9f, 19.5f); lineTo(4.5f, 19.5f); lineTo(4.5f, 15f)
            }
        }
    }

    val FullscreenExit: ImageVector by lazy {
        ravenIcon("FullscreenExit") {
            strokePath {
                moveTo(9f, 4.5f); lineTo(9f, 9f); lineTo(4.5f, 9f)
                moveTo(19.5f, 9f); lineTo(15f, 9f); lineTo(15f, 4.5f)
                moveTo(15f, 19.5f); lineTo(15f, 15f); lineTo(19.5f, 15f)
                moveTo(4.5f, 15f); lineTo(9f, 15f); lineTo(9f, 19.5f)
            }
        }
    }

    val VolumeUp: ImageVector by lazy {
        ravenIcon("VolumeUp") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13.2f, 5.5f)
                lineTo(13.2f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
                moveTo(16.2f, 9.2f); arcTo(3.6f, 3.6f, 0f, false, true, 16.2f, 14.8f)
                moveTo(18.5f, 6.8f); arcTo(6.8f, 6.8f, 0f, false, true, 18.5f, 17.2f)
            }
        }
    }

    val VolumeOff: ImageVector by lazy {
        ravenIcon("VolumeOff") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13.2f, 5.5f)
                lineTo(13.2f, 18.5f); lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
                line(16.2f, 9.5f, 20.5f, 14.5f)
                line(20.5f, 9.5f, 16.2f, 14.5f)
            }
        }
    }

    val Favorite: ImageVector by lazy {
        ravenIcon("Favorite") {
            fillPath {
                moveTo(12f, 19.6f)
                curveTo(5.6f, 15.2f, 3.5f, 11.4f, 3.5f, 8.2f)
                curveTo(3.5f, 5.6f, 5.6f, 3.8f, 8f, 3.8f)
                curveTo(9.8f, 3.8f, 11.2f, 4.8f, 12f, 6.2f)
                curveTo(12.8f, 4.8f, 14.2f, 3.8f, 16f, 3.8f)
                curveTo(18.4f, 3.8f, 20.5f, 5.6f, 20.5f, 8.2f)
                curveTo(20.5f, 11.4f, 18.4f, 15.2f, 12f, 19.6f)
                close()
            }
        }
    }

    val FavoriteBorder: ImageVector by lazy {
        ravenIcon("FavoriteBorder") {
            strokePath {
                moveTo(12f, 19.4f)
                curveTo(5.8f, 15f, 3.8f, 11.4f, 3.8f, 8.3f)
                curveTo(3.8f, 5.8f, 5.8f, 4f, 8.1f, 4f)
                curveTo(9.9f, 4f, 11.2f, 5f, 12f, 6.4f)
                curveTo(12.8f, 5f, 14.1f, 4f, 15.9f, 4f)
                curveTo(18.2f, 4f, 20.2f, 5.8f, 20.2f, 8.3f)
                curveTo(20.2f, 11.4f, 18.2f, 15f, 12f, 19.4f)
                close()
            }
        }
    }

    val Bookmark: ImageVector by lazy {
        ravenIcon("Bookmark") {
            fillPath {
                moveTo(6.5f, 4f); lineTo(17.5f, 4f); lineTo(17.5f, 20.2f)
                lineTo(12f, 16.4f); lineTo(6.5f, 20.2f); close()
            }
        }
    }

    val BookmarkBorder: ImageVector by lazy {
        ravenIcon("BookmarkBorder") {
            strokePath {
                moveTo(6.5f, 4.2f); lineTo(17.5f, 4.2f); lineTo(17.5f, 20f)
                lineTo(12f, 16.2f); lineTo(6.5f, 20f); close()
            }
        }
    }

    val History: ImageVector by lazy {
        ravenIcon("History") {
            strokePath {
                moveTo(4.2f, 12f); arcTo(7.8f, 7.8f, 0f, true, true, 6.5f, 17.5f)
                moveTo(3.8f, 7.2f); lineTo(4.2f, 12f); lineTo(8.8f, 11.2f)
                moveTo(12f, 7.8f); lineTo(12f, 12.2f); lineTo(15.2f, 14.2f)
            }
        }
    }

    val Folder: ImageVector by lazy {
        ravenIcon("Folder") {
            strokePath {
                moveTo(3.8f, 7f); arcTo(1.5f, 1.5f, 0f, false, true, 5.3f, 5.5f)
                lineTo(9.8f, 5.5f); lineTo(11.6f, 7.8f); lineTo(18.7f, 7.8f)
                arcTo(1.5f, 1.5f, 0f, false, true, 20.2f, 9.3f); lineTo(20.2f, 18f)
                arcTo(1.5f, 1.5f, 0f, false, true, 18.7f, 19.5f); lineTo(5.3f, 19.5f)
                arcTo(1.5f, 1.5f, 0f, false, true, 3.8f, 18f); close()
            }
        }
    }

    val Video: ImageVector by lazy {
        ravenIcon("Video") {
            strokePath {
                roundRect(3.5f, 5.5f, 20.5f, 18.5f, 2.2f)
                moveTo(10f, 9.5f); lineTo(15.8f, 12f); lineTo(10f, 14.5f); close()
            }
        }
    }

    val Comic: ImageVector by lazy {
        ravenIcon("Comic") {
            strokePath {
                roundRect(3.8f, 4.5f, 20.2f, 19.5f, 1.8f)
                line(12f, 4.5f, 12f, 19.5f)
                line(3.8f, 12.2f, 12f, 12.2f)
                line(12f, 10f, 20.2f, 10f)
            }
        }
    }

    val Photo: ImageVector by lazy {
        ravenIcon("Photo") {
            strokePath {
                roundRect(3.8f, 4.8f, 20.2f, 19.2f, 2f)
                circle(9f, 9.5f, 1.6f)
                moveTo(5.2f, 17.6f); lineTo(10.5f, 12.5f); lineTo(14.2f, 15.8f)
                lineTo(16.6f, 13.5f); lineTo(19.5f, 17.6f)
            }
        }
    }

    val Audio: ImageVector by lazy {
        ravenIcon("Audio") {
            strokePath {
                moveTo(5f, 15f); lineTo(5f, 12f)
                arcTo(7f, 7f, 0f, false, true, 19f, 12f); lineTo(19f, 15f)
                roundRect(3.8f, 13.8f, 7.2f, 19.2f, 1.2f)
                roundRect(16.8f, 13.8f, 20.2f, 19.2f, 1.2f)
            }
        }
    }

    val Novel: ImageVector by lazy {
        ravenIcon("Novel") {
            strokePath {
                roundRect(4.5f, 4f, 19.5f, 20f, 1.6f)
                line(8.2f, 8.5f, 15.8f, 8.5f)
                line(8.2f, 12f, 15.8f, 12f)
                line(8.2f, 15.5f, 13.2f, 15.5f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        ravenIcon("Lock") {
            strokePath {
                roundRect(5.2f, 10.5f, 18.8f, 19.8f, 2f)
                moveTo(8.2f, 10.5f); lineTo(8.2f, 7.8f)
                arcTo(3.8f, 3.8f, 0f, false, true, 15.8f, 7.8f); lineTo(15.8f, 10.5f)
            }
            opticalDot(12f, 15.2f, 1.15f)
        }
    }

    val Incognito: ImageVector by lazy {
        ravenIcon("Incognito") {
            strokePath {
                line(3.5f, 11.2f, 20.5f, 11.2f)
                moveTo(6.2f, 11.2f); lineTo(8f, 5.2f); lineTo(12f, 6.2f)
                lineTo(16f, 5.2f); lineTo(17.8f, 11.2f)
                circle(8.4f, 16.2f, 2.6f)
                circle(15.6f, 16.2f, 2.6f)
                line(11f, 16.2f, 13f, 16.2f)
            }
        }
    }

    val Eye: ImageVector by lazy {
        ravenIcon("Eye") {
            strokePath {
                moveTo(2.8f, 12f); curveTo(5.8f, 7f, 18.2f, 7f, 21.2f, 12f)
                curveTo(18.2f, 17f, 5.8f, 17f, 2.8f, 12f); close()
                circle(12f, 12f, 2.6f)
            }
        }
    }

    val EyeOff: ImageVector by lazy {
        ravenIcon("EyeOff") {
            strokePath {
                moveTo(3f, 12f); curveTo(6f, 7.2f, 18f, 7.2f, 21f, 12f)
                curveTo(18f, 16.8f, 6f, 16.8f, 3f, 12f); close()
                line(4.5f, 4.5f, 19.5f, 19.5f)
            }
        }
    }

    val CloudSync: ImageVector by lazy {
        ravenIcon("CloudSync") {
            strokePath {
                moveTo(6.8f, 16.8f); lineTo(17.8f, 16.8f)
                arcTo(3.4f, 3.4f, 0f, false, false, 18f, 10f)
                arcTo(5f, 5f, 0f, false, false, 8.6f, 8.6f)
                arcTo(4.2f, 4.2f, 0f, false, false, 6.8f, 16.8f); close()
                line(12f, 11.2f, 12f, 19.8f)
                moveTo(9.8f, 13.4f); lineTo(12f, 11.2f); lineTo(14.2f, 13.4f)
            }
        }
    }

    val DownloadDone: ImageVector by lazy {
        ravenIcon("DownloadDone") {
            strokePath(RAVEN_STROKE_BOLD) {
                moveTo(5.2f, 10.6f); lineTo(9.6f, 15f); lineTo(18.8f, 5.8f)
                line(5.2f, 19f, 18.8f, 19f)
            }
        }
    }

    val SiteSwitch: ImageVector by lazy {
        ravenIcon("SiteSwitch") {
            strokePath {
                line(5f, 8.5f, 19f, 8.5f)
                moveTo(15.5f, 5.5f); lineTo(19f, 8.5f); lineTo(15.5f, 11.5f)
                line(19f, 15.5f, 5f, 15.5f)
                moveTo(8.5f, 12.5f); lineTo(5f, 15.5f); lineTo(8.5f, 18.5f)
            }
        }
    }

    val ZoomIn: ImageVector by lazy {
        ravenIcon("ZoomIn") {
            strokePath {
                circle(10.8f, 10.8f, 6.2f)
                line(15.4f, 15.4f, 20.2f, 20.2f)
                line(10.8f, 8.2f, 10.8f, 13.4f)
                line(8.2f, 10.8f, 13.4f, 10.8f)
            }
        }
    }

    val ZoomOut: ImageVector by lazy {
        ravenIcon("ZoomOut") {
            strokePath {
                circle(10.8f, 10.8f, 6.2f)
                line(15.4f, 15.4f, 20.2f, 20.2f)
                line(8.2f, 10.8f, 13.4f, 10.8f)
            }
        }
    }
}
