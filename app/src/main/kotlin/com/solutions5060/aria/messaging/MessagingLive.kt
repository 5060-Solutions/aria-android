package com.solutions5060.aria.messaging

import android.content.Context
import android.util.Log
import com.solutions5060.aria.AppScope
import com.solutions5060.aria.events.EventStream
import com.solutions5060.aria.events.OkHttpEventConnection
import com.solutions5060.aria.pbx.StoredPbxAuth
import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.shareIn

/**
 * Live refresh: the `sms_received` events of `/api/v1/ws`. A seat that is not
 * an admin receives only the events for the numbers assigned to it. The flow
 * shares the app's one event socket ([EventSocket]), held while it is
 * collected (the screens collect it only while the app is in the foreground).
 * An event carries ids only; the screens fetch what changed through the API,
 * which checks access again.
 */
object MessagingLive {

    fun events(context: Context): Flow<SmsEvent> = EventSocket.texts(context).mapNotNull { MessagingJson.smsEvent(it) }
}

/**
 * The raw text frames of `/api/v1/ws`, for every feature that reads an event
 * (texts, call moves, Hold for me). One socket for the app, shared by every
 * collector and held while any collects (a few seconds after the last stops,
 * so a screen change does not reopen it). [EventStream] decides when it may
 * log in again.
 */
object EventSocket {

    private const val TAG = "EventSocket"
    private const val LINGER_MS = 5_000L

    @Volatile
    private var shared: Flow<String>? = null

    private val _reconnects = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Emits each time the socket opens again after a drop while it is held:
     * the events sent meanwhile are lost, so state they keep current is
     * refetched (the company directory).
     */
    val reconnects: SharedFlow<Unit> = _reconnects.asSharedFlow()

    fun texts(context: Context): Flow<String> = shared ?: synchronized(this) {
        shared ?: run {
            val auth = StoredPbxAuth(context.applicationContext)
            EventStream(
                auth = auth,
                connection = OkHttpEventConnection { PbxApiClient(auth.apiUrl()) },
                log = { Log.w(TAG, it) },
                onReconnect = { _reconnects.tryEmit(Unit) },
            ).texts()
                .flowOn(Dispatchers.IO)
                .shareIn(AppScope.scope, SharingStarted.WhileSubscribed(LINGER_MS))
                .also { shared = it }
        }
    }
}
