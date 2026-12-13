package com.kendo.lofi.playback

import android.content.Context
import android.content.SharedPreferences
import com.kendo.lofi.playback.AudioResolver.Engine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Cómo le va a cada motor del audio: últimos éxitos y fallas (al reproducir y en la prueba diaria).
 * Se guarda entre aperturas; [AudioResolver] lo usa para el orden de los motores y Ajustes › registro lo muestra.
 */
object EngineHealth {
    data class Status(
        val lastOk: Long = 0L,
        val lastFail: Long = 0L,
        /** Últimos resultados, el más nuevo al final: '1' = sirvió, '0' = falló. */
        val recent: String = "",
        val lastError: String? = null,
        /** Prueba diaria: cuándo y si sirvió (null = nunca se probó). */
        val checkedAt: Long = 0L,
        val checkOk: Boolean? = null,
    ) {
        val okRecent get() = recent.count { it == '1' }

        /** Para ordenar: cuántos de los recientes sirvieron (sin datos = en medio). */
        val score get() = if (recent.isEmpty()) 0.5 else okRecent.toDouble() / recent.length

        /** ¿Funcionaba la última vez que se supo de él? */
        val working get() = lastOk >= lastFail && lastOk > 0L
    }

    private const val RECENT = 20
    private lateinit var prefs: SharedPreferences
    private val mutable = MutableStateFlow<Map<Engine, Status>>(emptyMap())
    val states: StateFlow<Map<Engine, Status>> = mutable.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("engine_health", Context.MODE_PRIVATE)
        mutable.value = Engine.entries.associateWith { read(it) }
    }

    operator fun get(engine: Engine): Status = mutable.value[engine] ?: Status()

    fun recordOk(engine: Engine) = change(engine) { it.copy(lastOk = now(), recent = (it.recent + '1').takeLast(RECENT)) }

    fun recordFail(
        engine: Engine,
        error: Throwable,
    ) = change(engine) {
        it.copy(lastFail = now(), recent = (it.recent + '0').takeLast(RECENT), lastError = describe(error))
    }

    fun recordCheck(
        engine: Engine,
        ok: Boolean,
        error: Throwable?,
    ) {
        if (ok) recordOk(engine) else if (error != null) recordFail(engine, error)
        change(engine) { it.copy(checkedAt = now(), checkOk = ok) }
    }

    fun describe(error: Throwable): String = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(200)

    private fun change(
        engine: Engine,
        block: (Status) -> Status,
    ) {
        if (!::prefs.isInitialized) return
        var updated = Status()
        mutable.update { all -> all + (engine to block(all[engine] ?: Status()).also { updated = it }) }
        write(engine, updated)
    }

    private fun read(engine: Engine): Status =
        runCatching {
            val o = JSONObject(prefs.getString(engine.name, null) ?: return Status())
            Status(
                lastOk = o.optLong("lastOk"),
                lastFail = o.optLong("lastFail"),
                recent = o.optString("recent"),
                lastError = o.optString("lastError").ifEmpty { null },
                checkedAt = o.optLong("checkedAt"),
                checkOk = if (o.has("checkOk")) o.getBoolean("checkOk") else null,
            )
        }.getOrDefault(Status())

    private fun write(
        engine: Engine,
        s: Status,
    ) {
        val o =
            JSONObject()
                .put("lastOk", s.lastOk)
                .put("lastFail", s.lastFail)
                .put("recent", s.recent)
                .put("lastError", s.lastError ?: "")
                .put("checkedAt", s.checkedAt)
        s.checkOk?.let { o.put("checkOk", it) }
        prefs.edit().putString(engine.name, o.toString()).apply()
    }

    private fun now() = System.currentTimeMillis()
}
