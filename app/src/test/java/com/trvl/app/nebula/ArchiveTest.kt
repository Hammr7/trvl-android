package com.trvl.app.nebula

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun extract(vararg entries: TarGz.Entry, maxEntry: Long = 1 shl 20, maxTotal: Long = 1 shl 20): Pair<Int, File> {
        val dir = tmp.newFolder()
        val n = CatalogArchive.extractObjects(TarGz.build(entries.toList()).inputStream(), dir, maxEntry, maxTotal)
        return n to dir
    }

    @Test
    fun extractsOnlyCatalogObjects() {
        val (n, dir) = extract(
            TarGz.Entry("repo-main-abc/README.md", "hi".toByteArray()),
            TarGz.Entry("repo-main-abc/o/", type = '5'),
            TarGz.Entry("repo-main-abc/o/1a2b", "one".toByteArray()),
            TarGz.Entry("repo-main-abc/o/x_y-z", "two".toByteArray()),
            TarGz.Entry("repo-main-abc/ccaac3cf9cef6032", "manifest".toByteArray()),
        )
        assertEquals(2, n)
        assertEquals(setOf("1a2b", "x_y-z"), File(dir, "o").list()!!.toSet())
        assertEquals("one", File(dir, "o/1a2b").readText())
    }

    @Test
    fun hostilePathsAreNeverWritten() {
        val (n, dir) = extract(
            // The original app's check (path starts with "o/" after the top folder) let these through.
            TarGz.Entry("repo-main-abc/o/../../evil", "x".toByteArray()),
            TarGz.Entry("repo-main-abc/o/a/../../../evil", "x".toByteArray()),
            TarGz.Entry("repo-main-abc/o/..", "x".toByteArray()),
            TarGz.Entry("repo-main-abc/o/sub/file", "x".toByteArray()),
            TarGz.Entry("repo-main-abc/o/name.with.dots", "x".toByteArray()),
            TarGz.Entry("o/no-top-folder", "x".toByteArray()),
            TarGz.Entry("/abs/o/absolute", "x".toByteArray()),
            TarGz.Entry("repo-main-abc/o/link", type = '2'),
            TarGz.Entry("repo-main-abc/o/hard", type = '1'),
        )
        assertEquals(0, n)
        assertTrue(dir.walk().filter { it.isFile }.none())
        assertFalse(File(tmp.root, "evil").exists())
    }

    @Test
    fun paxAndGnuLongNamesAndUstarPrefixAreUnderstood() {
        val long = "repo-main-" + "a".repeat(120)
        val (n, dir) = extract(
            TarGz.Entry("$long/o/pax1", "p".toByteArray(), viaPax = true),
            TarGz.Entry("$long/o/gnu1", "g".toByteArray(), viaGnuLong = true),
            TarGz.Entry("o/pre1", "u".toByteArray(), prefix = "repo-main-abc"),
            // A pax header that tries to smuggle a traversal is refused like any other path.
            TarGz.Entry("$long/o/../../evil", "x".toByteArray(), viaPax = true),
        )
        assertEquals(3, n)
        assertEquals(setOf("pax1", "gnu1", "pre1"), File(dir, "o").list()!!.toSet())
    }

    @Test
    fun sizeCapsApply() {
        try {
            extract(TarGz.Entry("r/o/big", ByteArray(2048)), maxEntry = 1024)
            fail("entry cap")
        } catch (e: NebulaException) {
            assertEquals(NebulaError.TOO_LARGE, e.error)
        }
        try {
            extract(TarGz.Entry("r/o/a", ByteArray(800)), TarGz.Entry("r/o/b", ByteArray(800)), maxTotal = 1024)
            fail("total cap")
        } catch (e: NebulaException) {
            assertEquals(NebulaError.TOO_LARGE, e.error)
        }
    }

    @Test
    fun truncatedArchiveIsCorrupt() {
        val full = TarGz.build(listOf(TarGz.Entry("r/o/a", ByteArray(5000))), gzip = false)
        val cut = java.io.ByteArrayOutputStream().also { o ->
            java.util.zip.GZIPOutputStream(o).use { it.write(full, 0, 1500) }
        }.toByteArray()
        try {
            CatalogArchive.extractObjects(cut.inputStream(), tmp.newFolder(), 1 shl 20, 1 shl 20)
            fail("truncated")
        } catch (e: NebulaException) {
            assertEquals(NebulaError.CORRUPT, e.error)
        }
    }

    @Test
    fun objectNameRules() {
        assertEquals("abc", CatalogArchive.objectName("top/o/abc"))
        assertNull(CatalogArchive.objectName("top/o/a.b"))
        assertNull(CatalogArchive.objectName("top/x/abc"))
        assertNull(CatalogArchive.objectName("top/o/" + "a".repeat(129)))
    }

    @Test
    fun base256SizeIsParsed() {
        val h = ByteArray(512)
        h[124] = 0x80.toByte()
        h[134] = 0x01
        h[135] = 0x00
        assertEquals(256L, CatalogArchive.parseSize(h, 124, 12))
    }

    @Test
    fun gitlabArchiveUrlMatchesTheOriginal() {
        assertEquals(
            "https://gitlab.com/NoSoyManiac/mipal2027/-/archive/main/mipal2027-main.tar.gz",
            Fetcher.gitlabArchiveUrl("https://gitlab.com/NoSoyManiac/mipal2027/-/raw/main/"),
        )
        assertNull(Fetcher.gitlabArchiveUrl("https://mirror.test/catalog/"))
    }
}
