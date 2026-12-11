package com.solutions5060.aria.directory

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * [DirectoryStore] in encrypted files under the app's no-backup directory ([name] keeps the phone's and
 * the watch's apart), as the other PBX data is kept: names, numbers and photos of the company are not
 * readable from the raw files or a backup. A file that cannot be read (a lost key) reads as missing.
 */
class EncryptedDirectoryStore(context: Context, name: String = "directory") : DirectoryStore {

    private val appContext = context.applicationContext
    private val root = File(appContext.noBackupFilesDir, name)
    private val photoDir = File(root, "photos")
    private val masterKey by lazy {
        MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    }

    override fun loadDirectory(): String? = read(File(root, DIRECTORY_FILE))?.toString(Charsets.UTF_8)

    override fun saveDirectory(json: String) = write(File(root, DIRECTORY_FILE), json.toByteArray(Charsets.UTF_8))

    override fun loadPhoto(key: String): CachedPhoto? {
        val bytes = read(photoFile(key)) ?: return null
        return try {
            DataInputStream(bytes.inputStream()).use { input ->
                val source = input.readUTF()
                val etag = input.readUTF().ifEmpty { null }
                CachedPhoto(source, etag, input.readBytes())
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun savePhoto(key: String, photo: CachedPhoto) {
        val out = ByteArrayOutputStream(photo.bytes.size + 128)
        DataOutputStream(out).use {
            it.writeUTF(photo.source)
            it.writeUTF(photo.etag.orEmpty())
            it.write(photo.bytes)
        }
        write(photoFile(key), out.toByteArray())
    }

    override fun removePhoto(key: String) {
        photoFile(key).delete()
    }

    override fun clear() {
        root.deleteRecursively()
    }

    private fun photoFile(key: String) = File(photoDir, key.filter { it.isLetterOrDigit() || it == '-' || it == '_' })

    @Synchronized
    private fun read(file: File): ByteArray? {
        if (!file.exists()) return null
        return try {
            encrypted(file).openFileInput().use { it.readBytes() }
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable ${file.name}: ${e.javaClass.simpleName}")
            file.delete()
            null
        }
    }

    @Synchronized
    private fun write(file: File, bytes: ByteArray) {
        try {
            file.parentFile?.mkdirs()
            // EncryptedFile never overwrites, and binds the file's name into its encryption, so it is
            // written in place rather than renamed from a temporary file.
            file.delete()
            encrypted(file).openFileOutput().use { it.write(bytes) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not save ${file.name}: ${e.javaClass.simpleName}")
            file.delete()
        }
    }

    private fun encrypted(file: File) =
        EncryptedFile.Builder(appContext, file, masterKey, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()

    private companion object {
        const val TAG = "DirectoryStore"
        const val DIRECTORY_FILE = "directory.bin"
    }
}
