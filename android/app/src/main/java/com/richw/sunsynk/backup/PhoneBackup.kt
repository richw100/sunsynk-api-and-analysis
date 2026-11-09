package com.richw.sunsynk.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.richw.sunsynk.api.S3Client
import java.io.BufferedOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The S3 access key and backup state, encrypted like the other sign-ins. The key should belong
 *  to an IAM user that can only list, put and delete under [PhoneBackup.PREFIX] in the bucket. */
class BackupStore(context: Context) {
    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "s3_backup", masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    } catch (e: Exception) {
        context.getSharedPreferences("s3_backup_fallback", Context.MODE_PRIVATE)
    }
    private fun str(k: String, d: String = "") = prefs.getString(k, d) ?: d
    private fun put(k: String, v: String) = prefs.edit().putString(k, v).apply()

    var accessKeyId: String get() = str("keyId"); set(v) = put("keyId", v)
    var secretAccessKey: String get() = str("secret"); set(v) = put("secret", v)
    var bucket: String get() = str("bucket"); set(v) = put("bucket", v)
    var region: String get() = str("region", "eu-west-2"); set(v) = put("region", v)
    var monthly: Boolean
        get() = prefs.getBoolean("monthly", true)
        set(v) = prefs.edit().putBoolean("monthly", v).apply()
    var lastMonth: String get() = str("lastMonth"); set(v) = put("lastMonth", v)   // YYYY-MM of the last success
    var lastResult: String get() = str("lastResult"); set(v) = put("lastResult", v)

    val configured get() = accessKeyId.isNotBlank() && secretAccessKey.isNotBlank() && bucket.isNotBlank()
}

object PhoneBackup {
    const val PREFIX = "phone/"
    const val KEEP = 3
    private const val WORK = "s3-monthly-backup"
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** Zip the app's downloaded data and results: private files (Fuse, Indra, E.ON, Electroverse,
     *  fuel and tariff caches, saved profiles) and the external folder (inverterData, config). */
    fun createArchive(context: Context, onProgress: (String) -> Unit = {}): File {
        val zipFile = File(context.cacheDir, "sunsynk-phone-backup.zip")
        ZipOutputStream(BufferedOutputStream(zipFile.outputStream())).use { zip ->
            fun add(dir: File?, name: String) {
                if (dir == null || !dir.exists()) return
                dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f ->
                    zip.putNextEntry(ZipEntry("$name/" + f.relativeTo(dir).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            onProgress("Zipping app data…")
            add(context.filesDir, "files")
            onProgress("Zipping inverter data…")
            add(context.getExternalFilesDir(null), "external")
        }
        return zipFile
    }

    /** Upload a new backup and keep only the newest [KEEP]. Returns a one-line summary. */
    fun run(context: Context, onProgress: (String) -> Unit = {}): String {
        val store = BackupStore(context)
        if (!store.configured) throw IllegalStateException("Add the S3 access key and bucket first")
        val s3 = S3Client(store.accessKeyId.trim(), store.secretAccessKey.trim(), store.region.trim(), store.bucket.trim())
        val zip = createArchive(context, onProgress)
        try {
            val key = "${PREFIX}sunsynk-phone-${LocalDate.now()}.zip"
            onProgress("Uploading ${"%.1f".format(zip.length() / 1e6)} MB…")
            s3.putFile(key, zip)
            val keys = s3.list(PREFIX).filter { it.endsWith(".zip") }.sorted()
            val old = keys.dropLast(KEEP)
            old.forEach { s3.delete(it) }
            store.lastMonth = LocalDate.now().toString().take(7)
            return ("Backed up ${"%.1f".format(zip.length() / 1e6)} MB at ${LocalDateTime.now().format(STAMP)}; " +
                "${keys.size - old.size} kept" + (if (old.isNotEmpty()) ", ${old.size} older deleted" else ""))
                .also { store.lastResult = it }
        } finally {
            zip.delete()
        }
    }

    /** Check daily (on Wi-Fi, battery not low) and back up once per calendar month. */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        val store = BackupStore(context)
        if (!store.monthly || !store.configured) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Pull the key out of an AWS console access-key CSV or a JSON file
     *  ({accessKeyId, secretAccessKey, bucket?, region?}). */
    fun parseKeyFile(text: String): Map<String, String> {
        val t = text.trim().removePrefix("﻿")
        if (t.startsWith("{")) {
            val o = com.google.gson.JsonParser.parseString(t).asJsonObject
            return listOf("accessKeyId", "secretAccessKey", "bucket", "region")
                .mapNotNull { k -> o.get(k)?.takeIf { !it.isJsonNull }?.asString?.let { k to it.trim() } }.toMap()
        }
        val lines = t.lines().filter { it.isNotBlank() }
        require(lines.size >= 2) { "Not an access-key file" }
        val head = lines[0].split(",").map { it.trim().lowercase() }
        val row = lines[1].split(",").map { it.trim() }
        val id = head.indexOfFirst { "access key id" in it }
        val secret = head.indexOfFirst { "secret access key" in it }
        require(id >= 0 && secret >= 0 && row.size > maxOf(id, secret)) { "No access key in this file" }
        return mapOf("accessKeyId" to row[id], "secretAccessKey" to row[secret])
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = BackupStore(applicationContext)
        if (!store.monthly || !store.configured) return Result.success()
        if (store.lastMonth == LocalDate.now().toString().take(7)) return Result.success()
        return try {
            PhoneBackup.run(applicationContext)
            Result.success()
        } catch (e: Exception) {
            store.lastResult = "Monthly backup failed ${LocalDate.now()}: ${e.message ?: e.javaClass.simpleName}"
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
