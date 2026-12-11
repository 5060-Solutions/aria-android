package com.solutions5060.aria.directory

import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.solutions5060.aria.ui.components.PhoneFormat
import org.json.JSONArray
import org.json.JSONObject

/** What a directory entry is: a person, or a group that rings several (shown apart from people). */
enum class DirectoryKind(val wire: String) {
    PERSON("person"),
    RING_GROUP("ring_group"),
    QUEUE("queue"),
    CONFERENCE("conference"),
    ;

    val isGroup: Boolean get() = this != PERSON

    companion object {
        /** An unknown kind from a newer PBX reads as a group: it is never mistaken for a person. */
        fun of(wire: String?): DirectoryKind = entries.firstOrNull { it.wire == wire } ?: RING_GROUP
    }
}

/** An entry's photo: the PBX-relative URL and a hash that changes when the photo does. Groups have none. */
data class DirectoryPhoto(val url: String, val etag: String)

/** One extension of the company, as `GET /api/v1/me/directory` lists it. */
data class DirectoryEntry(
    val extensionId: String,
    /** The extension number, dialed as it is. */
    val number: String,
    val displayName: String,
    val title: String? = null,
    val department: String? = null,
    val photo: DirectoryPhoto? = null,
    /** Company numbers (E.164) routed straight to this extension; may be empty. */
    val numbers: List<String> = emptyList(),
    val kind: DirectoryKind = DirectoryKind.PERSON,
) {
    /** "Sales Director · Sales", or null when neither is set. */
    val role: String?
        get() = listOfNotNull(title?.ifBlank { null }, department?.ifBlank { null }).joinToString(" · ").ifEmpty { null }
}

/** The whole directory and the `version` it was served at (its ETag, unquoted). */
data class DirectorySnapshot(val version: String?, val people: List<DirectoryEntry>)

object DirectoryJson {

    /** The body of `GET /api/v1/me/directory`. Entries without an id, number or name are skipped. */
    fun parse(body: String): DirectorySnapshot {
        val root = JSONObject(body)
        val list = root.optJSONArray("people") ?: JSONArray()
        val people = buildList {
            for (i in 0 until list.length()) {
                val j = list.optJSONObject(i) ?: continue
                entry(j)?.let(::add)
            }
        }
        return DirectorySnapshot(root.optString("version", "").ifEmpty { null }, people)
    }

    private fun entry(j: JSONObject): DirectoryEntry? {
        val id = j.optString("extension_id", "").ifEmpty { return null }
        val number = j.optString("number", "").ifEmpty { return null }
        val kind = DirectoryKind.of(j.optString("kind", "person"))
        val photo = j.optJSONObject("photo")?.let { p ->
            val url = p.optString("url", "").ifEmpty { null }
            url?.let { DirectoryPhoto(it, p.optString("etag", "")) }
        }
        val numbers = j.optJSONArray("numbers")?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it, "").ifEmpty { null } }
        }.orEmpty()
        return DirectoryEntry(
            extensionId = id,
            number = number,
            displayName = j.optString("display_name", "").ifBlank { number },
            title = j.optNullableString("title"),
            department = j.optNullableString("department"),
            photo = if (kind.isGroup) null else photo,
            numbers = numbers,
            kind = kind,
        )
    }

    /** The cached form, read back by [parse]. */
    fun toJson(snapshot: DirectorySnapshot): String {
        val people = JSONArray()
        snapshot.people.forEach { e ->
            people.put(
                JSONObject()
                    .put("extension_id", e.extensionId)
                    .put("number", e.number)
                    .put("display_name", e.displayName)
                    .put("title", e.title ?: JSONObject.NULL)
                    .put("department", e.department ?: JSONObject.NULL)
                    .put("photo", e.photo?.let { JSONObject().put("url", it.url).put("etag", it.etag) } ?: JSONObject.NULL)
                    .put("numbers", JSONArray(e.numbers))
                    .put("kind", e.kind.wire),
            )
        }
        return JSONObject().put("version", snapshot.version ?: JSONObject.NULL).put("people", people).toString()
    }

    /**
     * The new version a `directory.changed` event frame carries ("" when it names none), or null for any
     * other frame. The socket's envelope is `{"type": …, …}`; the snake-case spelling is accepted too.
     */
    fun changedEvent(frame: String): String? = try {
        val j = JSONObject(frame)
        when (j.optString("type")) {
            "directory.changed", "directory_changed" -> j.optString("version", "")
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key, "").ifBlank { null }
}

/**
 * Caller ID from the directory: a number matches an entry's extension `number` exactly, or one of its
 * `numbers` once both are in E.164 (a national number is read in the [country] numbers are read in).
 */
class DirectoryIndex(people: List<DirectoryEntry>, private val country: String) {

    // Before the maps below: building them reads it.
    private val countryCode: Int? = PhoneNumberUtil.getInstance().getCountryCodeForRegion(country.uppercase()).takeIf { it > 0 }

    private val byExtension: Map<String, DirectoryEntry> =
        people.associateBy { PhoneFormat.sanitize(it.number) }.filterKeys { it.isNotEmpty() }

    private val byE164: Map<String, DirectoryEntry> = buildMap {
        people.forEach { e -> e.numbers.forEach { n -> candidates(n).firstOrNull()?.let { putIfAbsent(it, e) } } }
    }

    /** The entry [remote] (a SIP URI, `tel:` URI or dialed string) belongs to, or null. */
    fun match(remote: String): DirectoryEntry? {
        val user = userPart(remote) ?: return null
        val s = PhoneFormat.sanitize(user)
        if (s.isEmpty()) return null
        byExtension[s]?.let { return it }
        return candidates(s).firstNotNullOfOrNull { byE164[it] }
    }

    /** The E.164 forms [number] may stand for, the likeliest first; none for short codes and star codes. */
    private fun candidates(number: String): List<String> {
        val s = PhoneFormat.sanitize(number)
        if (s.any { it == '*' || it == '#' }) return emptyList()
        val digits = s.removePrefix("+")
        if (digits.length < MIN_DIGITS) return emptyList()
        if (s.startsWith("+")) return listOf(s)
        return buildList {
            // A valid national number of the company's country ("(800) 444-4444").
            PhoneFormat.dialNumber(s, picked = country, pbx = country).takeIf { it.startsWith("+") }?.let(::add)
            // Any national number of that country, without its trunk "0" ("5552014410" in the US).
            countryCode?.let { add("+$it" + digits.removePrefix("0")) }
            // An international number sent without its "+" ("15552014410", "442079460958").
            add("+$digits")
        }.distinct()
    }

    companion object {
        private const val MIN_DIGITS = 7

        /** The user part of a SIP or tel URI (or the string itself), without display name or parameters. */
        fun userPart(remote: String): String? {
            var s = remote.trim()
            val lt = s.indexOf('<')
            if (lt >= 0) s = s.substring(lt + 1).substringBefore('>')
            s = s.removePrefix("sips:").removePrefix("sip:").removePrefix("tel:")
            return s.substringBefore('@').substringBefore(';').ifBlank { null }
        }
    }
}

/** The watch's Company list: people then groups, each by name. */
object CompanySearchWatch {
    fun split(entries: List<DirectoryEntry>): Pair<List<DirectoryEntry>, List<DirectoryEntry>> {
        val sorted = entries.sortedWith(compareBy<DirectoryEntry> { it.displayName.lowercase() }.thenBy { it.number })
        return sorted.filter { !it.kind.isGroup } to sorted.filter { it.kind.isGroup }
    }
}
