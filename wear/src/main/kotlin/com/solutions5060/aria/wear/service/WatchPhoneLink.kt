package com.solutions5060.aria.wear.service

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.watch.WatchPaths

/** Messages to the paired phone over the Data Layer. All calls block: never use them on the main thread. */
internal object WatchPhoneLink {
    /** The phone that has Aria installed, nearest first; null when none is reachable. */
    fun phoneNodeId(context: Context): String? {
        val info = Tasks.await(
            Wearable.getCapabilityClient(context)
                .getCapability(WatchPaths.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE),
        )
        return (info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull())?.id
    }

    fun send(context: Context, nodeId: String, path: String, bytes: ByteArray) {
        Tasks.await(Wearable.getMessageClient(context).sendMessage(nodeId, path, bytes))
    }
}
