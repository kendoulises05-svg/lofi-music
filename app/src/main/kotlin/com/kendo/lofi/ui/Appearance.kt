package com.kendo.lofi.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.data.Settings
import com.kendo.lofi.ui.theme.Ctos
import moe.rukamori.archivetune.innertube.YouTube

/** Géneros y moods de YouTube Music como etiquetas; mantener = ocultar, y abajo se vuelven a mostrar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MoodsListPage(actions: Actions) {
    val hidden by Settings.hiddenMoods.collectAsState()
    val haptics = LocalHapticFeedback.current
    val result =
        rememberLoad("moods") {
            YouTube.moodAndGenres().map { groups ->
                groups.map { group ->
                    group.title to group.items.filterNot { GenreBlock.isBlockedCategory(it.title) || GenreBlock.hasBlockedKeyword(it.title) }
                }.filter { it.second.isNotEmpty() }
            }
        }
    Column(Modifier.fillMaxSize()) {
        when {
            result == null -> Spinner("cargando…")
            result.isFailure -> Message("No se pudo cargar: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
            else -> {
                val groups = result.getOrThrow()
                val hiddenItems = groups.flatMap { it.second }.filter { it.title in hidden }.distinctBy { it.title }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    groups.forEach { (group, moods) ->
                        val shown = moods.filter { it.title !in hidden }
                        if (shown.isEmpty()) return@forEach
                        Text(group.uppercase(), color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            shown.forEach { mood ->
                                Text(
                                    "◇ ${mood.title}",
                                    color = Ctos.Text,
                                    fontSize = 13.sp,
                                    modifier =
                                        Modifier
                                            .heightIn(min = 40.dp)
                                            .background(Ctos.Surface, Ctos.shape)
                                            .border(1.dp, Ctos.Border, Ctos.shape)
                                            .combinedClickable(
                                                onClick = { actions.openPage(Page.Mood(mood.title, mood.endpoint)) },
                                                onLongClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    Settings.hideMood(mood.title)
                                                },
                                            )
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.heightIn(min = 16.dp))
                    if (hiddenItems.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().background(Ctos.Panel, Ctos.shape).border(1.dp, Ctos.Border, Ctos.shape).padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(Ctos.label("OCULTOS · ${hiddenItems.size}"), color = Ctos.Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text("  toca para mostrar", color = Ctos.TextDim, fontSize = 11.sp)
                            }
                            FlowRow(
                                Modifier.padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                hiddenItems.forEach { mood ->
                                    Text(
                                        "+ ${mood.title}",
                                        color = Ctos.TextDim,
                                        fontSize = 11.sp,
                                        modifier =
                                            Modifier
                                                .heightIn(min = 36.dp)
                                                .border(1.dp, Ctos.Border, Ctos.shape)
                                                .clickable { Settings.showMood(mood.title) }
                                                .padding(horizontal = 8.dp, vertical = 9.dp),
                                    )
                                }
                            }
                        }
                    }
                    Hint("Mantener presionado un mood = ocultarlo · se deshace aquí abajo.")
                }
            }
        }
    }
}

/** Ajustes › ahorro de datos (lienzo fila 11, opción A): nunca · con datos móviles · siempre. */
@Composable
fun DataSaverSettings() {
    val level by Settings.dataSaver.collectAsState()
    val metered by DataSaver.metered.collectAsState()
    val month by DataSaver.monthBytes.collectAsState()
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DataSaver.Level.entries.forEach { option ->
            val selected = option == level
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .background(if (selected) Ctos.Selection else Ctos.Background, Ctos.shape)
                    .border(1.dp, if (selected) Ctos.Blue else Ctos.Border, Ctos.shape)
                    .clickable { Settings.saveDataSaver(option) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (selected) "▶" else " ", color = Ctos.Blue, fontWeight = FontWeight.Bold, modifier = Modifier.width(16.dp))
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    Text(option.label, color = Ctos.Text, fontSize = 13.sp)
                    Text(option.detail, color = Ctos.TextDim, fontSize = 11.sp)
                }
            }
        }
    }
    Hint("Con ahorro: audio a ~50 k (≈ 22 MB por hora en vez de ≈ 60), no se precarga la siguiente, carátulas chicas.")
    Row(Modifier.padding(start = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("datos móviles este mes · ", color = Ctos.TextDim, fontSize = 12.sp)
        Text("%.0f MB".format(month / 1_048_576.0), color = Ctos.Cyan, fontSize = 12.sp)
        Text(if (metered) "  · ahora: datos" else "  · ahora: wifi", color = Ctos.TextDim, fontSize = 12.sp)
    }
}
