package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dev.akkord.core.Chapter

/** Быстрый переход по главам без выхода из читалки. */
@Composable
fun ChapterSwitcherDialog(
    chapters: List<Chapter>,
    currentChapterId: String,
    onSelect: (Chapter) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val filtered = remember(chapters, query) {
        if (query.isBlank()) chapters
        else chapters.filter {
            it.name.contains(query.trim(), ignoreCase = true) ||
                it.number.toString().startsWith(query.trim())
        }
    }
    val listHeight = (filtered.size * 50 + 8).dp.coerceIn(100.dp, 420.dp)

    Dialog(onDismissRequest = onClose) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 620.dp),
            color = Surface1,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 20.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Главы", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "${chapters.size} " + pluralRu(chapters.size, "глава", "главы", "глав") +
                                " · переход без выхода из чтения",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    KeyCap("ESC")
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp),
                    placeholder = { Text("Номер или название главы") },
                    leadingIcon = { AkkordIcon(Glyph.SEARCH, Modifier.size(15.dp), TextDim) },
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().height(listHeight),
                ) {
                    if (filtered.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(160.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Глава не найдена", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().height(listHeight),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                start = 10.dp,
                                end = 22.dp,
                                top = 2.dp,
                                bottom = 8.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            itemsIndexed(filtered, key = { _, chapter -> chapter.id }) { _, chapter ->
                                val current = chapter.id == currentChapterId
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (current) Surface2 else Surface1)
                                        .border(
                                            1.dp,
                                            if (current) Accent.copy(alpha = 0.5f) else Border.copy(alpha = 0.55f),
                                            RoundedCornerShape(6.dp),
                                        )
                                        .clickable {
                                            onSelect(chapter)
                                            onClose()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                ) {
                                    Box(
                                        Modifier.size(24.dp).clip(RoundedCornerShape(5.dp))
                                            .background(if (current) Accent.copy(alpha = 0.18f) else Surface0),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (chapter.number >= 0) chapter.number.toInt().toString() else "•",
                                            color = if (current) Accent else TextDim,
                                            fontFamily = MonoFont,
                                            fontSize = 10.sp,
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            chapter.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (chapter.read) TextDim else TextMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            when {
                                                current -> "открыта сейчас"
                                                chapter.read -> "прочитано"
                                                chapter.lastPageRead > 0 && chapter.pageCount > 0 ->
                                                    "${chapter.lastPageRead + 1} / ${chapter.pageCount}"
                                                else -> "не прочитано"
                                            },
                                            color = if (current) Accent2 else TextDim,
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                    if (current) {
                                        Pill("Здесь", color = Accent)
                                    }
                                }
                            }
                        }
                        AkkordScrollbar(
                            listState,
                            Modifier.align(Alignment.CenterEnd).height(listHeight)
                                .width(10.dp).padding(vertical = 6.dp, horizontal = 2.dp),
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Border))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Список не меняет прогресс — просто открывает выбранную главу.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Закрыть",
                        color = Accent,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable(onClick = onClose).padding(6.dp),
                    )
                }
            }
        }
    }
}

