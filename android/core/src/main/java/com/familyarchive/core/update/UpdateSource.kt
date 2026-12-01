package com.familyarchive.core.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** Which APK of the site's `/android/` folder this app is (CI publishes both with `version.json`). */
enum class AppKind(val versionKey: String, val apkName: String) {
    PHONE("version_code", "family-archive-uploader.apk"),
    TV("tv_version_code", "family-archive-tv.apk"),
}

data class AppUpdate(val versionCode: Long, val apkUrl: String)

/** `https://host/api/v1/` (the stored server URL) or `https://host` → `https://host/`. */
fun siteRoot(serverUrl: String): String =
    serverUrl.trim().trimEnd('/').removeSuffix("/api/v1").trimEnd('/') + "/"

/** The releases published at `<site>/android/`: no sign-in needed, they are the same files the web links to. */
class UpdateSource(private val http: OkHttpClient, private val kind: AppKind) {

    /** The published release if it is newer than [currentVersion]; null when not, or when the check fails. */
    fun newerThan(serverUrl: String, currentVersion: Long): AppUpdate? {
        val root = siteRoot(serverUrl)
        val request = Request.Builder().url(root + "android/version.json").header("Cache-Control", "no-cache").build()
        val published = runCatching {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return null
                Json.parseToJsonElement(r.body!!.string()).jsonObject[kind.versionKey]?.jsonPrimitive?.longOrNull
            }
        }.getOrNull() ?: return null
        return if (published > currentVersion) AppUpdate(published, root + "android/" + kind.apkName) else null
    }

    /** Downloads the APK to [target] (only complete downloads end up there), reporting progress 0..1. */
    fun download(update: AppUpdate, target: File, onProgress: (Float) -> Unit) {
        target.parentFile?.mkdirs()
        val partial = File(target.path + ".part")
        val request = Request.Builder().url(update.apkUrl).header("Cache-Control", "no-cache").build()
        try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val body = r.body ?: throw IOException("Empty response")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            target.delete()
            if (!partial.renameTo(target)) throw IOException("Cannot save the update")
        } finally {
            partial.delete()
        }
    }
}
