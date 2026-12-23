package com.solutions5060.aria.watch

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** The Data Layer through Google Play services. */
class GmsWatchLink(context: Context) : WatchLink {
    private val appContext = context.applicationContext

    // The pairing timeout starts after send returns. Limit discovery and each delivery as well.
    private suspend fun <T> Task<T>.await(): T = withContext(Dispatchers.IO) {
        Tasks.await(this@await, 4, TimeUnit.SECONDS)
    }

    private suspend fun reachable() = Wearable.getCapabilityClient(appContext)
        .getCapability(WatchPaths.CAPABILITY_WATCH, CapabilityClient.FILTER_REACHABLE)
        .await()
        .nodes

    override suspend fun watchNode(): WatchNode? {
        val nodes = reachable()
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return null
        return WatchNode(node.id, node.displayName)
    }

    /** Every connected watch, whether or not it has Aria. */
    suspend fun connectedNodes(): List<WatchNode> =
        Wearable.getNodeClient(appContext).connectedNodes.await().map { WatchNode(it.id, it.displayName) }

    override suspend fun reachableNodes(): List<WatchNode> = reachable().map { WatchNode(it.id, it.displayName) }

    override suspend fun send(nodeId: String, path: String, bytes: ByteArray) {
        Wearable.getMessageClient(appContext).sendMessage(nodeId, path, bytes).await()
    }

    override suspend fun putState(state: WatchPairingState) {
        val request = PutDataRequest.create(WatchPaths.PAIRING_STATE)
            .setData(state.toBytes())
            .setUrgent()
        Wearable.getDataClient(appContext).putDataItem(request).await()
    }
}
