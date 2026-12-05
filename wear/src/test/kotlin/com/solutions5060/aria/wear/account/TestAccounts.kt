package com.solutions5060.aria.wear.account

import com.solutions5060.aria.watch.WatchAccountPayload

internal fun testPayload(
    generation: Long = 100,
    extension: String = "101",
    sipDomain: String = "pbx.example.com",
) = WatchAccountPayload(
    version = WatchAccountPayload.VERSION,
    generation = generation,
    apiUrl = "https://api.example.com",
    tenantDomain = "tenant.example.com",
    extension = extension,
    sipPassword = "s3cret",
    sipDomain = sipDomain,
    sipRegistrar = null,
    sipTransport = "tls",
    sipPort = 5061,
    displayName = "Alex",
    gatewayUrl = null,
    voicemailAccess = null,
)

internal fun testStore(payload: WatchAccountPayload? = testPayload()) =
    WatchAccountStore(MapKeyValueStore(), MapKeyValueStore()).also { store -> payload?.let(store::save) }
