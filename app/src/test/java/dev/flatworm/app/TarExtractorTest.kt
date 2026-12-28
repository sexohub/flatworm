package dev.flatworm.app

import dev.flatworm.app.linux.TarExtractor
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption

class TarExtractorTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun writeTar(file: File, xz: Boolean, build: (TarArchiveOutputStream) -> Unit) {
        val raw: OutputStream = FileOutputStream(file)
        val compressed = if (xz) XZCompressorOutputStream(raw) else GzipCompressorOutputStream(raw)
        TarArchiveOutputStream(compressed).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            build(tar)
        }
    }

    private fun dir(tar: TarArchiveOutputStream, name: String) {
        val entry = TarArchiveEntry(if (name.endsWith("/")) name else "$name/")
        entry.mode = 0b111_101_101
        tar.putArchiveEntry(entry)
        tar.closeArchiveEntry()
    }

    private fun file(tar: TarArchiveOutputStream, name: String, content: String, mode: Int = 0b110_100_100) {
        val bytes = content.toByteArray()
        val entry = TarArchiveEntry(name)
        entry.size = bytes.size.toLong()
        entry.mode = mode
        tar.putArchiveEntry(entry)
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    private fun symlink(tar: TarArchiveOutputStream, name: String, target: String) {
        val entry = TarArchiveEntry(name, TarConstants.LF_SYMLINK)
        entry.linkName = target
        tar.putArchiveEntry(entry)
        tar.closeArchiveEntry()
    }

    private fun hardlink(tar: TarArchiveOutputStream, name: String, target: String) {
        val entry = TarArchiveEntry(name, TarConstants.LF_LINK)
        entry.linkName = target
        tar.putArchiveEntry(entry)
        tar.closeArchiveEntry()
    }

    private fun buildSample(tar: TarArchiveOutputStream) {
        dir(tar, "usr")
        dir(tar, "usr/bin")
        file(tar, "usr/bin/tool", "#!/bin/sh\necho hi\n", mode = 0b111_101_101)
        file(tar, "usr/bin/readme.txt", "hola rootfs", mode = 0b110_100_100)
        symlink(tar, "bin", "usr/bin")
        hardlink(tar, "usr/bin/tool-copy", "usr/bin/tool")
        file(tar, "etc/os-release", "PRETTY_NAME=\"Test Linux\"\n")
    }

    @Test
    fun extractsGzipWithModesSymlinksAndHardlinks() {
        val archive = temp.newFile("rootfs.tar.gz")
        writeTar(archive, xz = false) { buildSample(it) }
        val target = File(temp.root, "out-gz")

        TarExtractor.extract(archive, target)

        val tool = File(target, "usr/bin/tool")
        assertTrue(tool.isFile)
        assertTrue("exec bit must survive extraction", tool.canExecute())
        assertEquals("#!/bin/sh\necho hi\n", tool.readText())
        assertFalse(File(target, "usr/bin/readme.txt").canExecute())
        assertEquals("hola rootfs", File(target, "usr/bin/readme.txt").readText())

        val bin = File(target, "bin").toPath()
        assertTrue(Files.isSymbolicLink(bin))
        assertEquals("usr/bin", Files.readSymbolicLink(bin).toString())

        val copy = File(target, "usr/bin/tool-copy")
        assertTrue(copy.isFile)
        assertEquals(File(target, "usr/bin/tool").readText(), copy.readText())
        assertTrue(File(target, "etc/os-release").readText().contains("Test Linux"))
    }

    @Test
    fun extractsXzArchives() {
        val archive = temp.newFile("rootfs.tar.xz")
        writeTar(archive, xz = true) { tar ->
            dir(tar, "bin")
            file(tar, "bin/bash", "#!/bin/sh\n", mode = 0b111_101_101)
            file(tar, "etc/debian_version", "12.11\n")
        }
        val target = File(temp.root, "out-xz")
        TarExtractor.extract(archive, target)
        assertTrue(File(target, "bin/bash").canExecute())
        assertEquals("12.11\n", File(target, "etc/debian_version").readText())
    }

    @Test
    fun traversalEntriesAreDropped() {
        val outside = temp.newFile("outside.txt").apply { writeText("safe") }
        val archive = temp.newFile("evil.tar.gz")
        writeTar(archive, xz = false) { tar ->
            file(tar, "../outside.txt", "pwned")
            file(tar, "a/../../outside.txt", "pwned")
            file(tar, "/absolute.txt", "inside root")
            file(tar, "./dot/./file.txt", "dot ok")
        }
        val target = File(temp.root, "out-traversal")
        TarExtractor.extract(archive, target)

        assertEquals("safe", outside.readText())
        assertTrue(File(target, "absolute.txt").isFile)
        assertEquals("dot ok", File(target, "dot/file.txt").readText())
    }

    @Test
    fun writesNeverEscapeThroughSymlinks() {
        val escapeDir = temp.newFolder("host-escape")
        val archive = temp.newFile("links.tar.gz")
        writeTar(archive, xz = false) { tar ->
            // Relative symlink pointing outside the extraction root.
            symlink(tar, "rel", "../../../../../../../../${escapeDir.absolutePath.removePrefix("/")}")
            file(tar, "rel/pwned-rel.txt", "bad")
            // Absolute symlink is interpreted inside the rootfs, never on the host.
            symlink(tar, "abs", "/tmp")
            file(tar, "abs/inside.txt", "ok")
        }
        val target = File(temp.root, "out-links")
        TarExtractor.extract(archive, target)

        assertFalse(File(escapeDir, "pwned-rel.txt").exists())
        assertTrue(File(target, "tmp/inside.txt").isFile)
        assertEquals("ok", File(target, "tmp/inside.txt").readText())
        assertFalse(File("/tmp/inside.txt").exists())
    }

    @Test
    fun sanitizeEntryNameRejectsUnsafeSegments() {
        assertEquals("etc/os-release", TarExtractor.sanitizeEntryName("./etc/./os-release"))
        assertEquals("bin/sh", TarExtractor.sanitizeEntryName("/bin/sh"))
        assertEquals("a/b", TarExtractor.sanitizeEntryName("a\\b"))
        assertEquals(null, TarExtractor.sanitizeEntryName("../etc/passwd"))
        assertEquals(null, TarExtractor.sanitizeEntryName("a/../../b"))
        assertEquals(null, TarExtractor.sanitizeEntryName(""))
        assertNotNull(TarExtractor.sanitizeEntryName("ok.txt"))
    }
}
