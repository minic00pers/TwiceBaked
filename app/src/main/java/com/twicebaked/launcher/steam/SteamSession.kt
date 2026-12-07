package com.twicebaked.launcher.steam

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.IChallengeUrlChanged
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.future.await

const val BROTATO_APP_ID = 1942280
/** DLC app IDs, from steam.gd's steam_app_id_mapping. */
val BROTATO_DLC_IDS = setOf(2868390 /* Abyssal Terrors */, 4498220 /* Primal Dread */)

/**
 * One Steam connection for the launcher process.
 *
 * Sign-in is QR only: we show Steam's challenge URL as a QR code, the user approves it
 * in the Steam mobile app, and we keep only the refresh token (encrypted at rest).
 *
 * Uses JavaSteam 1.8.0 (see libs.versions.toml); the authentication API changes between
 * releases, so recheck it when upgrading.
 */
class SteamSession(context: Context) {

    sealed interface State {
        data object Disconnected : State
        data object Connecting : State
        data class AwaitingQr(val challengeUrl: String) : State
        data object LoggingOn : State
        data class LoggedIn(val accountName: String, val ownsBrotato: Boolean, val ownedDlc: Set<Int>) : State
        data class Failed(val reason: String) : State
    }

    private val _state = object {
        private val flow = MutableStateFlow<State>(State.Disconnected)
        var value: State
            get() = flow.value
            set(v) {
                // Never log the QR challenge URL: it is a live sign-in credential.
                Log.i(TAG, "state -> " + if (v is State.AwaitingQr) "AwaitingQr" else v.toString())
                flow.value = v
            }
        val readOnly: StateFlow<State> get() = flow
    }
    val state: StateFlow<State> = _state.readOnly

