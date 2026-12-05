package com.solutions5060.aria.wear.messages

import com.solutions5060.aria.service.PbxApiClient

/**
 * Why a send failed, as the PBX said it; empty when it gave no reason (or the failure was not the
 * PBX's), and the screen words that in the user's language.
 */
internal fun notSentReason(e: Exception): String =
    if (e is PbxApiClient.HttpException && e.message != "HTTP ${e.code}") e.message.orEmpty() else ""
