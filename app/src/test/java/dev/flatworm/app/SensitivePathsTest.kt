package dev.flatworm.app

import dev.flatworm.app.files.SensitivePaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SensitivePathsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun flagsCredentialAndKeyPaths() {
        val flagged = listOf(
            "/root/.ssh",
            "/root/.ssh/id_ed25519",
            "/root/.config/opencode/service.json",
            "/root/.local/share/opencode/auth.json",
            "/root/proyecto/.env",
            "/root/proyecto/.env.local",
            "/root/proyecto/certs/server.pem",
            "/root/proyecto/client.key",
            "/root/proyecto/app.jks",
            "/root/proyecto/auth.json",
            "/root/proyecto/credentials.json",
            "/root/proyecto/client_secret_123.json",
            "/home/u/.git-credentials",
            "/home/u/.netrc",
            "/home/u/.aws/credentials",
            "/home/u/.gnupg/private-keys-v1.d",
            "/root/.config/gcloud/application_default_credentials.json",
            "/root/.local/share/keyrings/login.keyring",
            "/root/proyecto/.docker/config.json",
            "/root/proyecto/id_rsa",
            "/root/proyecto/id_ed25519",
            ".env",
            ".env.production",
            ".ssh/id_rsa",
            "deploy/server.p12",
        )
        for (path in flagged) assertTrue("debería marcar $path", SensitivePaths.isSensitive(path))
    }

    @Test
    fun ignoresOrdinaryAndTemplateFiles() {
        val safe = listOf(
            "/root/proyecto/README.md",
            "/root/proyecto/src/main.kt",
            "/root/proyecto/foto.jpg",
            "/root/proyecto/.env.example",
            "/root/proyecto/.env.sample",
            "/root/proyecto/.env.template",
            "/root/proyecto/.config/settings.toml",
            "/root/proyecto/id_rsa.pub",
            "/root/proyecto/env.txt",
            "/root/proyecto/.gitignore",
            "/root/proyecto/env",
            "",
        )
        for (path in safe) assertFalse("no debería marcar $path", SensitivePaths.isSensitive(path))
    }

    @Test
    fun scanFolderFindsSensitiveEntriesWithoutFollowingSymlinks() {
        val root = temp.newFolder("proyecto")
        File(root, "README.md").writeText("ok")
        File(root, "sub").mkdirs()
        File(root, "sub/.env").writeText("SECRET=1")
        File(root, "sub/.ssh").mkdirs()
        File(root, "sub/.ssh/id_rsa").writeText("key")
        File(root, "normal.txt").writeText("n")
        val outside = temp.newFile("secret.pem").apply { writeText("pem") }
        Files.createSymbolicLink(File(root, "alias.pem").toPath(), outside.toPath())

        val matches = SensitivePaths.scanFolder(root, "/root/proyecto")
        assertTrue(matches.contains("/root/proyecto/sub/.env"))
        assertTrue(matches.contains("/root/proyecto/sub/.ssh"))
        assertFalse(matches.any { it.contains("alias.pem") })
        assertFalse(matches.any { it.contains("README") })

        val limited = SensitivePaths.scanFolder(root, "/root/proyecto/", maxMatches = 1)
        assertEquals(1, limited.size)
        assertTrue(limited.first().startsWith("/root/proyecto/"))
    }

    @Test
    fun scanFolderHandlesEmptyAndMissingFolders() {
        assertTrue(SensitivePaths.scanFolder(File(temp.root, "no-existe"), "/root/x").isEmpty())
        val empty = temp.newFolder("vacia")
        assertTrue(SensitivePaths.scanFolder(empty, "/root/vacia").isEmpty())
    }
}
