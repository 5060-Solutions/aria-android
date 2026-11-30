package com.solutions5060.aria.ui.components

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

/**
 * Country flags for numbers, as the desktop softphone shows them: the emoji flag (a pair of
 * regional-indicator symbols) of the country a number belongs to. Pure; display only, it never
 * changes what is dialed.
 */
object CountryFlags {

    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    private const val REGIONAL_INDICATOR_BASE = 127397
    private const val MIN_NATIONAL_DIGITS = 7

    /** libphonenumber's answers for "no country": unknown (ZZ) and the non-geographic codes (+800, +882...). */
    private fun isCountry(region: String?): Boolean = region != null && region != "ZZ" && region != "001"

    /** The countries listed first in the picker, as on the desktop. */
    val popular = listOf("US", "GB", "CA", "AU", "DE", "FR", "ES", "IT", "JP", "CN", "IN", "BR", "MX")

    /** The emoji flag for a two-letter region code; empty for anything else. */
    fun flag(region: String?): String {
        val code = region?.trim()?.uppercase() ?: return ""
        if (code.length != 2 || !code.all { it in 'A'..'Z' }) return ""
        return String(Character.toChars(REGIONAL_INDICATOR_BASE + code[0].code)) +
            String(Character.toChars(REGIONAL_INDICATOR_BASE + code[1].code))
    }

    /** The calling code of [region] without the plus ("1", "44"); null for an unknown region. */
    fun callingCode(region: String): String? =
        region.uppercase().takeIf { it in util.supportedRegions }
            ?.let { util.getCountryCodeForRegion(it).toString() }

    /** The country's name in the device's language, else the code. */
    fun name(region: String, locale: Locale = Locale.getDefault()): String =
        Locale("", region).getDisplayCountry(locale).ifBlank { region }

    /** Every region the number library knows: [popular] first, the rest by name. */
    fun all(locale: Locale = Locale.getDefault()): List<String> {
        val supported = util.supportedRegions
        val rest = supported.filter { it !in popular && it.length == 2 && it.all { c -> c in 'A'..'Z' } }
            .sortedBy { name(it, locale) }
        return popular.filter { it in supported } + rest
    }

    /** The picker's search: by name, region code or calling code ("44", "+44"). */
    fun matches(region: String, query: String, locale: Locale = Locale.getDefault()): Boolean {
        val q = query.trim().removePrefix("+").lowercase()
        if (q.isEmpty()) return true
        return name(region, locale).lowercase().contains(q) ||
            region.lowercase() == q ||
            callingCode(region)?.startsWith(q) == true
    }

    /**
     * The country a number being typed belongs to, for the dialer: a "+" number by its calling
     * code (longest first, as typed), a national number by parsing it in [default]; [default]
     * when neither says.
     */
    fun forTyped(typed: String, default: String): String {
        val s = PhoneFormat.sanitize(typed)
        if (s.isEmpty() || s.any { it == '*' || it == '#' }) return default
        if (s.startsWith("+")) {
            val digits = s.drop(1)
            parse(s, null)?.takeIf { util.isValidNumber(it) }?.let { util.getRegionCodeForNumber(it) }
                ?.takeIf { isCountry(it) }?.let { return it }
            for (len in 3 downTo 1) {
                if (digits.length < len) continue
                val code = digits.take(len).toInt()
                val region = util.getRegionCodeForCountryCode(code)
                if (isCountry(region)) return region
            }
            return default
        }
        if (s.length < 3) return default
        val region = if (default in util.supportedRegions) default else "US"
        return parse(s, region)?.takeIf { util.isValidNumber(it) }
            ?.let { util.getRegionCodeForNumber(it) }?.takeIf { isCountry(it) } ?: default
    }

    /**
     * The country of a number in a list (history), only when it is a valid number: an extension,
     * a star code, a short code or a name has none, and keeps its initials.
     */
    fun forNumber(number: String, default: String): String? {
        val s = PhoneFormat.sanitize(number)
        if (s.isEmpty() || s.any { it == '*' || it == '#' }) return null
        if (number.any { it.isLetter() } || s.count { it.isDigit() } < MIN_NATIONAL_DIGITS) return null
        val region = if (default in util.supportedRegions) default else "US"
        val parsed = parse(s, if (s.startsWith("+")) null else region) ?: return null
        if (!util.isValidNumber(parsed)) return null
        return util.getRegionCodeForNumber(parsed)?.takeIf { isCountry(it) }
    }

    private fun parse(s: String, region: String?) = try {
        util.parse(s, region)
    } catch (_: NumberParseException) {
        null
    }
}
