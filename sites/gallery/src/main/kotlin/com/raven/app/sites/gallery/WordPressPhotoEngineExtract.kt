package com.raven.app.sites.gallery

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import org.jsoup.nodes.Document

/** Stateless detail-page extraction helpers for [WordPressPhotoEngine], forwarded to [WordPressPhotoDetailParser]. */
fun WordPressPhotoEngine.extractContentPageCount(doc: Document): Int = detailParser.extractContentPageCount(doc)

fun WordPressPhotoEngine.extractImages(doc: Document): List<String> = detailParser.extractImages(doc)

fun WordPressPhotoEngine.extractDetailTitle(doc: Document): String = detailParser.extractDetailTitle(doc)

fun WordPressPhotoEngine.extractDetailCover(doc: Document, images: List<String>): String =
    detailParser.extractDetailCover(doc, images)

fun WordPressPhotoEngine.extractDetailDate(doc: Document, canonicalUrl: String = doc.location()): String =
    detailParser.extractDetailDate(doc, canonicalUrl)

fun WordPressPhotoEngine.extractDetailAspectRatio(doc: Document): Float? = detailParser.extractDetailAspectRatio(doc)

fun WordPressPhotoEngine.extractDetailMetadata(doc: Document): ExtractedGalleryMetadata =
    detailParser.extractDetailMetadata(doc)

fun WordPressPhotoEngine.extractDetailRelated(doc: Document, canonicalUrl: String): List<MediaItem> =
    detailParser.extractDetailRelated(doc, canonicalUrl)

fun WordPressPhotoEngine.extractDetailComments(doc: Document): List<CommentItem> =
    detailParser.extractDetailComments(doc)

