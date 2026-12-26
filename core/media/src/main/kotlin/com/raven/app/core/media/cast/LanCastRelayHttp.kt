package com.raven.app.core.media.cast

internal fun lanCastDlnaFeatures(seekable: Boolean): String =
    "DLNA.ORG_OP=${if (seekable) "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
