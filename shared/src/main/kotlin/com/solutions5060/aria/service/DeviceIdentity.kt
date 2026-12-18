package com.solutions5060.aria.service

import android.content.Context
import android.os.Build

/**
 * What the app tells the PBX and the push gateway about the device, so an
 * administrator's device list shows a model and an app version instead of a
 * bare platform name. Never the name the user gave the device ("Josh's
 * Pixel"): that is personal data, and company administrators read this label.
 *
 * [model] and [appVersion] are already sanitized by [sanitize] and are null
 * when nothing usable is left; a null field is omitted from the request.
 */
data class DeviceIdentity(val model: String?, val appVersion: String?) {

    companion object {
        /** The gateway's limit for `device_model` and `app_version`; inside the PBX's 100 for `device_name`. */
        const val GATEWAY_MAX = 64

        /** The PBX's limit for `app_version` (VARCHAR(20)). */
        const val PBX_VERSION_MAX = 20

        /** The characters the gateway rejects although they are printable ASCII. */
        private const val FORBIDDEN = "();,"

        /**
         * A value the gateway accepts: every character outside printable ASCII
         * (0x20-0x7E) or in `( ) ; ,` becomes a space, runs of spaces collapse,
         * the ends are trimmed and the result is cut to [maxLength] (and
         * trimmed again). Null when nothing is left.
         */
        fun sanitize(raw: String?, maxLength: Int = GATEWAY_MAX): String? {
            if (raw == null) return null
            val replaced = buildString(raw.length) {
                for (c in raw) {
                    append(if (c.code in 0x20..0x7E && c !in FORBIDDEN) c else ' ')
                }
            }
            val collapsed = replaced.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            return collapsed.take(maxLength).trim().ifEmpty { null }
        }

        /**
         * The name a person would recognize, from the build's manufacturer and
         * model: the model alone when it already starts with the manufacturer
         * ("Pixel 8 Pro" by Google stays "Google Pixel 8 Pro"; "HTC One" by HTC
         * stays "HTC One"), otherwise the manufacturer (first letter capitalized)
         * then the model. Android offers no marketing name offline, so a Samsung
         * phone reads "Samsung SM-S918B".
         */
        fun modelName(manufacturer: String?, model: String?): String? {
            val maker = sanitize(manufacturer)
            val name = sanitize(model)
            return when {
                name == null -> maker
                maker == null -> name
                name.startsWith(maker, ignoreCase = true) -> name
                else -> sanitize("${maker.replaceFirstChar { it.uppercase() }} $name")
            }
        }

        /** [model] and [appVersion] as given, sanitized for the PBX's and the gateway's limits. */
        fun of(model: String?, appVersion: String?) = DeviceIdentity(
            model = sanitize(model, GATEWAY_MAX),
            appVersion = sanitize(appVersion, PBX_VERSION_MAX),
        )

        /** This device and this app's `versionName`. */
        fun current(context: Context): DeviceIdentity {
            val version = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            } catch (_: Exception) {
                null
            }
            return of(modelName(Build.MANUFACTURER, Build.MODEL), version)
        }
    }
}
