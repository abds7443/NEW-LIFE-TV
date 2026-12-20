package com.newlife.tv.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keeps the servers safe when the app is reinstalled, its data cleared, or the phone replaced:
 *  - an encrypted copy is written automatically to Download/NewLifeTV/ after every change
 *    (that folder survives uninstalling the app and is copied by phone-transfer tools);
 *  - Android's own backup (Google account / device transfer) also keeps the settings (see manifest).
 * The file is encrypted so addresses, users and passwords are not readable as plain text.
 */
object BackupVault {
    const val FILE_NAME = "newlife_servers.nltv"
    private const val FOLDER = "NewLifeTV"
    private const val MAGIC = "NLTV1:"

    private lateinit var app: Context
    private val worker by lazy { Handler(HandlerThread("backup").apply { start() }.looper) }
    private val task = Runnable { runCatching { writeNow() } }

    fun init(ctx: Context) { app = ctx.applicationContext }

    private fun key(): SecretKeySpec =
        SecretKeySpec(MessageDigest.getInstance("SHA-256").digest("NewLifeTV•servers•vault•2026".toByteArray()), "AES")

    fun encrypt(plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, iv))
        val data = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return MAGIC + Base64.encodeToString(iv + data, Base64.NO_WRAP)
    }

    /** Plain JSON (old backups) is returned as it is. */
    fun decrypt(text: String): String {
        val t = text.trim()
        if (!t.startsWith(MAGIC)) return t
        val raw = Base64.decode(t.removePrefix(MAGIC), Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(c.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
    }

    /** Called after every change: writes the backup a few seconds later (changes are grouped). */
    fun schedule() {
        if (!::app.isInitialized) return
        worker.removeCallbacks(task)
        worker.postDelayed(task, 3000)
    }

    private fun writeNow() {
        if (ProfileStore.profiles.value.isEmpty()) return // never overwrite a good backup with an empty one
        val bytes = encrypt(ProfileStore.exportJson()).toByteArray()
        // 1) private copy (always works)
        runCatching { File(app.filesDir, FILE_NAME).writeBytes(bytes) }
        // 2) public copy in Download/NewLifeTV (kept after uninstall)
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = app.contentResolver
            val coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri = findOwn() ?: resolver.insert(coll, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER)
            })
            uri?.let { u -> resolver.openOutputStream(u, "wt")?.use { it.write(bytes) } }
        } else {
            runCatching {
                val dir = File(app.getExternalFilesDir(null), FOLDER).apply { mkdirs() }
                File(dir, FILE_NAME).writeBytes(bytes)
            }
        }
    }

    /** The public backup written by this installation, if any. */
    private fun findOwn(): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        return runCatching {
            app.contentResolver.query(
                coll, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(FILE_NAME, "%$FOLDER%"), null,
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(coll, c.getLong(0)) else null }
        }.getOrNull()
    }

    /**
     * At start with no servers: restores silently from a backup this phone can still read
     * (private copy, or the public one when Android lets us read it). Returns the number restored.
     */
    fun autoRestore(): Int {
        if (ProfileStore.profiles.value.isNotEmpty()) return 0
        val text = runCatching { File(app.filesDir, FILE_NAME).takeIf { it.exists() }?.readText() }.getOrNull()
            ?: runCatching { findOwn()?.let { u -> app.contentResolver.openInputStream(u)?.use { it.bufferedReader().readText() } } }.getOrNull()
            ?: runCatching { File(File(app.getExternalFilesDir(null), FOLDER), FILE_NAME).takeIf { it.exists() }?.readText() }.getOrNull()
            ?: return 0
        return runCatching { ProfileStore.importJson(decrypt(text)) }.getOrDefault(0)
    }

    /** Restores from a file the user picked (Download/NewLifeTV/newlife_servers.nltv or an old .json). */
    fun restoreFrom(uri: Uri): Int {
        val text = app.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: return 0
        return ProfileStore.importJson(decrypt(text))
    }
}
