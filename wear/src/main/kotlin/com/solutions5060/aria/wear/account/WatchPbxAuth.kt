package com.solutions5060.aria.wear.account

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.service.PbxApiClient

/** The saved account can no longer sign in: it must be set up again from the phone. */
class NeedsPairingException(message: String) : Exception(message)

/**
 * [PbxAuth] over the watch's account. A refused login (wrong password, a
 * second factor, an account that is gone) is final: [onNeedsPairing] runs once
 * and [NeedsPairingException] is thrown, with no retry loop.
 */
class WatchPbxAuth(
    private val session: WatchSession,
    private val client: () -> PbxApiClient,
    private val onNeedsPairing: () -> Unit,
) : PbxAuth {

    override fun savedJwt(): String? = session.jwt()

    override fun relogin(): String {
        val account = session.account() ?: throw needsPairing("No account on this watch")
        val login = try {
            client().extensionLogin(account.extension, account.sipPassword, account.tenantDomain)
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 401 || e.code == 403) throw needsPairing("The PBX refused the sign-in (${e.code})")
            throw e
        }
        session.saveLogin(login)
        return login.jwt
    }

    override fun extensionId(): String {
        session.extensionId()?.let { return it }
        relogin()
        return session.extensionId() ?: throw IllegalStateException("No extension")
    }

    override fun tenantId(): String? = session.tenantId()

    private fun needsPairing(message: String): NeedsPairingException {
        onNeedsPairing()
        return NeedsPairingException(message)
    }
}
