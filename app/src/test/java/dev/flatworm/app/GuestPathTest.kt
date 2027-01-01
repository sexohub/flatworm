package dev.flatworm.app

import dev.flatworm.app.files.GuestPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPathTest {

    @Test
    fun normalizesAbsoluteGuestPaths() {
        assertEquals("/root", GuestPath.normalize("/root"))
        assertEquals("/etc/hosts", GuestPath.normalize("/root/../etc//hosts"))
        assertEquals("/", GuestPath.normalize("/"))
        assertEquals("/", GuestPath.normalize("/../../.."))
        assertEquals("/a/c", GuestPath.normalize("/a/./b/../c/"))
        assertNull(GuestPath.normalize(""))
        assertNull(GuestPath.normalize("root"))
        assertNull(GuestPath.normalize("./root"))
        assertNull(GuestPath.normalize("/root\u0000x"))
    }

    @Test
    fun parentNameJoinAndCrumbs() {
        assertNull(GuestPath.parent("/"))
        assertEquals("/", GuestPath.parent("/root"))
        assertEquals("/root", GuestPath.parent("/root/projects"))
        assertEquals("/root/projects", GuestPath.parent("/root/projects/app"))
        assertEquals("app", GuestPath.nameOf("/root/projects/app"))
        assertEquals("", GuestPath.nameOf("/"))
        assertEquals("/a.txt", GuestPath.join("/", "a.txt"))
        assertEquals("/root/a.txt", GuestPath.join("/root", "a.txt"))

        val crumbs = GuestPath.crumbs("/root/projects/app")
        assertEquals(listOf("/", "/root", "/root/projects", "/root/projects/app"), crumbs.map { it.path })
        assertEquals(listOf("/", "root", "projects", "app"), crumbs.map { it.label })
        assertEquals(listOf("/"), GuestPath.crumbs("/").map { it.path })
    }

    @Test
    fun validatesFileNames() {
        assertNull(GuestPath.validateName("nota.txt"))
        assertNull(GuestPath.validateName("  con espacios  "))
        assertNull(GuestPath.validateName(".env"))
        assertNull(GuestPath.validateName(".gitignore"))
        assertNull(GuestPath.validateName("ñandú.md"))
        assertNull(GuestPath.validateName("x".repeat(GuestPath.MAX_NAME_LENGTH)))

        assertNotNull(GuestPath.validateName(""))
        assertNotNull(GuestPath.validateName("   "))
        assertNotNull(GuestPath.validateName("."))
        assertNotNull(GuestPath.validateName(".."))
        assertNotNull(GuestPath.validateName("a/b"))
        assertNotNull(GuestPath.validateName("a\\b"))
        assertNotNull(GuestPath.validateName("con\u0007bell"))
        assertNotNull(GuestPath.validateName("x".repeat(GuestPath.MAX_NAME_LENGTH + 1)))
    }

    @Test
    fun virtualMountsAndProtectedPaths() {
        assertTrue(GuestPath.isVirtual("/proc"))
        assertTrue(GuestPath.isVirtual("/proc/self"))
        assertTrue(GuestPath.isVirtual("/sys/class"))
        assertTrue(GuestPath.isVirtual("/dev/null"))
        assertFalse(GuestPath.isVirtual("/process"))
        assertFalse(GuestPath.isVirtual("/root"))

        assertTrue(GuestPath.isProtectedFromModify("/"))
        assertTrue(GuestPath.isProtectedFromModify("/root"))
        assertTrue(GuestPath.isProtectedFromModify("/root/projects"))
        assertTrue(GuestPath.isProtectedFromModify("/tmp"))
        // Top-level rootfs system entries cannot be renamed/deleted from Archivos.
        assertTrue(GuestPath.isProtectedFromModify("/etc"))
        assertTrue(GuestPath.isProtectedFromModify("/usr"))
        assertTrue(GuestPath.isProtectedFromModify("/bin"))
        // Project folders themselves are managed from the Projects screen.
        assertTrue(GuestPath.isProtectedFromModify("/root/projects/mi-app"))
        // Their contents and the rest of the rootfs are fair game.
        assertFalse(GuestPath.isProtectedFromModify("/etc/hosts"))
        assertFalse(GuestPath.isProtectedFromModify("/root/projects/mi-app/src"))
        assertFalse(GuestPath.isProtectedFromModify("/root/notas.txt"))
    }
}
