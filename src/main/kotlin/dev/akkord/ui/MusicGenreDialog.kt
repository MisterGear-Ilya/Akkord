package dev.akkord.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.audio.MusicTrack

/** Ручной жанр: если автоматика ошиблась, пользователь задаёт его сам. */
@Composable
fun MusicGenreDialog(
    track: MusicTrack,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var genre by remember(track.path) { mutableStateOf(track.genre.orEmpty()) }
    var subgenre by remember(track.path) { mutableStateOf(track.genreSubgenre) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Жанр трека") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Быстрый выбор:",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("Ambient", "Lo-Fi", "Classical", "Rock", "Pop", "Electronic", "Jazz", "Hip-Hop", "Folk", "OST")
                        .forEach { value ->
                            FilterChip(
                                selected = genre.equals(value, ignoreCase = true),
                                onClick = { genre = value },
                                label = { Text(value, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                }
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it.take(64) },
                    label = { Text("Жанр") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = subgenre,
                    onValueChange = { subgenre = it.take(64) },
                    label = { Text("Поджанр (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Ручной выбор сохраняется в базе Akkord и учитывается при подборе музыки.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(genre, subgenre) }, enabled = genre.isNotBlank()) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
