package com.solutions5060.aria.wear.account

/** An in-memory [KeyValueStore] for JVM tests. */
internal class MapKeyValueStore : KeyValueStore {
    val map = mutableMapOf<String, Any>()

    override fun getString(key: String): String? = map[key] as? String

    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }

    override fun getLong(key: String): Long? = map[key] as? Long

    override fun putLong(key: String, value: Long?) {
        if (value == null) map.remove(key) else map[key] = value
    }

    override fun clear() = map.clear()
}