    val client = SteamClient(
        `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration.create { it.withHttpClient(SharedHttp.client) }
    )
    private val callbacks = CallbackManager(client)
    val user: SteamUser = client.getHandler(SteamUser::class.java)!!
    val apps: SteamApps = client.getHandler(SteamApps::class.java)!!
    val unified: SteamUnifiedMessages = client.getHandler(SteamUnifiedMessages::class.java)!!

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connected = CompletableDeferred<Unit>()

    /** Filled by Steam right after logon; used for ownership checks and depot keys. */
    val licenses = CompletableDeferred<List<License>>()

    private val prefs = EncryptedSharedPreferences.create(
        context, "steam_auth",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    init {
        callbacks.subscribe(ConnectedCallback::class.java) { connected.complete(Unit) }
        callbacks.subscribe(DisconnectedCallback::class.java) {
            connected = CompletableDeferred()
            if (_state.value is State.LoggedIn) _state.value = State.Disconnected
        }
        callbacks.subscribe(LoggedOnCallback::class.java, ::onLoggedOn)
        callbacks.subscribe(LicenseListCallback::class.java) { licenses.complete(it.licenseList) }
        // JavaSteam is callback-pumped; run the pump for the life of the session.
        scope.launch {
            while (isActive) callbacks.runWaitCallbacks(1000L)
        }
    }

    val hasSavedLogin: Boolean get() = prefs.getString(KEY_TOKEN, null) != null

    /** The account of the saved login, shown while signing back in. */
    val savedAccountName: String? get() = prefs.getString(KEY_ACCOUNT, null)

    /** DLC owned as of the last successful sign-in (works offline). */
    val cachedOwnedDlc: IntArray
        get() = prefs.getStringSet(KEY_DLC, emptySet())!!.mapNotNull { it.toIntOrNull() }.toIntArray()

    private suspend fun ensureConnected() {
        if (client.isConnected) return
        _state.value = State.Connecting
        client.connect()
        withTimeout(30_000) { connected.await() }
    }

    /** Starts a QR sign-in. The UI renders [State.AwaitingQr.challengeUrl] as a QR code. */
    fun startQrLogin() = scope.launch {
        try {
            ensureConnected()
            val session = client.authentication.beginAuthSessionViaQR(
                AuthSessionDetails().apply { deviceFriendlyName = "TwiceBaked (Android)" }
            ).await()
            // Steam rotates the challenge roughly every 30 s; keep the QR current.
            session.challengeUrlChanged = IChallengeUrlChanged { _state.value = State.AwaitingQr(it?.challengeUrl ?: session.challengeUrl) }
            _state.value = State.AwaitingQr(session.challengeUrl)

            val result = session.pollingWaitForResult().await()
            prefs.edit()
                .putString(KEY_ACCOUNT, result.accountName)
                .putString(KEY_TOKEN, result.refreshToken)
                .apply()
            logOn(result.accountName, result.refreshToken)
        } catch (e: Exception) {
            Log.e(TAG, "QR sign-in failed", e)
            _state.value = State.Failed(e.message ?: "Sign-in failed")
        }
    }

    /** Signs in with the stored refresh token, if there is one. */
    fun resume() = scope.launch {
        val account = prefs.getString(KEY_ACCOUNT, null) ?: return@launch
        val token = prefs.getString(KEY_TOKEN, null) ?: return@launch
        try {
            ensureConnected()
            logOn(account, token)
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "Could not reach Steam")
        }
    }

    private fun logOn(account: String, refreshToken: String) {
        _state.value = State.LoggingOn
        user.logOn(LogOnDetails().apply {
            username = account
            accessToken = refreshToken
            shouldRememberPassword = true
        })
    }

    private fun onLoggedOn(cb: LoggedOnCallback) {
        if (cb.result != EResult.OK) {
            if (cb.result == EResult.AccessDenied || cb.result == EResult.Expired) signOut()
            Log.w(TAG, "logon refused: ${cb.result} / ${cb.extendedResult}")
            _state.value = State.Failed("Steam refused sign-in: ${cb.result}")
            return
        }
        scope.launch { renewRefreshToken() }
        scope.launch {
            // One retry for a network hiccup. If it still fails, keep what the last good
            // check found: an empty answer here would otherwise wipe the saved DLC list.
            val owned = checkOwnership() ?: run { delay(3_000); checkOwnership() }
            val account = prefs.getString(KEY_ACCOUNT, "")!!
            if (owned == null) {
                val dlc = cachedOwnedDlc.toSet()
                Log.w(TAG, "ownership check failed; keeping the saved result")
                _state.value = State.LoggedIn(account, prefs.getBoolean(KEY_OWNS_GAME, true), dlc)
                return@launch
            }
            Log.i(TAG, "owned of interest: $owned")
            val dlc = owned intersect BROTATO_DLC_IDS
            // Remembered so DLC still works when playing offline.
            prefs.edit()
                .putStringSet(KEY_DLC, dlc.map { it.toString() }.toSet())
                .putBoolean(KEY_OWNS_GAME, BROTATO_APP_ID in owned)
                .apply()
            _state.value = State.LoggedIn(account, BROTATO_APP_ID in owned, dlc)
        }
    }

    private suspend fun checkOwnership(): Set<Int>? = runCatching {
        Ownership.ownedApps(this@SteamSession, BROTATO_DLC_IDS + BROTATO_APP_ID)
    }.onFailure { Log.e(TAG, "Ownership check failed", it) }.getOrNull()

    /**
     * Steam refresh tokens expire (about 200 days after the QR sign-in). Ask Steam for a
     * fresh one on every online sign-in; it hands one out when the current token is getting
     * old, so the sign-in lasts as long as the launcher goes online now and then.
     */
    private suspend fun renewRefreshToken() {
        val token = prefs.getString(KEY_TOKEN, null) ?: return
        runCatching {
            val result = client.authentication.generateAccessTokenForApp(client.steamID!!, token, true).await()
            val renewed = result.refreshToken
            if (!renewed.isNullOrEmpty() && renewed != token) {
                prefs.edit().putString(KEY_TOKEN, renewed).apply()
                Log.i(TAG, "refresh token renewed; now valid until ${tokenExpiry(renewed)}")
            } else {
                Log.i(TAG, "refresh token still current; valid until ${tokenExpiry(token)}")
            }
        }.onFailure { Log.w(TAG, "refresh token renewal failed (keeping the current one)", it) }
    }

    /** The token's expiry date, read from its JWT payload (the date only; never log the token). */
    private fun tokenExpiry(token: String): String = runCatching {
        val payload = token.split('.')[1]
        val json = String(android.util.Base64.decode(payload, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP))
        val exp = org.json.JSONObject(json).getLong("exp")
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(exp * 1000))
    }.getOrDefault("unknown")

    fun signOut() {
        prefs.edit().clear().apply()
        runCatching { user.logOff() }
        _state.value = State.Disconnected
    }

    private companion object {
        const val TAG = "TwiceBaked.Steam"
        const val KEY_ACCOUNT = "account"
        const val KEY_TOKEN = "refresh_token"
        const val KEY_DLC = "owned_dlc"
        const val KEY_OWNS_GAME = "owns_brotato"
    }
}
