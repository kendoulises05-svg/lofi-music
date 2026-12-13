package com.kendo.lofi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.BuildConfig
import com.kendo.lofi.ui.theme.Ctos
import com.kendo.lofi.update.UpdateChecker
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ajustes › actualizaciones: buscar versiones nuevas (una vez al día), buscar ya y descargar el APK. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSettings() {
    val enabled by UpdateChecker.enabled.collectAsState()
    val latest by UpdateChecker.latest.collectAsState()
    val lastCheck by UpdateChecker.lastCheck.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }

    Hint("La app revisa una vez al día si hay una versión nueva (repo público ${UpdateChecker.REPO}). El APK se baja con el navegador y lo instalas tú.")
    FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CtosButton(if (enabled) "buscar cada día: sí" else "buscar cada día: no", active = enabled, onClick = { UpdateChecker.setEnabled(!enabled) })
        CtosButton("buscar ahora", onClick = {
            status = "buscando…"
            scope.launch {
                status =
                    runCatching { UpdateChecker.check(context, notify = false) }.fold(
                        onSuccess = { r -> if (r == null) "Aún no hay versiones publicadas" else if (r.isNewer) null else "Ya tienes la más nueva" },
                        onFailure = { "No se pudo revisar: ${it.message}" },
                    )
            }
        })
    }
    Text("Tienes la ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    val checked = if (lastCheck > 0L) SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(lastCheck)) else "nunca"
    Text(
        "Publicada: ${latest?.versionName ?: "—"} · revisado $checked",
        color = Ctos.TextDim,
        fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 8.dp),
    )
    status?.let { Message(it) }
    latest?.takeIf { it.isNewer }?.let { release ->
        Message("Hay una versión nueva: ${release.versionName}", color = Ctos.Blue)
        if (release.notes.isNotBlank()) Hint(release.notes.take(600))
        CtosButton("↓ descargar ${release.versionName}", onClick = { UpdateChecker.download(context, release) })
    }
}
