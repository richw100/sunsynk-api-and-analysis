package com.richw.sunsynk.api

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.security.MessageDigest
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class S3Exception(message: String) : Exception(message)

/** Just enough S3 for the backup: PUT, list by prefix and DELETE, signed with AWS Signature V4
 *  (virtual-hosted URLs; uploads are sent as UNSIGNED-PAYLOAD over HTTPS so the file is streamed). */
class S3Client(
    private val accessKeyId: String,
    private val secretAccessKey: String,
    private val region: String,
    private val bucket: String,
    private val host: String = "$bucket.s3.$region.amazonaws.com",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.MINUTES).readTimeout(2, TimeUnit.MINUTES).build(),
) {

    fun putFile(key: String, file: File, contentType: String = "application/zip") {
        val path = "/" + encode(key, keepSlash = true)
        val headers = signedHeaders("PUT", path, emptyMap(), mapOf("content-type" to contentType), UNSIGNED)
        execute(Request.Builder().url("https://$host$path").apply { headers.forEach { (k, v) -> header(k, v) } }
            .put(file.asRequestBody(contentType.toMediaType())).build())
    }

    fun list(prefix: String): List<String> {
        val query = mapOf("list-type" to "2", "prefix" to prefix)
        val headers = signedHeaders("GET", "/", query, emptyMap(), EMPTY_SHA256)
        val body = execute(Request.Builder().url("https://$host/?" + canonicalQuery(query))
            .apply { headers.forEach { (k, v) -> header(k, v) } }.get().build())
        return Regex("<Key>([^<]*)</Key>").findAll(body).map { xmlUnescape(it.groupValues[1]) }.toList()
    }

    fun delete(key: String) {
        val path = "/" + encode(key, keepSlash = true)
        val headers = signedHeaders("DELETE", path, emptyMap(), emptyMap(), EMPTY_SHA256)
        execute(Request.Builder().url("https://$host$path").apply { headers.forEach { (k, v) -> header(k, v) } }
            .delete().build())
    }

    private fun execute(request: Request): String = http.newCall(request).execute().use { r ->
        val text = r.body?.string() ?: ""
        if (!r.isSuccessful) {
            val code = Regex("<Code>([^<]*)</Code>").find(text)?.groupValues?.get(1) ?: "HTTP ${r.code}"
            val msg = Regex("<Message>([^<]*)</Message>").find(text)?.groupValues?.get(1) ?: ""
            throw S3Exception("S3 ${request.method}: $code${if (msg.isNotBlank()) " — $msg" else ""}")
        }
        text
    }

    /** The headers to send (including Authorization) for a request signed at [now]. */
    fun signedHeaders(
        method: String, path: String, query: Map<String, String>, extra: Map<String, String>,
        payloadHash: String, now: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC),
    ): Map<String, String> {
        val amzDate = now.format(AMZ_DATE)
        val day = amzDate.take(8)
        val headers = (extra.mapKeys { it.key.lowercase() } + mapOf(
            "host" to host, "x-amz-content-sha256" to payloadHash, "x-amz-date" to amzDate,
        )).toSortedMap()
        val signedNames = headers.keys.joinToString(";")
        val canonical = listOf(
            method, path, canonicalQuery(query),
            headers.entries.joinToString("") { "${it.key}:${it.value.trim()}\n" },
            signedNames, payloadHash,
        ).joinToString("\n")
        val scope = "$day/$region/s3/aws4_request"
        val toSign = "AWS4-HMAC-SHA256\n$amzDate\n$scope\n${hex(sha256(canonical.toByteArray()))}"
        var key = hmac("AWS4$secretAccessKey".toByteArray(), day)
        for (part in listOf(region, "s3", "aws4_request")) key = hmac(key, part)
        val signature = hex(hmac(key, toSign))
        return headers.filterKeys { it != "host" } + mapOf(
            "Authorization" to "AWS4-HMAC-SHA256 Credential=$accessKeyId/$scope, " +
                "SignedHeaders=$signedNames, Signature=$signature",
        )
    }

    companion object {
        const val UNSIGNED = "UNSIGNED-PAYLOAD"
        const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        private val AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        fun canonicalQuery(q: Map<String, String>) =
            q.entries.map { encode(it.key) to encode(it.value) }.sortedWith(compareBy({ it.first }, { it.second }))
                .joinToString("&") { "${it.first}=${it.second}" }

        /** RFC 3986 percent-encoding as SigV4 wants it (only A-Z a-z 0-9 - _ . ~ left alone). */
        fun encode(s: String, keepSlash: Boolean = false): String = buildString {
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt().toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-_.~" || (keepSlash && c == '/')) append(c)
                else append("%%%02X".format(b.toInt() and 0xff))
            }
        }

        private fun xmlUnescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
        private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        private fun hmac(key: ByteArray, data: String): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data.toByteArray())
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
