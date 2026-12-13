package com.kendo.lofi.data

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.YearMonth

/**
 * Ahorro de datos (Ajustes): nunca · con datos móviles · siempre. Cuando ahorra, el audio va a
 * ~48–70 kbps en vez de 128–256, las carátulas en chico y no se baja nada por adelantado.
 * También cuenta los MB de audio que se gastan con datos móviles cada mes.
 */
object DataSaver {
    enum class Level(
        val label: String,
        val detail: String,
    ) {
        NEVER("nunca", "Misma calidad con wifi y con datos"),
        MOBILE("con datos móviles", "Con wifi normal; con datos, ahorro"),
        ALWAYS("siempre", "También con wifi (wifi con límite)"),
    }

    private lateinit var prefs: SharedPreferences
    private val mutableMetered = MutableStateFlow(false)

    /** Hay conexión medida (datos móviles o un wifi marcado con límite). */
    val metered: StateFlow<Boolean> = mutableMetered.asStateFlow()

    private val mutableMonthBytes = MutableStateFlow(0L)

    /** Bytes de audio bajados con datos móviles este mes. */
    val monthBytes: StateFlow<Long> = mutableMonthBytes.asStateFlow()

    /** ¿Ahorrar ahora? Depende del nivel elegido y de la red. */
    val active: Boolean
        get() =
            when (Settings.dataSaver.value) {
                Level.NEVER -> false
                Level.MOBILE -> mutableMetered.value
                Level.ALWAYS -> true
            }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("data_saver", Context.MODE_PRIVATE)
        mutableMonthBytes.value = prefs.getLong(monthKey(), 0L)
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        mutableMetered.value = connectivity.isActiveNetworkMetered
        runCatching {
            connectivity.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(
                        network: Network,
                        capabilities: NetworkCapabilities,
                    ) {
                        mutableMetered.value = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }

                    override fun onLost(network: Network) {
                        mutableMetered.value = connectivity.isActiveNetworkMetered
                    }
                },
            )
        }
    }

    /** Suma lo que se bajó de audio con datos móviles (lo llama el reproductor). */
    fun countMobile(bytes: Long) {
        if (bytes <= 0 || !mutableMetered.value) return
        val key = monthKey()
        val total = prefs.getLong(key, 0L) + bytes
        prefs.edit { putLong(key, total) }
        mutableMonthBytes.value = total
    }

    private fun monthKey() = "mobile_${YearMonth.now()}"
}
