package dev.akkord.data.sources

import kotlinx.serialization.Serializable

/**
 * Настраиваемый REST API источника. Все поля сохраняются в db.json.
 * В endpoint-шаблонах поддерживаются {query}, {page}, {id}, {url}, {mangaId}, {mangaUrl}.
 */
@Serializable
data class CustomApiConfig(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val endpointTemplate: String,
    val queryParameter: String = "q",
    val pageParameter: String = "page",
    val pageOffset: Int = 0,
    val resultsPath: String = "",
    val idField: String = "id",
    val titleField: String = "title",
    val urlField: String = "url",
    val coverField: String = "cover",
    val descriptionField: String = "description",
    val authorField: String = "author",
    val genresField: String = "genres",
    val formatField: String = "type",
    val languageField: String = "originalLanguage",
    val kindField: String = "kind",
    val licenseField: String = "license",
    val rightsUrlField: String = "licenseUrl",
    val officialUrlField: String = "officialUrl",
    val headersText: String = "",
    val chaptersEndpointTemplate: String = "",
    val chapterResultsPath: String = "",
    val chapterIdField: String = "id",
    val chapterTitleField: String = "title",
    val chapterUrlField: String = "url",
    val chapterNumberField: String = "number",
    val pagesEndpointTemplate: String = "",
    val pagesPath: String = "",
    val imageField: String = "url",
)
