package com.solutions5060.aria.wear.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.solutions5060.aria.watch.WatchPaths
import com.solutions5060.aria.wear.account.SetupPhone
import java.util.concurrent.TimeUnit

/** Messages to the paired phone over the Data Layer. All calls block: never use them on the main thread. */
internal object WatchPhoneLink {
    private const val TIMEOUT_SECONDS = 4L

    /** Capability discovery alone cannot distinguish a disconnected phone from an old install. */
    fun findSetupPhone(context: Context): SetupPhone? {
        phoneNodeId(context)?.let { return SetupPhone(it, supportsSetup = true) }
        val nodes = Tasks.await(
            Wearable.getNodeClient(context).connectedNodes, TIMEOUT_SECONDS, TimeUnit.SECONDS,
        )
        // If several non-advertising nodes are visible, never guess between them.
        val phone = nodes.filter { it.isNearby }.singleOrNull() ?: nodes.singleOrNull() ?: return null
        return SetupPhone(phone.id, supportsSetup = false)
    }

    /** Called only while the setup screen is visible. Installation may finish on the other device. */
    fun onPhoneAppChanged(context: Context, refresh: () -> Unit): () -> Unit {
        val client = Wearable.getCapabilityClient(context)
        val listener = CapabilityClient.OnCapabilityChangedListener { refresh() }
        client.addListener(listener, WatchPaths.CAPABILITY_PHONE)
        return { client.removeListener(listener) }
    }

    fun openPhoneListing(context: Context, nodeId: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + context.packageName))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        RemoteActivityHelper(context).startRemoteActivity(intent, nodeId)
            .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    /** The phone that has Aria installed, nearest first; null when none is reachable. */
    fun phoneNodeId(context: Context): String? {
        val info = Tasks.await(
            Wearable.getCapabilityClient(context)
                .getCapability(WatchPaths.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE),
            TIMEOUT_SECONDS, TimeUnit.SECONDS,
        )
        return (info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull())?.id
    }

    fun send(context: Context, nodeId: String, path: String, bytes: ByteArray) {
        Tasks.await(
            Wearable.getMessageClient(context).sendMessage(nodeId, path, bytes), TIMEOUT_SECONDS, TimeUnit.SECONDS,
        )
    }
}
