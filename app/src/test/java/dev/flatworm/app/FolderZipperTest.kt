package dev.flatworm.app

import dev.flatworm.app.files.FolderZipper
import dev.flatworm.app.files.ZipCancelledException
import dev.flatworm.app.files.ZipFailureException
import dev.flatworm.app.files.ZipProgress
import dev.flatworm.app.files.ZipSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.ZipFile

class FolderZipperTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun zipEntries(file: File): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                result[entry.name] = if (entry.isDirectory) ByteArray(0) else zip.getInputStream(entry).readBytes()
            }
        }
        return result
    }

    @Test
    fun zipsFolderTreeSkippingSymlinksAndKeepingEmptyDirs() {
        val folder = temp.newFolder("docs")
        File(folder, "a.txt").writeText("hola")
        File(folder, "sub").mkdirs()
        File(folder, "sub/b.txt").writeText("mundo")
        File(folder, "sub/.hidden").writeText("h")
        File(folder, "empty").mkdirs()
        Files.createSymbolicLink(File(folder, "link").toPath(), Paths.get("/etc/hosts"))

        val target = File(temp.root, "docs.zip")
        val progress = ArrayList<ZipProgress>()
        FolderZipper.zip(listOf(ZipSource(folder, "docs")), target, onProgress = { progress.add(it) })

        val entries = zipEntries(target)
        assertEquals(
            setOf(
                "docs/",
                "docs/a.txt",
                "docs/sub/",
                "docs/sub/b.txt",
                "docs/sub/.hidden",
                "docs/empty/",
            ),
            entries.keys,
        )
        assertFalse(entries.keys.any { it.contains("link") })
        assertEquals("hola", String(entries.getValue("docs/a.txt")))
        assertEquals("mundo", String(entries.getValue("docs/sub/b.txt")))

        val last = progress.last()
        assertEquals(3, last.totalFiles)
        assertEquals(3, last.doneFiles)
        assertEquals(10L, last.totalBytes)
        assertEquals(10L, last.doneBytes)
    }

    @Test
    fun zipsMultipleSourcesAndSanitizesUnsafeNames() {
        val note = temp.newFile("nota.txt").apply { writeText("nota") }
        val folder = temp.newFolder("pics")
        File(folder, "p.png").writeBytes(byteArrayOf(1, 2, 3))
        val target = File(temp.root, "mix.zip")

        FolderZipper.zip(
            listOf(
                ZipSource(note, "nota.txt"),
                ZipSource(folder, "../pics"),
                ZipSource(note, ".."),
            ),
            target,
        )

        val entries = zipEntries(target)
        assertTrue(entries.containsKey("nota.txt"))
        assertTrue(entries.containsKey(".._pics/p.png"))
        assertTrue(entries.keys.all { !it.startsWith("/") })
        assertTrue(entries.keys.none { entry -> entry.split('/').any { it == ".." || it == "." } })
        assertTrue(entries.keys.any { it == "archivo/" || it == "archivo" })

        // Leading/trailing spaces are legal Linux file-name characters and
        // must survive in the archive instead of being trimmed.
        val spaced = temp.newFile(" spaced name .txt").apply { writeText("s") }
        val spacedTarget = File(temp.root, "spaced.zip")
        FolderZipper.zip(listOf(ZipSource(spaced, " spaced name .txt ")), spacedTarget)
        assertTrue(zipEntries(spacedTarget).containsKey(" spaced name .txt "))
    }

    @Test
    fun emptyFolderStillProducesAnEntry() {
        val empty = temp.newFolder("vacia")
        val target = File(temp.root, "vacia.zip")
        FolderZipper.zip(listOf(ZipSource(empty, "vacia")), target)
        assertEquals(setOf("vacia/"), zipEntries(target).keys)
    }

    @Test
    fun cancellationDeletesPartialZip() {
        val folder = temp.newFolder("big")
        File(folder, "a.txt").writeText("aaaa")
        File(folder, "b.txt").writeText("bbbb")

        val cancelledBeforeStart = File(temp.root, "cancel0.zip")
        try {
            FolderZipper.zip(listOf(ZipSource(folder, "big")), cancelledBeforeStart, isCancelled = { true })
            fail("Se esperaba ZipCancelledException")
        } catch (expected: ZipCancelledException) {
            // expected
        }
        assertFalse(cancelledBeforeStart.exists())

        // Cancel after the first file is reported: the partial target must go away.
        var reports = 0
        val cancelledMidway = File(temp.root, "cancel1.zip")
        try {
            FolderZipper.zip(
                sources = listOf(ZipSource(folder, "big")),
                target = cancelledMidway,
                onProgress = { reports++ },
                isCancelled = { reports >= 2 },
            )
            fail("Se esperaba ZipCancelledException")
        } catch (expected: ZipCancelledException) {
            // expected
        }
        assertFalse(cancelledMidway.exists())
    }

    @Test
    fun missingSourceFailsWithoutLeavingTarget() {
        val missing = File(temp.root, "no-existe")
        val target = File(temp.root, "missing.zip")
        try {
            FolderZipper.zip(listOf(ZipSource(missing, "no-existe")), target)
            fail("Se esperaba ZipFailureException")
        } catch (expected: ZipFailureException) {
            assertTrue(expected.message.orEmpty().contains("ya no existe"))
        }
        assertFalse(target.exists())

        try {
            FolderZipper.zip(emptyList(), target)
            fail("Se esperaba ZipFailureException")
        } catch (expected: ZipFailureException) {
            // expected
        }
    }
}
