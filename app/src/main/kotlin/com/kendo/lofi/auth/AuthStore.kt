package com.kendo.lofi.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube

data class Account(
    val name: String,
    val email: String,
)

/** Sesión de YouTube (cookie, visitorData, dataSyncId). Solo en el teléfono, nunca en el repo. */
object AuthStore {
    private const val COOKIE = "cookie"
    private const val VISITOR_DATA = "visitor_data"
    private const val DATA_SYNC_ID = "data_sync_id"
    private const val ACCOUNT_NAME = "account_name"
    private const val ACCOUNT_EMAIL = "account_email"

    private lateinit var prefs: SharedPreferences
    private val mutableAccount = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> = mutableAccount.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("youtube_auth", Context.MODE_PRIVATE)
        YouTube.authState =
            PlaybackAuthState(
                cookie = prefs.getString(COOKIE, null),
                visitorData = prefs.getString(VISITOR_DATA, null),
                dataSyncId = prefs.getString(DATA_SYNC_ID, null),
            ).normalized()
        mutableAccount.value =
            prefs.getString(ACCOUNT_NAME, null)?.takeIf { YouTube.authState.hasLoginCookie }?.let {
                Account(it, prefs.getString(ACCOUNT_EMAIL, null).orEmpty())
            }
    }

    fun save(
        authState: PlaybackAuthState,
        account: Account,
    ) {
        prefs.edit {
            putString(COOKIE, authState.cookie)
            putString(VISITOR_DATA, authState.visitorData)
            putString(DATA_SYNC_ID, authState.dataSyncId)
            putString(ACCOUNT_NAME, account.name)
            putString(ACCOUNT_EMAIL, account.email)
        }
        mutableAccount.value = account
    }

    fun saveVisitorData(visitorData: String) {
        prefs.edit { putString(VISITOR_DATA, visitorData) }
    }

    fun logout() {
        prefs.edit { clear() }
        YouTube.authState = PlaybackAuthState()
        mutableAccount.value = null
    }
}
