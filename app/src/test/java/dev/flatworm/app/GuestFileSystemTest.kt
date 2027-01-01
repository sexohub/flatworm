package dev.flatworm.app

import dev.flatworm.app.files.GuestFileSystem
import dev.flatworm.app.files.GuestFsException
import dev.flatworm.app.files.TrashDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

class GuestFileSystemTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var rootfs: File
    private lateinit var projects: File
    private lateinit var tmp: File
    private lateinit var fs: GuestFileSystem

    @Before
    fun setUp() {
        rootfs = temp.newFolder("rootfs")
        projects = temp.newFolder("projects")
        tmp = temp.newFolder("tmp")
        File(rootfs, "root").mkdirs()
        File(rootfs, "etc").mkdirs()
        File(rootfs, "usr/bin").mkdirs()
        fs = GuestFileSystem(rootfs, projects, tmp)
    }

    private fun file(dir: File, relative: String, content: String = "x"): File {
        val target = File(dir, relative)
        target.parentFile?.mkdirs()
        target.writeText(content)
        return target
    }

    private fun link(dir: File, name: String, target: String): File {
        val path = File(dir, name).toPath()
        Files.deleteIfExists(path)
        Files.createSymbolicLink(path, Paths.get(target))
        return path.toFile()
    }

    private fun expectError(fragment: String? = null, block: () -> Unit): String {
        try {
            block()
        } catch (e: GuestFsException) {
            val message = e.message.orEmpty()
            if (fragment != null) assertTrue("«$message» debería contener «$fragment»", message.contains(fragment))
            return message
        }
        fail("Se esperaba GuestFsException")
        return ""
    }

    @Test
    fun mapsGuestPathsToHostFolders() {
        val bashrc = file(rootfs, "root/.bashrc", "# rc")
        val hosts = file(rootfs, "etc/hosts", "127.0.0.1 localhost")
        val projectFile = file(projects, "mi-app/main.kt", "fun main() {}")
        val tmpFile = file(tmp, "log.txt", "hola")

        assertEquals(bashrc.canonicalPath, fs.resolve("/root/.bashrc").hostFile.canonicalPath)
        assertEquals(hosts.canonicalPath, fs.resolve("/etc/hosts").hostFile.canonicalPath)
        assertEquals(projects.canonicalPath, fs.resolve("/root/projects").hostFile.canonicalPath)
        assertEquals(projectFile.canonicalPath, fs.resolve("/root/projects/mi-app/main.kt").hostFile.canonicalPath)
        assertEquals(tmp.canonicalPath, fs.resolve("/tmp").hostFile.canonicalPath)
        assertEquals(tmpFile.canonicalPath, fs.resolve("/tmp/log.txt").hostFile.canonicalPath)
        assertEquals("/root/projects/mi-app/main.kt", fs.resolve("/root/projects/mi-app/main.kt").guestPath)
    }

    @Test
    fun dotDotStaysInGuestNamespace() {
        val hosts = file(rootfs, "etc/hosts", "h")
        file(rootfs, "root/etc/hosts", "bajo root")
        val backward = file(rootfs, "root/atras.txt", "a")
        val projectFile = file(projects, "app/a.txt", "a")

        // `..` from the /root/projects mount goes to /root (guest semantics),
        // never to the Android parent of projectsDir.
        val up = fs.resolve("/root/projects/../etc/hosts")
        assertEquals("/root/etc/hosts", up.guestPath)
        val toRoot = fs.resolve("/root/projects/../../etc/hosts")
        assertEquals("/etc/hosts", toRoot.guestPath)
        assertEquals(hosts.canonicalPath, toRoot.hostFile.canonicalPath)
        assertEquals("/root", fs.resolve("/root/projects/..").guestPath)
        assertEquals("/root/projects/app/a.txt", fs.resolve("/../../root/projects/app/a.txt").guestPath)
        assertEquals(projectFile.canonicalPath, fs.resolve("/../../root/projects/app/a.txt").hostFile.canonicalPath)
        // `..` at the guest root is clamped at `/`, never Android's `/`.
        val clamped = fs.resolve("/../../../../root/atras.txt")
        assertEquals("/root/atras.txt", clamped.guestPath)
        assertEquals(backward.canonicalPath, clamped.hostFile.canonicalPath)
    }

    @Test
    fun resolvesAbsoluteAndRelativeSymlinksAsGuestPaths() {
        val tool = file(rootfs, "usr/bin/tool", "#!/bin/sh\necho ok\n")
        val hosts = file(rootfs, "etc/hosts", "h")
        link(rootfs, "root/tool", "/usr/bin/tool")
        link(rootfs, "root/hosts", "../etc/hosts")

        val absolute = fs.resolve("/root/tool")
        assertEquals("/usr/bin/tool", absolute.guestPath)
        assertEquals(tool.canonicalPath, absolute.hostFile.canonicalPath)

        val relative = fs.resolve("/root/hosts")
        assertEquals("/etc/hosts", relative.guestPath)
        assertEquals(hosts.canonicalPath, relative.hostFile.canonicalPath)
    }

    @Test
    fun symlinkToProjectMountResolvesToExternalProjectsDir() {
        val projectFile = file(projects, "app/index.html", "<h1>hola</h1>")
        link(rootfs, "root/website", "/root/projects/app/index.html")

        val resolved = fs.resolve("/root/website")
        assertEquals("/root/projects/app/index.html", resolved.guestPath)
        assertEquals(projectFile.canonicalPath, resolved.hostFile.canonicalPath)
    }

    @Test
    fun symlinkLoopsAndEscapesFailSafely() {
        link(rootfs, "root/a", "b")
        link(rootfs, "root/b", "a")
        expectError("Demasiados enlaces") { fs.resolve("/root/a") }

        // A host-looking absolute target is still guest-rooted: there is no
        // Android /etc/passwd inside the rootfs unless the guest has one.
        link(rootfs, "root/escape", "/etc/passwd")
        val resolved = fs.resolve("/root/escape")
        assertEquals("/etc/passwd", resolved.guestPath)
        assertEquals(File(rootfs, "etc/passwd").canonicalPath, resolved.hostFile.canonicalPath)

        // Virtual mounts are never followed.
        link(rootfs, "root/devlink", "/dev/null")
        expectError("virtuales") { fs.resolve("/root/devlink") }
    }

    @Test
    fun listsDirectoriesFirstAndReportsSymlinks() {
        file(rootfs, "root/b.txt", "bb")
        file(rootfs, "root/A.txt", "aa")
        file(rootfs, "root/.hidden", "h")
        file(rootfs, "root/zeta/inside.txt", "z")
        file(rootfs, "root/alpha/inside.txt", "a")
        file(rootfs, "etc/hosts", "h")
        link(rootfs, "root/etc-link", "/etc")
        link(rootfs, "root/broken", "/does/not/exist")

        val entries = fs.list("/root")
        val names = entries.map { it.name }
        assertEquals(
            listOf("alpha", "etc-link", "zeta", ".hidden", "A.txt", "b.txt", "broken"),
            names,
        )

        val etcLink = entries.first { it.name == "etc-link" }
        assertTrue(etcLink.isSymlink)
        assertTrue(etcLink.isDirectory)
        assertFalse(etcLink.isBroken)

        val broken = entries.first { it.name == "broken" }
        assertTrue(broken.isSymlink)
        assertTrue(broken.isBroken)
        assertFalse(broken.isDirectory)
        assertFalse(broken.isFile)

        val txt = entries.first { it.name == "b.txt" }
        assertTrue(txt.isFile)
        assertEquals(2L, txt.sizeBytes)
        assertNotNull(txt.modifiedAtMs)

        // Entering through the symlinked folder shows its children with the logical path.
        val etcEntries = fs.list("/root/etc-link")
        assertEquals(listOf("hosts"), etcEntries.map { it.name })
        assertEquals("/root/etc-link/hosts", etcEntries.first().guestPath)
    }

    @Test
    fun rootListingHidesProotVirtualMounts() {
        File(rootfs, "proc").mkdirs()
        File(rootfs, "sys").mkdirs()
        File(rootfs, "dev").mkdirs()
        file(rootfs, "etc/hosts", "h")

        val names = fs.list("/").map { it.name }
        assertFalse("proc" in names)
        assertFalse("sys" in names)
        assertFalse("dev" in names)
        assertTrue("etc" in names)
        assertTrue("root" in names)

        expectError("virtuales") { fs.list("/proc") }
        expectError("virtuales") { fs.resolve("/sys/kernel") }
        expectError("virtuales") { fs.resolve("/dev/null") }
    }

    @Test
    fun deleteRemovesSymlinkWithoutTouchingTarget() {
        val hosts = file(rootfs, "etc/hosts", "no borrar")
        val secret = file(rootfs, "root/keep.txt", "keep")
        link(rootfs, "root/link-to-hosts", "/etc/hosts")

        fs.delete("/root/link-to-hosts")
        assertTrue(hosts.exists())
        assertFalse(Files.exists(File(rootfs, "root/link-to-hosts").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))

        val dir = File(rootfs, "root/carpeta")
        dir.mkdirs()
        file(dir, "a.txt", "a")
        link(dir, "malo", "/etc/hosts")
        fs.delete("/root/carpeta")
        assertFalse(dir.exists())
        assertTrue(hosts.exists())
        assertTrue(secret.exists())
    }

    @Test
    fun protectedPathsCannotBeDeletedOrRenamed() {
        file(projects, "mi-app/src/main.kt", "x")
        file(projects, "mi-app/tmp.txt", "x")

        expectError("Proyectos") { fs.delete("/root/projects/mi-app") }
        expectError("Proyectos") { fs.rename("/root/projects/mi-app", "otro") }
        expectError("sistema") { fs.delete("/root/projects") }
        expectError("sistema") { fs.delete("/root") }
        expectError("sistema") { fs.delete("/root/..") } // "/" normalizado
        expectError("sistema") { fs.delete("/tmp") }
        expectError("sistema") { fs.rename("/tmp", "tmp2") }

        // Inside a project everything can be managed; the project itself stays.
        fs.delete("/root/projects/mi-app/tmp.txt")
        assertTrue(File(projects, "mi-app/src/main.kt").exists())
        assertFalse(File(projects, "mi-app/tmp.txt").exists())
    }

    @Test
    fun protectedProjectFoldersCannotBeModifiedThroughSymlinkAlias() {
        file(projects, "mi-app/src/main.kt", "x")
        file(projects, "mi-app/tmp.txt", "x")
        link(rootfs, "root/projects-alias", "/root/projects")

        // Browsing through an alias works, but protection follows the resolved
        // guest path so the project folder itself is still off-limits.
        val entries = fs.list("/root/projects-alias")
        assertEquals(listOf("mi-app"), entries.map { it.name })
        expectError("Proyectos") { fs.delete("/root/projects-alias/mi-app") }
        expectError("Proyectos") { fs.rename("/root/projects-alias/mi-app", "otro") }
        assertTrue(File(projects, "mi-app/src/main.kt").exists())

        // Contents inside the project can still be managed through the alias.
        fs.delete("/root/projects-alias/mi-app/tmp.txt")
        assertFalse(File(projects, "mi-app/tmp.txt").exists())

        // Deleting the alias symlink itself is fine and never touches its target.
        fs.delete("/root/projects-alias")
        assertFalse(
            Files.exists(
                File(rootfs, "root/projects-alias").toPath(),
                java.nio.file.LinkOption.NOFOLLOW_LINKS,
            ),
        )
        assertTrue(File(projects, "mi-app/src/main.kt").exists())
    }

    @Test
    fun createsFilesAndFoldersAndRenames() {
        val dir = fs.createDirectory("/root", "nueva")
        assertEquals("/root/nueva", dir)
        assertTrue(File(rootfs, "root/nueva").isDirectory)
        expectError("Ya existe") { fs.createDirectory("/root", "nueva") }
        expectError("puede contener") { fs.createFile("/root", "a/b") }

        val filePath = fs.createFile("/root/nueva", ".env")
        assertEquals("/root/nueva/.env", filePath)
        assertTrue(File(rootfs, "root/nueva/.env").isFile)
        assertEquals(0L, File(rootfs, "root/nueva/.env").length())

        val renamed = fs.rename("/root/nueva/.env", "config.env")
        assertEquals("/root/nueva/config.env", renamed)
        assertFalse(File(rootfs, "root/nueva/.env").exists())
        assertTrue(File(rootfs, "root/nueva/config.env").isFile)

        file(rootfs, "root/nueva/otro.txt", "x")
        expectError("Ya existe") { fs.rename("/root/nueva/config.env", "otro.txt") }
        expectError("ya no existe") { fs.delete("/root/nueva/fantasma.txt") }
    }

    @Test
    fun caseOnlyRenameWorksOnProjectsMount() {
        val original = file(projects, "mi-app/File.txt", "contenido")
        val renamed = fs.rename("/root/projects/mi-app/File.txt", "file.txt")
        assertEquals("/root/projects/mi-app/file.txt", renamed)
        val siblings = File(projects, "mi-app").listFiles()!!.map { it.name }
        assertEquals(listOf("file.txt"), siblings)
        assertEquals("contenido", File(projects, "mi-app/file.txt").readText())
        assertFalse(original.exists() && original.name == "File.txt")
    }

    @Test
    fun resolveForShareHandlesFilesFoldersAndBrokenLinks() {
        val doc = file(rootfs, "root/informe.txt", "hola")
        file(rootfs, "root/carpeta/a.txt", "a")
        link(rootfs, "root/roto", "/no-existe")
        link(rootfs, "root/enlace", "/root/informe.txt")

        val fileItem = fs.resolveForShare("/root/informe.txt")
        assertEquals("informe.txt", fileItem.name)
        assertFalse(fileItem.isDirectory)
        assertEquals(doc.canonicalPath, fileItem.hostFile.canonicalPath)

        val dirItem = fs.resolveForShare("/root/carpeta")
        assertTrue(dirItem.isDirectory)
        assertEquals("carpeta", dirItem.name)

        val linkItem = fs.resolveForShare("/root/enlace")
        assertEquals("enlace", linkItem.name)
        assertEquals(doc.canonicalPath, linkItem.hostFile.canonicalPath)
        assertFalse(linkItem.isDirectory)

        expectError("ya no existe") { fs.resolveForShare("/root/roto") }
        expectError("raíz") { fs.resolveForShare("/") }
        // A special file (FIFO) cannot be shared as a normal file.
        val fifo = File(rootfs, "root/fifo").toPath()
        runCatching { ProcessBuilder("mkfifo", fifo.toString()).start().waitFor() }
        if (Files.exists(fifo)) {
            expectError("archivo normal") { fs.resolveForShare("/root/fifo") }
        }
    }

    @Test
    fun trashMovesFilesAndFoldersAndRestoresBatch() {
        val note = file(rootfs, "root/nota.txt", "hola")
        val dir = File(rootfs, "root/carpeta").apply { mkdirs() }
        file(dir, "a.txt", "a")
        link(dir, "enlace", "/root/nota.txt")

        val batch = "lote-1"
        val noteEntry = fs.trash("/root/nota.txt", batch)
        assertFalse(note.exists())
        assertEquals("/root/nota.txt", noteEntry.originalGuestPath)
        assertEquals("nota.txt", noteEntry.name)
        assertFalse(noteEntry.isDirectory)
        assertEquals(TrashDomain.INTERNAL, noteEntry.domain)

        val dirEntry = fs.trash("/root/carpeta", batch)
        assertTrue(dirEntry.isDirectory)
        assertFalse(dir.exists())
        assertEquals(setOf(noteEntry.id, dirEntry.id), fs.listTrash().map { it.id }.toSet())

        // Batch restore puts the folder (and its symlink) back without following it.
        val result = fs.restoreTrashBatch(batch)
        assertEquals(2, result.restored)
        assertEquals(0, result.failed)
        assertTrue(fs.listTrash().isEmpty())
        assertEquals("hola", note.readText())
        assertEquals("a", File(dir, "a.txt").readText())
        assertTrue(Files.isSymbolicLink(File(dir, "enlace").toPath()))
    }

    @Test
    fun trashKeepsProjectItemsInExternalTrashAndHandlesCollisions() {
        val draft = file(projects, "mi-app/borrador.txt", "draft")
        val entry = fs.trash("/root/projects/mi-app/borrador.txt", "lote-2")
        assertEquals(TrashDomain.EXTERNAL, entry.domain)
        assertFalse(draft.exists())
        assertTrue(File(projects.parentFile, ".trash/${entry.id}").exists())
        assertFalse(File(rootfs.parentFile, "trash/${entry.id}").exists())

        // Recreating the original path blocks the restore and keeps the trash item.
        file(projects, "mi-app/borrador.txt", "nuevo")
        expectError("Ya existe") { fs.restoreFromTrash(entry.id) }
        assertTrue(fs.listTrash().any { it.id == entry.id })
        assertEquals("nuevo", draft.readText())

        fs.delete("/root/projects/mi-app/borrador.txt")
        val result = fs.restoreFromTrash(entry.id)
        assertEquals("borrador.txt", result.name)
        assertEquals("draft", draft.readText())
        assertTrue(fs.listTrash().isEmpty())
    }

    @Test
    fun protectedRootsCannotBeTrashedButContentsCan() {
        val hosts = file(rootfs, "etc/hosts", "h")
        file(projects, "mi-app/src/main.kt", "x")
        link(rootfs, "root/plink", "/root/projects")

        expectError("raíz del sistema") { fs.trash("/etc") }
        expectError("raíz del sistema") { fs.trash("/usr") }
        expectError("raíz del sistema") { fs.trash("/tmp") }
        expectError("sistema") { fs.trash("/root") }
        expectError("Proyectos") { fs.trash("/root/projects/mi-app") }
        expectError("Proyectos") { fs.trash("/root/plink/mi-app") }

        val entry = fs.trash("/etc/hosts", "lote-3")
        assertFalse(hosts.exists())
        fs.restoreFromTrash(entry.id)
        assertEquals("h", hosts.readText())
    }

    @Test
    fun emptyTrashRemovesEverything() {
        file(rootfs, "root/a.txt", "a")
        file(rootfs, "root/b.txt", "b")
        fs.trash("/root/a.txt")
        fs.trash("/root/b.txt")
        assertEquals(2, fs.listTrash().size)

        fs.emptyTrash()
        assertTrue(fs.listTrash().isEmpty())
        assertFalse(File(rootfs.parentFile, "trash/a.txt").exists())
        val leftoverMeta = File(rootfs.parentFile, "trash").listFiles()
            ?.count { it.name.endsWith(".meta") } ?: 0
        assertEquals(0, leftoverMeta)
    }
}
