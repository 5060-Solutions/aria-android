package com.solutions5060.aria.provisioning

/**
 * Signalling is encrypted unless the provisioning code explicitly asks for
 * something else: a QR without a transport gets TLS, not cleartext UDP.
 */
const val DEFAULT_SIP_TRANSPORT = "tls"

/** The transports this client actually implements. Anything else is a provisioning error, not a reason to fall back. */
val ALLOWED_SIP_TRANSPORTS = setOf("udp", "tcp", "tls")

/** The conventional SIP port for [transport] (5061 for TLS, 5060 otherwise). */
fun defaultSipPort(transport: String): Int = if (transport.equals("tls", ignoreCase = true)) 5061 else 5060
