package dev.akkord.ui

/** Результат OCR манги: чистый текст, который можно читать как книгу. */
data class MangaTextExport(
    val title: String,
    val text: String,
    val pages: Int,
    val savedPath: String? = null,
)
