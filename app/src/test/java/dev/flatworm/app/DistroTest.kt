package dev.flatworm.app

import dev.flatworm.app.linux.Distro
import org.junit.Assert.assertTrue
import org.junit.Test

class DistroTest {

    @Test
    fun bothDistrosEmulateHardlinksWithProot() {
        // Android blocks link() inside app storage. Alpine's unzip package
        // hardlinks zipinfo -> unzip and Debian's dpkg/npm use hardlinks too,
        // so --link2symlink is mandatory for both distributions.
        assertTrue("Alpine debe usar --link2symlink", "--link2symlink" in Distro.ALPINE.prootArgs)
        assertTrue("Debian debe usar --link2symlink", "--link2symlink" in Distro.DEBIAN.prootArgs)
        assertTrue("-L para dpkg/apt en Debian", "-L" in Distro.DEBIAN.prootArgs)
    }

    @Test
    fun basePackagesIncludeHardlinkAffectedUnzipOnAlpine() {
        assertTrue("unzip" in Distro.ALPINE.basePackages)
    }
}
