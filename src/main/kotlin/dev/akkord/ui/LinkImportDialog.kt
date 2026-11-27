package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.akkord.core.ContentKind

/**
 * Импорт по ссылке: пользователь даёт URL, Akkord сам решает, книга это,
 * манга или каталог глав, и показывает, что можно добавить.
 */
@Composable
fun LinkImportDialog(vm: AppViewModel, onClose: () -> Unit) {
    val preview by vm.linkPreview.collectAsState()
    val busy by vm.linkImportBusy.collectAsState()
    val error by vm.linkImportError.collectAsState()
    var url by remember { mutableStateOf("") }

    fun close() {
        vm.clearLinkPreview()
        onClose()
    }

    Dialog(onDismissRequest = { if (!busy) close() }) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 680.dp).heightIn(max = 720.dp),
            color = Surface1,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 24.dp,
        ) {
            Column(
                Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("ИМПОРТ ПО ССЫЛКЕ", color = Accent, fontSize = 10.sp, letterSpacing = 1.1.sp)
                        Text("Дай ссылку — Akkord разберётся", style = MaterialTheme.typography.headlineSmall)
                    }
                    TextButton(onClick = ::close, enabled = !busy) { Text("Закрыть") }
                }
                Text(
                    "Подойдёт страница главы, книга, манга или каталог с главами. " +
                        "Akkord сам найдёт текст, изображения и список глав.",
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    label = { Text("Ссылка http:// или https://") },
                    placeholder = { Text("https://example.com/book/chapter-1") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { vm.previewLink(url) },
                        enabled = !busy && url.isNotBlank(),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.height(14.dp).width(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (busy) "Разбираю…" else "Разобрать ссылку")
                    }
                    if (preview == null && !busy) {
                        Text(
                            "Ничего не скачивается в библиотеку без подтверждения",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                error?.takeIf { it.isNotBlank() }?.let {
                    Surface(
                        color = Amber.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Amber.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(it, color = Amber, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(11.dp))
                    }
                }
                preview?.let { result ->
                    Surface(
                        color = Surface2,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(1.dp, Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Pill(if (result.kind == ContentKind.BOOK) "КНИГА" else "МАНГА/КОМИКС", color = Accent2)
                                if (result.chapters.size > 1) Pill("${result.chapters.size} глав", color = Accent)
                            }
                            Text(result.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            result.author?.takeIf { it.isNotBlank() }?.let {
                                Text(it, color = TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(result.summary, color = TextDim, style = MaterialTheme.typography.labelSmall)
                            if (result.candidates.isNotEmpty()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "На странице найдено произведений: ${result.candidates.size}. Нажми, чтобы разобрать:",
                                    color = Accent2,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                result.candidates.take(8).forEach { candidate ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                url = candidate.url
                                                vm.previewLink(candidate.url)
                                            }
                                            .padding(horizontal = 7.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Text(
                                                candidate.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                candidate.url,
                                                color = TextDim,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text("→", color = Accent, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                if (result.candidates.size > 8) {
                                    Text(
                                        "…и ещё ${result.candidates.size - 8}",
                                        color = TextDim,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            Text(
                                "Главы:",
                                color = TextDim,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            result.chapters.take(6).forEachIndexed { index, chapter ->
                                Text(
                                    "${index + 1}. ${chapter.title}",
                                    color = TextMain,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (result.chapters.size > 6) {
                                Text("…и ещё ${result.chapters.size - 6}", color = TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                            Spacer(Modifier.height(2.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { vm.confirmLinkImport() },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(8.dp),
                                ) { Text("Добавить в библиотеку") }
                                TextButton(onClick = { url = result.url; vm.previewLink(result.url) }, enabled = !busy) {
                                    Text("Обновить разбор")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Совет: для сайта с главами вставь страницу тайтла — Akkord соберёт список глав. " +
                        "Если сайт закрыт авторизацией, открой его в браузере и войди, затем повтори.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
