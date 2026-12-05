package com.solutions5060.aria.wear.voicemail

import com.solutions5060.aria.pbx.PbxAuth
import com.solutions5060.aria.pbx.withAuth
import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.voicemail.VoicemailJson
import com.solutions5060.aria.voicemail.VoicemailMessage

/** The extension has no voicemail box on the PBX. */
class NoVoicemailBoxException : Exception("No voicemail box is set up for this extension.")

/**
 * The watch's voicemail through the PBX REST API, with the extension JWT renewed once on a 401.
 * Every method blocks on the network and must run off the main thread. The box id is looked
 * up once per instance.
 */
class WatchVoicemailRepository(private val api: PbxApiClient, private val auth: PbxAuth) {

    private var boxId: String? = null

    fun messages(): List<VoicemailMessage> = auth.withAuth { jwt ->
        VoicemailJson.parseMessages(api.voicemailMessages(jwt, box(jwt)))
    }

    fun unreadCount(): Int = messages().count { !it.read }

    fun markRead(messageId: String) = auth.withAuth { jwt -> api.markVoicemailRead(jwt, messageId) }

    fun delete(messageId: String) = auth.withAuth { jwt -> api.deleteVoicemail(jwt, messageId) }

    /** A URL the media player can stream from. It carries the short-lived grant token only, never the JWT. */
    fun audioUrl(messageId: String): String = auth.withAuth { jwt ->
        api.voicemailAudioUrl(messageId, VoicemailJson.parseGrantToken(api.voicemailAudioGrant(jwt, messageId)))
    }

    private fun box(jwt: String): String {
        boxId?.let { return it }
        val id = try {
            VoicemailJson.parseBoxId(api.voicemailBox(jwt, auth.extensionId()))
        } catch (e: PbxApiClient.HttpException) {
            if (e.code == 404) throw NoVoicemailBoxException()
            throw e
        }
        boxId = id
        return id
    }
}

/** Who a voicemail can be called back on; pure so the rule is pinned by a test. */
object VoicemailCallBack {
    private val UNDIALABLE = setOf("anonymous", "unknown", "restricted", "private", "unavailable")

    /** The number to hand to the Talk on route, or null when the caller hid or the PBX lost the number. */
    fun target(callerId: String): String? {
        val user = VoicemailJson.displayCaller(callerId).trim()
        return user.takeUnless { it.isEmpty() || it.lowercase() in UNDIALABLE }
    }
}
