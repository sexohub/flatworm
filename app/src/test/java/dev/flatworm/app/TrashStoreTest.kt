package dev.flatworm.app

import dev.flatworm.app.files.TrashDomain
import dev.flatworm.app.files.TrashStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TrashStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun movesRestoresAndRoundTripsArbitraryNames() {
        val internal = File(temp.root, "trash")
        val external = File(temp.root, "ext/.trash")
        val clock = 1_000L
        val store = TrashStore(internal, external) { clock }
        val source = temp.newFile("nota con espacios ñ.txt").apply { writeText("contenido") }
        val entry = store.moveToTrash(
            source = source,
            domain = TrashDomain.INTERNAL,
            originalGuestPath = "/root/nota con espacios ñ.txt",
            name = "nota con espacios ñ.txt",
            isDirectory = false,
            batchId = "b1",
        )
        assertFalse(source.exists())
        assertTrue(File(internal, entry.id).isFile)
        assertTrue(File(internal, "${entry.id}.meta").isFile)

        val listed = store.entries()
        assertEquals(1, listed.size)
        val restoredEntry = listed.first()
        assertEquals("/root/nota con espacios ñ.txt", restoredEntry.originalGuestPath)
        assertEquals("nota con espacios ñ.txt", restoredEntry.name)
        assertEquals(1_000L, restoredEntry.deletedAt)
        assertEquals("b1", restoredEntry.batchId)
        assertFalse(restoredEntry.isDirectory)
        assertEquals(TrashDomain.INTERNAL, restoredEntry.domain)

        val destination = File(temp.root, "restaurado.txt")
        store.restore(restoredEntry, destination)
        assertEquals("contenido", destination.readText())
        assertTrue(store.entries().isEmpty())
        assertFalse(File(internal, entry.id).exists())
    }

    @Test
    fun restoresFoldersAndFailsOnExistingDestination() {
        val dir = temp.newFolder("trash-dirs")
        val store = TrashStore(dir, File(temp.root, "ext/.trash"))
        val folder = temp.newFolder("carpeta")
        File(folder, "a.txt").writeText("a")
        val entry = store.moveToTrash(folder, TrashDomain.INTERNAL, "/root/carpeta", "carpeta", true, "b")
        assertTrue(entry.isDirectory)
        assertTrue(store.entries().single().isDirectory)

        val blocked = File(temp.root, "ocupado").apply { writeText("x") }
        // TrashStore itself refuses to overwrite an existing destination.
        var threw = false
        try {
            store.restore(store.entries().single(), blocked)
        } catch (expected: Exception) {
            threw = true
        }
        assertTrue(threw)
        assertEquals("x", blocked.readText())
        assertEquals(1, store.entries().size)

        val destination = File(temp.root, "carpeta-restaurada")
        store.restore(store.entries().single(), destination)
        assertEquals("a", File(destination, "a.txt").readText())
        assertTrue(store.entries().isEmpty())
    }

    @Test
    fun pruneByAgeAndSizeAndEmptyCleansOrphans() {
        val internal = File(temp.root, "prune/trash")
        val external = File(temp.root, "prune/ext/.trash")
        var clock = 10_000L
        val store = TrashStore(internal, external) { clock }

        fun trashed(name: String, bytes: Int, at: Long): String {
            clock = at
            val src = File(temp.root, name).apply { writeBytes(ByteArray(bytes)) }
            return store.moveToTrash(src, TrashDomain.INTERNAL, "/root/$name", name, false, "b").id
        }

        val old = trashed("old.bin", 10, 10_000L)
        val mid = trashed("mid.bin", 60, 10_500L)
        val fresh = trashed("fresh.bin", 60, 11_000L)
        clock = 11_200L
        val removedBySize = store.prune(maxAgeMs = 1_000_000L, maxTotalBytes = 100L)
        // Total 130 > 100: oldest (old.bin) removed -> 120, then mid.bin -> 60 <= 100.
        assertEquals(2, removedBySize)
        assertEquals(listOf(fresh), store.entries().map { it.id })
        assertFalse(File(internal, old).exists())
        assertFalse(File(internal, mid).exists())
        assertTrue(File(internal, fresh).exists())

        clock = 20_000L
        assertEquals(1, store.prune(maxAgeMs = 5_000L, maxTotalBytes = 100L))
        assertTrue(store.entries().isEmpty())

        val orphanDir = File(internal, "orphan-without-meta")
        orphanDir.parentFile.mkdirs()
        orphanDir.writeText("x")
        store.empty()
        assertFalse(orphanDir.exists())
    }
}
