package com.solutions5060.aria.ui.components

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.ShortNumberInfo
import com.solutions5060.aria.pbx.DialCountry

/**
 * Numbers as people read them. Pure: the default country is a parameter.
 *
 * Formatting is display only. What is dialed is [sanitize]d typing (digits plus a
 * leading "+", "*" and "#"), never a formatted or country-completed string: the PBX's
 * numbering plan normalizes, and forcing "+1" on anything would break extension dialing.
 * Extensions, star codes, short codes and anything that is not a phone number are
 * returned untouched.
 */
object PhoneFormat {

    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    /** Fewest digits a national number is formatted from; shorter strings are extensions or short codes. */
    private const val MIN_NATIONAL_DIGITS = 7

    /** What is dialed for [raw]: digits, a leading "+", and "*" / "#"; spaces, dashes, dots and parentheses go. */
    fun sanitize(raw: String): String {
        val sb = StringBuilder()
        for (c in raw.trim()) {
            when {
                c in '0'..'9' || c == '*' || c == '#' -> sb.append(c)
                c == '+' && sb.isEmpty() -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** True for a string that is only a phone number's characters, with no star code or letters. */
    private fun isNumberLike(s: String) = s.isNotEmpty() && s.all { it in '0'..'9' || it in " -().+" } &&
        s.indexOf('+').let { it <= 0 }

    /**
     * The dialer's display of what has been typed, as the number grows: "(800) 444-4444",
     * "+44 20 7946 0958". Anything starting with or holding "*" or "#", and national strings
     * under seven digits, stay as typed.
     */
    fun asYouType(typed: String, country: String): String {
        val s = sanitize(typed)
        if (s.isEmpty() || s.any { it == '*' || it == '#' }) return typed
        val international = s.startsWith("+")
        if (!international && s.length < MIN_NATIONAL_DIGITS) return s
        if (international && s.length < 2) return s
        val formatter = util.getAsYouTypeFormatter(if (international) "ZZ" else regionOrDefault(country))
        var out = ""
        for (c in s) out = formatter.inputDigit(c)
        // A formatter that dropped or added a digit is not trusted with what is dialed.
        return if (digitsOnly(out) == digitsOnly(s)) out else s
    }

    /**
     * "+1 (800) 444-4444" when [typed] is a valid national number of [country]: a hint of what
     * the number is, shown beneath the typed one. Null otherwise (extensions, star codes,
     * already-international numbers, invalid numbers).
     */
    fun hint(typed: String, country: String): String? {
        val s = sanitize(typed)
        if (s.startsWith("+") || s.any { it == '*' || it == '#' } || s.length < MIN_NATIONAL_DIGITS) return null
        val region = regionOrDefault(country)
        val number = parse(s, region) ?: return null
        if (!util.isValidNumberForRegion(number, region)) return null
        // NANP reads "+1 (800) 444-4444"; elsewhere the national form carries a trunk prefix ("020"), so use the international one.
        if (number.countryCode != 1) return util.format(number, PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL)
        return "+1 " + util.format(number, PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
    }

    /**
     * A number in a list: national format in [country], international elsewhere. Extensions,
     * names, star codes, short codes and invalid numbers come back as they are; a NANP number
     * of the right shape is formatted even when its area code is not in the metadata.
     */
    fun display(number: String, country: String = DialCountry.state.value): String {
        if (!isNumberLike(number)) return number
        val s = sanitize(number)
        val international = s.startsWith("+")
        if (s.filter { it.isDigit() }.length < MIN_NATIONAL_DIGITS) return number
        val region = regionOrDefault(country)
        val parsed = parse(s, if (international) null else region) ?: return number
        val home = when {
            util.isValidNumber(parsed) -> util.getRegionCodeForNumber(parsed) == region
            // A well-formed NANP number in an area code the metadata does not list (a new overlay, or the
            // fictional 555 numbers of samples) still reads "(555) 201-4410", as the dialer shows it typed.
            isNanpShaped(parsed) -> util.getCountryCodeForRegion(region) == NANP_COUNTRY_CODE
            else -> return number
        }
        return util.format(
            parsed,
            if (home) PhoneNumberUtil.PhoneNumberFormat.NATIONAL else PhoneNumberUtil.PhoneNumberFormat.INTERNATIONAL,
        )
    }

    private const val NANP_COUNTRY_CODE = 1

    /** NXX-NXX-XXXX: area code and exchange each start with 2-9. */
    private val NANP_NATIONAL = Regex("[2-9]\\d{2}[2-9]\\d{6}")

    private fun isNanpShaped(number: com.google.i18n.phonenumbers.Phonenumber.PhoneNumber) =
        number.countryCode == NANP_COUNTRY_CODE && !number.hasExtension() &&
            NANP_NATIONAL.matches(util.getNationalSignificantNumber(number))

    /** Numbers that are never rewritten, whatever country is picked. */
    private val EMERGENCY = setOf("911", "112", "999", "000")

    /**
     * What to dial for [typed], as the desktop's `formatDialNumber` does with its country
     * setting: a national number that is valid in the country the person [picked] is dialed
     * as E.164 with the "+", anything else as typed. Without a pick the PBX's numbering plan
     * decides, as before. Extensions, star codes, anything under seven digits, "+" numbers and
     * emergency numbers (for the picked and the [pbx] country alike) are never rewritten.
     * The "+" stays: the PBX reads a bare "442079460958" in the company's own plan and finds it
     * malformed, but "+442079460958" is a UK number wherever the company is. (The desktop drops it.)
     */
    fun dialNumber(typed: String, picked: String?, pbx: String = DialCountry.FALLBACK): String {
        val s = sanitize(typed)
        if (picked == null || s.isEmpty() || s.startsWith("+") || s.any { it == '*' || it == '#' }) return typed
        if (s.length < MIN_NATIONAL_DIGITS || isEmergency(s, picked) || isEmergency(s, pbx)) return typed
        val region = regionOrDefault(picked)
        val number = parse(s, region) ?: return typed
        if (!util.isValidNumberForRegion(number, region)) return typed
        return util.format(number, PhoneNumberUtil.PhoneNumberFormat.E164)
    }

    private fun isEmergency(digits: String, region: String): Boolean =
        digits in EMERGENCY || ShortNumberInfo.getInstance().isEmergencyNumber(digits, region.uppercase())

    private fun parse(s: String, region: String?) = try {
        util.parse(s, region)
    } catch (_: NumberParseException) {
        null
    }

    private fun regionOrDefault(country: String): String {
        val c = country.trim().uppercase()
        return if (c in util.supportedRegions) c else DialCountry.FALLBACK
    }

    private fun digitsOnly(s: String) = s.filter { it.isDigit() }
}
