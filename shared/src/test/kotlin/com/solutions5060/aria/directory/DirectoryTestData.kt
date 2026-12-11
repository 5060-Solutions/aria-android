package com.solutions5060.aria.directory

import com.solutions5060.aria.pbx.PbxAuth

internal const val DIRECTORY_BODY = """{
  "version": "v1",
  "people": [
    {"extension_id": "e-1001", "number": "1001", "display_name": "Dana Ruiz", "title": "Sales Director",
     "department": "Sales", "photo": {"url": "/api/v1/me/directory/photos/e-1001", "etag": "h1"},
     "numbers": ["+15552014410"], "kind": "person"},
    {"extension_id": "e-1002", "number": "1002", "display_name": "Sam Lee", "title": null, "department": null,
     "photo": null, "numbers": [], "kind": "person"},
    {"extension_id": "e-6000", "number": "6000", "display_name": "Support line", "title": null, "department": null,
     "photo": {"url": "/x", "etag": "ignored"}, "numbers": ["+442079460958"], "kind": "queue"}
  ]
}"""

internal class MemoryDirectoryStore : DirectoryStore {
    var directory: String? = null
    val photos = mutableMapOf<String, CachedPhoto>()
    var cleared = 0

    override fun loadDirectory() = directory
    override fun saveDirectory(json: String) {
        directory = json
    }
    override fun loadPhoto(key: String) = photos[key]
    override fun savePhoto(key: String, photo: CachedPhoto) {
        photos[key] = photo
    }
    override fun removePhoto(key: String) {
        photos.remove(key)
    }
    override fun clear() {
        cleared++
        directory = null
        photos.clear()
    }
}

internal class FakeAuth(var jwt: String? = "old") : PbxAuth {
    var logins = 0
    override fun savedJwt() = jwt
    override fun relogin(): String {
        logins++
        jwt = "new"
        return "new"
    }
    override fun extensionId() = "e-1001"
    override fun tenantId() = "t1"
}
