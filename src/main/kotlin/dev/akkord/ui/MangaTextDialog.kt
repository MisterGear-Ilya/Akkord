package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Превращает страницы манги в читаемый текст: OCR через локальную
 * vision-модель, предпросмотр и сохранение в .txt.
 */
@Composable
fun MangaTextDialog(
    vm: AppViewModel,
    pageCount: Int,
    onClose: () -> Unit,
) {
    val busy by vm.mangaTextBusy.collectAsState()
    val error by vm.mangaTextError.collectAsState()
    val preview by vm.mangaTextPreview.collectAsState()
    val progress by vm.mangaTextProgress.collectAsState()

    Dialog(onDismissRequest = { if (!busy) { vm.clearMangaText(); onClose() } }) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 760.dp).heightIn(max = 760.dp),
            color = Surface1,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 24.dp,
        ) {
            Column(
                Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("МАНГА В ТЕКСТ", color = Accent, fontSize = 10.sp, letterSpacing = 1.1.sp)
                        Text("Книга из страниц", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "OCR прочитает текст на $pageCount страницах и соберёт его в .txt",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { if (!busy) { vm.clearMangaText(); onClose() } }) { Text("Закрыть") }
                }

                if (busy) {
                    val (done, total) = progress
                    LinearProgressIndicator(
                        progress = { if (total <= 0) 0f else done.toFloat() / total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Распознаю страницы: $done из $total",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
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
                        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text(
                                    "Распознано страниц: ${result.pages}",
                                    color = Accent2,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (result.savedPath != null) {
                                    Text("сохранено", color = Success, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(
                                result.text.take(6000),
                                color = TextMain,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                                maxLines = 80,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (result.text.length > 6000) {
                                Text("…предпросмотр обрезан, в файл попадёт весь текст", color = TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { vm.saveMangaText() }) { Text("Сохранить .txt") }
                                OutlinedButton(onClick = { vm.extractMangaText() }, enabled = !busy) {
                                    Text("Глава заново")
                                }
                                OutlinedButton(onClick = { vm.extractMangaBook() }, enabled = !busy) {
                                    Text("Вся манга")
                                }
                            }
                            result.savedPath?.let {
                                Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                            }
                        }
                    }
                }

                if (preview == null) {
                    Button(
                        onClick = { vm.extractMangaText() },
                        enabled = !busy,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.height(8.dp))
                        }
                        Text(if (busy) "Распознаю…" else "Распознать главу")
                    }
                    OutlinedButton(onClick = { vm.extractMangaBook() }, enabled = !busy) {
                        Text("Собрать всю мангу")
                    }
                    Text(
                        "Нужна vision-модель Ollama (например, qwen2.5vl:3b). " +
                            "Модель читает только страницы этой главы и не отправляет их в облако.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}
