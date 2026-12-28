package dev.flatworm.app

import dev.flatworm.app.linux.TarExtractor
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Opt-in integration check against real distro images. Skipped in CI unless
 * FLATWORM_TEST_ALPINE_TARBALL / FLATWORM_TEST_DEBIAN_TARBALL point at a
 * downloaded archive. Verifies that our tar extractor can unpack the real
 * Alpine minirootfs and the Debian LXC rootfs with their symlink trees intact.
 */
class RealRootfsExtractionCheck {

    @Test
    fun extractsRealAlpineRootfs() {
        val path = System.getenv("FLATWORM_TEST_ALPINE_TARBALL").orEmpty()
        assumeTrue("FLATWORM_TEST_ALPINE_TARBALL not set", path.isNotBlank() && File(path).isFile)
        val out = Files.createTempDirectory("flatworm-alpine-").toFile()
        try {
            TarExtractor.extract(File(path), out)
            assertTrue(Files.exists(File(out, "etc/alpine-release").toPath(), LinkOption.NOFOLLOW_LINKS))
            assertTrue(Files.exists(File(out, "bin/busybox").toPath(), LinkOption.NOFOLLOW_LINKS))
            assertTrue(Files.exists(File(out, "usr/bin/env").toPath(), LinkOption.NOFOLLOW_LINKS))
            assertTrue(File(out, "etc/os-release").readText().contains("Alpine"))
            // resolved.sh points to /bin/busybox through the absolute symlink /bin -> /usr/bin on host?
            // Busybox lives at /bin/busybox in Alpine and should be executable.
            val busybox = File(out, "bin/busybox")
            assertTrue(busybox.canExecute() || Files.isSymbolicLink(busybox.toPath()))
        } finally {
            out.deleteRecursively()
        }
    }

    @Test
    fun extractsRealDebianRootfs() {
        val path = System.getenv("FLATWORM_TEST_DEBIAN_TARBALL").orEmpty()
        assumeTrue("FLATWORM_TEST_DEBIAN_TARBALL not set", path.isNotBlank() && File(path).isFile)
        val out = Files.createTempDirectory("flatworm-debian-").toFile()
        try {
            TarExtractor.extract(File(path), out)
            assertTrue(Files.exists(File(out, "etc/debian_version").toPath(), LinkOption.NOFOLLOW_LINKS))
            assertTrue(Files.exists(File(out, "usr/bin/bash").toPath(), LinkOption.NOFOLLOW_LINKS))
            assertTrue(File(out, "usr/bin/bash").canExecute())
            assertTrue(File(out, "etc/os-release").readText().contains("Debian"))
            assertTrue(Files.exists(File(out, "usr/bin/env").toPath(), LinkOption.NOFOLLOW_LINKS))
        } finally {
            out.deleteRecursively()
        }
    }
}
