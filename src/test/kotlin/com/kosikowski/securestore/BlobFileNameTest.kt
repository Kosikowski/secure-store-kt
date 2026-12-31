package com.kosikowski.securestore

import org.junit.Assert.assertThrows
import org.junit.Test

class BlobFileNameTest {
    @Test
    fun plainFileNames_areAccepted() {
        listOf(
            "certificate.bin",
            "a",
            ".hidden",
            "...",
            "a..b",
            "..a",
            "a..",
            "name with spaces",
            "back\\slash",
            "zażółć-gęślą-jaźń",
            "日本語.bin",
            "x".repeat(1000),
        ).forEach(::requireBlobFileName)
    }

    @Test
    fun emptyName_isRejected() = assertRejected("")

    @Test
    fun theDirectoryItselfAndItsParent_areRejected() {
        assertRejected(".")
        assertRejected("..")
    }

    @Test
    fun namesWithAPathSeparator_areRejected() {
        listOf(
            "../victim",
            "../../shared_prefs/other.xml",
            "sub/blob",
            "/data/local/tmp/blob",
            "blob/",
            "/",
            "./blob",
            "a/../b",
        ).forEach(::assertRejected)
    }

    @Test
    fun namesWithANulCharacter_areRejected() {
        assertRejected("blob\u0000.bin")
        assertRejected("\u0000")
    }

    private fun assertRejected(name: String) {
        assertThrows("'$name' must be rejected", IllegalArgumentException::class.java) { requireBlobFileName(name) }
    }
}
