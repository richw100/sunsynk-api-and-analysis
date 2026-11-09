package com.richw.sunsynk.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The worked examples in AWS's "Signature Version 4 (header-based auth)" S3 documentation. */
class S3ClientTest {
    private val s3 = S3Client("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
        "us-east-1", "examplebucket", host = "examplebucket.s3.amazonaws.com")
    private val time = ZonedDateTime.of(2013, 5, 24, 0, 0, 0, 0, ZoneOffset.UTC)

    private fun signature(h: Map<String, String>) = h.getValue("Authorization").substringAfter("Signature=")

    @Test fun getObject() {
        val h = s3.signedHeaders("GET", "/test.txt", emptyMap(), mapOf("Range" to "bytes=0-9"),
            S3Client.EMPTY_SHA256, time)
        assertEquals("f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41", signature(h))
        assertTrue(h.getValue("Authorization").contains("SignedHeaders=host;range;x-amz-content-sha256;x-amz-date"))
    }

    @Test fun listObjects() {
        val h = s3.signedHeaders("GET", "/", mapOf("max-keys" to "2", "prefix" to "J"), emptyMap(),
            S3Client.EMPTY_SHA256, time)
        assertEquals("34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7", signature(h))
    }

    @Test fun encoding() {
        assertEquals("phone/sunsynk-phone-2026-11-06.zip", S3Client.encode("phone/sunsynk-phone-2026-11-06.zip", keepSlash = true))
        assertEquals("phone%2F", S3Client.encode("phone/"))
        assertEquals("a%20b%2Bc~", S3Client.encode("a b+c~"))
    }
}
