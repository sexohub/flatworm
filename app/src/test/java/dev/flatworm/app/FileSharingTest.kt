package dev.flatworm.app

import dev.flatworm.app.files.FileMimeTypes
import dev.flatworm.app.files.ShareCache
import dev.flatworm.app.files.ShareCandidate
import dev.flatworm.app.files.SharePlan
import dev.flatworm.app.files.SharePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileSharingTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun mimeTypesCoverCommonFilesAndUseLookupFallback() {
        assertEquals("image/jpeg", FileMimeTypes.forName("Foto.JPG"))
        assertEquals("application/pdf", FileMimeTypes.forName("informe.pdf"))
        assertEquals("application/zip", FileMimeTypes.forName("backup.zip"))
        assertEquals("text/plain", FileMimeTypes.forName("notas.txt"))
        assertEquals("application/octet-stream", FileMimeTypes.forName("README"))
        assertEquals("application/octet-stream", FileMimeTypes.forName("raro.xyz"))
        assertEquals(
            "application/x-custom",
            FileMimeTypes.forName("raro.xyz") { ext -> if (ext == "xyz") "application/x-custom" else null },
        )
        assertEquals("text/plain", FileMimeTypes.commonForNames(listOf("a.txt", "b.log")))
        assertEquals("*/*", FileMimeTypes.commonForNames(listOf("a.txt", "b.png")))
        assertEquals("*/*", FileMimeTypes.commonForNames(emptyList()))
    }

    @Test
    fun sharePlannerSendsFilesDirectlyAndZipsWhenAFolderIsSelected() {
        assertEquals(
            SharePlan.SendFiles(listOf("a.txt")),
            SharePlanner.plan(listOf(ShareCandidate("a.txt", isDirectory = false))),
        )
        assertEquals(
            SharePlan.SendFiles(listOf("a.txt", "b.txt")),
            SharePlanner.plan(listOf(ShareCandidate("a.txt", false), ShareCandidate("b.txt", false))),
        )
        assertEquals(
            SharePlan.Zip(listOf("docs"), "docs.zip"),
            SharePlanner.plan(listOf(ShareCandidate("docs", true))),
        )

        val mixed = SharePlanner.plan(
            listOf(
                ShareCandidate("a.txt", false),
                ShareCandidate("docs", true),
                ShareCandidate("b.txt", false),
            ),
        ) as SharePlan.Zip
        assertEquals(listOf("a.txt", "docs", "b.txt"), mixed.names)
        assertEquals("flatworm-3-archivos.zip", mixed.zipName)

        assertNull(SharePlanner.plan(emptyList()))
    }

    @Test
    fun sanitizesExportAndZipNames() {
        assertEquals("foto.jpg", ShareCache.sanitizeFileName("foto.jpg"))
        assertEquals("archivo", ShareCache.sanitizeFileName(".."))
        assertEquals("archivo", ShareCache.sanitizeFileName("   "))
        assertEquals("a_b", ShareCache.sanitizeFileName("a/b"))
        assertEquals("docs", ShareCache.sanitizeZipBase(".docs"))
        assertEquals("mi carpeta", ShareCache.sanitizeZipBase("mi carpeta"))
        assertEquals("docs.zip", ShareCache.suggestZipName(listOf("docs")))
        assertEquals("flatworm-2-archivos.zip", ShareCache.suggestZipName(listOf("a", "b")))
        assertEquals("a_b.zip", ShareCache.suggestZipName(listOf("a/b")))
        assertFalse(ShareCache.suggestZipName(listOf("../../etc/passwd")).contains("/"))
    }

    @Test
    fun newZipFileNeverOverwritesAnExistingShare() {
        val dir = temp.newFolder("share")
        val now = 1_000_000L
        val cache = ShareCache(dir) { now }

        val first = cache.newZipFile("docs.zip")
        assertEquals("docs.zip", first.name)
        first.writeText("zip")

        val second = cache.newZipFile("docs.zip")
        assertEquals("docs-2.zip", second.name)
        second.writeText("zip2")

        val third = cache.newZipFile("docs.zip")
        assertEquals("docs-3.zip", third.name)
    }

    @Test
    fun pruneDeletesOldAndExcessShares() {
        val dir = temp.newFolder("prune-age")
        val now = 10_000_000L
        val old = File(dir, "old.zip").apply { writeText("old") }
        old.setLastModified(now - 10_000)
        val fresh = File(dir, "fresh.zip").apply { writeText("fresh") }
        fresh.setLastModified(now - 500)

        ShareCache(dir) { now }.prune(maxAgeMs = 5_000, maxTotalBytes = 1_000_000)
        assertFalse(old.exists())
        assertTrue(fresh.exists())

        val dir2 = temp.newFolder("prune-size")
        val now2 = 20_000_000L
        val a = File(dir2, "a.zip").apply { writeBytes(ByteArray(60)) }
        a.setLastModified(now2 - 3_000)
        val b = File(dir2, "b.zip").apply { writeBytes(ByteArray(60)) }
        b.setLastModified(now2 - 2_000)
        val c = File(dir2, "c.zip").apply { writeBytes(ByteArray(60)) }
        c.setLastModified(now2 - 1_000)

        ShareCache(dir2) { now2 }.prune(maxAgeMs = 100_000, maxTotalBytes = 100)
        assertFalse(a.exists())
        assertFalse(b.exists())
        assertTrue(c.exists())
    }
}
