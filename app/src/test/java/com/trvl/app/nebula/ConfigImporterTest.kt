package com.trvl.app.nebula

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfigImporterTest {
    @Test
    fun findsTheListingOfASiteButKeepsAZipUrl() {
        for (site in listOf("https://site.test", "https://site.test/", "https://site.test/repo", "https://site.test/repo/")) {
            assertEquals("https://site.test/repo/", ConfigImporter.listingUrl(site))
        }
        assertEquals("https://site.test:8443/a/repo/", ConfigImporter.listingUrl("https://site.test:8443/a"))
        assertNull(ConfigImporter.listingUrl("https://site.test/repo/plugin.video.nebula-0.1.5.zip"))
    }

    @Test
    fun picksTheNewestPackageByNumber() {
        val listing = """<a href="repository.nebula-1.0.0.zip">r</a> <a href="plugin.video.nebula-0.1.10.zip">b</a>
            <a href="plugin.video.nebula-0.1.9.zip">a</a> <a href="plugin.video.nebula-9.0.0.zip.sha256">sum</a>
            <a href="other-plugin.video.nebula-8.0.0.zip">x</a>"""
        assertEquals("plugin.video.nebula-0.1.10.zip", ConfigImporter.newestPackage(listing))
        assertNull(ConfigImporter.newestPackage("<html>nothing here</html>"))
    }

    @Test
    fun importsCatalogAndResolverSettingsFromAddonZip() {
        val result = ConfigImporter.parseZip(
            archive(
                "plugin.video.nebula/resources/sync.json",
                """{"f":"0011223344556677","m":["https://mirror.test/"],"ku":["https://keys.test/key.json"],"r":"https://resolver.test","rs":"shared"}""",
            ),
        )

        assertEquals("0011223344556677", result.boot.fingerprint)
        assertEquals(listOf("https://mirror.test/"), result.boot.mirrors)
        assertEquals("https://resolver.test", result.resolverUrl)
        assertEquals("shared", result.resolverSecret)
    }

    @Test
    fun refusesArchivesWithoutTheExpectedConfigPath() {
        val error = assertThrows(IOException::class.java) {
            ConfigImporter.parseZip(
                archive(
                    "other/resources/sync.json",
                    """{"f":"0011223344556677","m":["https://mirror.test/"],"ku":["https://keys.test/key.json"],"r":"https://resolver.test"}""",
                ),
            )
        }
        assertEquals(true, error.message!!.contains("does not contain"))
    }

    @Test
    fun requiresHttpsResolverAndAllowsNoSharedSecret() {
        val badResolver = assertThrows(IOException::class.java) {
            ConfigImporter.parseZip(
                archive(
                    "plugin.video.nebula/resources/sync.json",
                    """{"f":"0011223344556677","m":["https://mirror.test/"],"ku":["https://keys.test/key.json"],"r":"http://resolver.test"}""",
                ),
            )
        }
        assertEquals(true, badResolver.message!!.contains("HTTPS resolver"))

        val result = ConfigImporter.parseZip(
            archive(
                "plugin.video.nebula/resources/sync.json",
                """{"f":"0011223344556677","m":["https://mirror.test/"],"ku":["https://keys.test/key.json"],"r":"https://resolver.test"}""",
            ),
        )
        assertNull(result.resolverSecret)
    }

    private fun archive(path: String, json: String): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(json.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()
}
