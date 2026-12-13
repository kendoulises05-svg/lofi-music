package com.kendo.lofi.ui

import android.content.Intent
import android.util.Log
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.log.EventLog
import com.kendo.lofi.playback.AudioResolver
import com.kendo.lofi.playback.EngineCheckWorker
import com.kendo.lofi.playback.EngineHealth
import com.kendo.lofi.ui.theme.Ctos
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Cuántas entradas se dibujan a la vez (el archivo guarda más; copiar/compartir manda todo). */
private const val SHOWN = 150

/**
 * Ajustes › registro: lo que pasó con el audio y los errores, lo más nuevo arriba. Tocar una entrada
 * muestra su detalle (stack). Copiar o compartir manda el registro completo con los datos del teléfono.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogSettings() {
    val entries by EventLog.entries.collectAsState()
    var onlyProblems by rememberSaveable { mutableStateOf(true) }
    var confirmClear by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val shown = entries.asReversed().filter { !onlyProblems || it.isProblem }

    EngineStatus()
    Hint("Si una canción no suena, aquí queda qué falló y por qué. Copia o comparte el registro para revisarlo.")
    FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CtosButton(if (onlyProblems) "solo errores" else "todo", onClick = { onlyProblems = !onlyProblems })
        CtosButton(if (copied) "✓ copiado" else "copiar", onClick = {
            clipboard.setText(AnnotatedString(EventLog.export(onlyProblems)))
            copied = true
        })
        CtosButton("⇪ compartir", onClick = {
            val send =
                Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Registro de Lofi")
                    .putExtra(Intent.EXTRA_TEXT, EventLog.export(onlyProblems))
            runCatching { context.startActivity(Intent.createChooser(send, "Compartir registro")) }
        })
        CtosButton(
            if (confirmClear) "¿borrar? sí" else "borrar",
            color = if (confirmClear) Ctos.Error else Ctos.TextDim,
            onClick = {
                if (confirmClear) EventLog.clear()
                confirmClear = !confirmClear
            },
        )
    }
    Text(
        "${shown.size} ${if (onlyProblems) "avisos y errores" else "entradas"}" + if (shown.size > SHOWN) " · se ven las $SHOWN más nuevas" else "",
        color = Ctos.TextDim,
        fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
    if (shown.isEmpty()) {
        Message(if (onlyProblems) "Sin avisos ni errores. Todo bien." else "El registro está vacío.")
        return
    }
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.take(SHOWN).forEach { LogRow(it) }
    }
}

/** Estado de cada motor del audio (✓/✕, cuándo se probó) y el botón para probarlos ya. */
@Composable
private fun EngineStatus() {
    val states by EngineHealth.states.collectAsState()
    val context = LocalContext.current
    val resolver = remember { AudioResolver.get(context) }
    var asked by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(4.dp).border(1.dp, Ctos.Border, Ctos.shape).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("MOTORES DEL AUDIO", color = Ctos.TextDim, fontSize = 11.sp, fontFamily = Ctos.MonoFont)
        AudioResolver.Engine.entries.forEach { engine ->
            val s = states[engine] ?: EngineHealth.Status()
            val known = s.lastOk > 0L || s.lastFail > 0L
            val mark = if (!known) "·" else if (s.working) "✓" else "✕"
            val color = if (!known) Ctos.TextDim else if (s.working) Ctos.Blue else Ctos.Error
            val main = if (engine == resolver.preferred) " · principal" else ""
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mark, color = color, fontSize = 14.sp, fontFamily = Ctos.MonoFont, modifier = Modifier.padding(end = 8.dp))
                Column(Modifier.weight(1f)) {
                    Text(engine.label + main, color = Ctos.Text, fontSize = 13.sp)
                    val check =
                        when (s.checkOk) {
                            null -> "sin probar"
                            true -> "prueba ✓ ${ago(s.checkedAt)}"
                            false -> "prueba ✕ ${ago(s.checkedAt)}"
                        }
                    val recent = if (s.recent.isEmpty()) "" else " · ${s.okRecent}/${s.recent.length} recientes"
                    Text(check + recent, color = Ctos.TextDim, fontSize = 11.sp)
                    if (!s.working && s.lastError != null) Text(s.lastError, color = Ctos.TextDim, fontSize = 10.sp, fontFamily = Ctos.MonoFont)
                }
            }
        }
        CtosButton(if (asked) "probando… (mira el registro)" else "probar motores", onClick = {
            EngineCheckWorker.runNow(context)
            asked = true
        })
    }
}

private fun ago(time: Long): String {
    if (time <= 0L) return "nunca"
    val minutes = (System.currentTimeMillis() - time) / 60_000
    return when {
        minutes < 1 -> "ahora"
        minutes < 60 -> "hace $minutes min"
        minutes < 48 * 60 -> "hace ${minutes / 60} h"
        else -> "hace ${minutes / (24 * 60)} días"
    }
}

@Composable
private fun LogRow(entry: EventLog.Entry) {
    var open by remember(entry) { mutableStateOf(false) }
    val color =
        when {
            entry.level >= Log.ERROR -> Ctos.Error
            entry.level == Log.WARN -> Ctos.Warning
            entry.level == Log.INFO -> Ctos.Text
            else -> Ctos.TextDim
        }
    val time = remember(entry.time) { SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(entry.time)) }
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, if (entry.isProblem) color.copy(alpha = 0.5f) else Ctos.Border, Ctos.shape)
            .clickable(enabled = entry.stack != null) { open = !open }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row {
            Text("${entry.levelLetter()} · $time · ${entry.tag}", color = color, fontSize = 11.sp, fontFamily = Ctos.MonoFont, modifier = Modifier.weight(1f))
            if (entry.stack != null) Text(if (open) "▴" else "▾", color = Ctos.TextDim, fontSize = 11.sp)
        }
        Text(entry.message, color = Ctos.Text, fontSize = 12.sp, fontFamily = Ctos.MonoFont, lineHeight = 16.sp)
        if (open && entry.stack != null) {
            Text(entry.stack, color = Ctos.TextDim, fontSize = 10.sp, fontFamily = Ctos.MonoFont, lineHeight = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
