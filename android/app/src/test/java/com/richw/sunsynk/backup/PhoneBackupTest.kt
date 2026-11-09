package com.richw.sunsynk.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneBackupTest {
    @Test fun consoleCsv() {
        val f = PhoneBackup.parseKeyFile("﻿Access key ID,Secret access key\nAKIAEXAMPLE,abc/def+ghi\n")
        assertEquals(mapOf("accessKeyId" to "AKIAEXAMPLE", "secretAccessKey" to "abc/def+ghi"), f)
    }

    @Test fun olderCsvWithUserName() {
        val f = PhoneBackup.parseKeyFile("User name,Password,Access key ID,Secret access key,Console login link\n" +
            "phone,,AKIAEXAMPLE,s3cret,https://x\n")
        assertEquals("AKIAEXAMPLE", f["accessKeyId"]); assertEquals("s3cret", f["secretAccessKey"])
    }

    @Test fun json() {
        val f = PhoneBackup.parseKeyFile("""{"accessKeyId":"AKIA1","secretAccessKey":"s","bucket":"b","region":"eu-west-2"}""")
        assertEquals(mapOf("accessKeyId" to "AKIA1", "secretAccessKey" to "s", "bucket" to "b", "region" to "eu-west-2"), f)
    }
}
