package com.solutions5060.aria.pbx

import com.solutions5060.aria.service.PbxApiClient

/**
 * The user's PBX session: the extension JWT from `extension-login`, which
 * expires after 24 h. Repositories run requests through [withAuth], which
 * logs in again once on a 401 and retries.
 */
interface PbxAuth {
    /** The saved JWT, or null when there is none yet. */
    fun savedJwt(): String?

    /** Logs in again with the saved account and returns the new JWT. */
    fun relogin(): String

    /** The extension's id (a UUID, not its number), from the login. */
    fun extensionId(): String

    /** The tenant's id, from the login; older PBX releases need it on new forwards. */
    fun tenantId(): String?
}

/** Runs [block] with a JWT, renewing it once if the PBX answers 401. */
fun <T> PbxAuth.withAuth(block: (jwt: String) -> T): T {
    savedJwt()?.let { jwt ->
        try {
            return block(jwt)
        } catch (e: PbxApiClient.HttpException) {
            if (e.code != 401) throw e
        }
    }
    return block(relogin())
}
