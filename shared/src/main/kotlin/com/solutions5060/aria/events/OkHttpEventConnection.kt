package com.solutions5060.aria.events

import com.solutions5060.aria.service.PbxApiClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** [EventConnection] over OkHttp, to the PBX [api] returns (read per connection, so a new account is followed). */
class OkHttpEventConnection(private val api: () -> PbxApiClient) : EventConnection {

    override suspend fun run(jwt: String, onOpen: () -> Unit, onText: suspend (String) -> Unit): Int {
        val client = api()
        val frames = Channel<String>(Channel.UNLIMITED)
        val ended = CompletableDeferred<Int>()
        fun end(code: Int) {
            ended.complete(code)
            frames.close()
        }
        val socket = client.socketClient().newWebSocket(
            client.eventSocketRequest(jwt),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = onOpen()

                override fun onMessage(webSocket: WebSocket, text: String) {
                    frames.trySend(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    end(code)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(code)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                    end(response?.code ?: -1)
            },
        )
        try {
            for (text in frames) onText(text)
            return ended.await()
        } finally {
            socket.cancel()
        }
    }
}
