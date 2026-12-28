package dev.flatworm.app.linux

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Storage layout for Flatworm's Linux runtime.
 *
 *   filesDir/linux/rootfs        private rootfs (executable: agent binaries live here)
 *   filesDir/linux/tmp           host dir bind-mounted as /tmp
 *   filesDir/linux/install.properties  marker written only after base packages land
 *   cacheDir/rootfs-downloads    downloaded tarballs
 *   externalFilesDir/projects    project folders, bind-mounted at /root/projects
 *
 * Only the projects folder is exposed outside private storage. `/root` stays
 * on the rootfs so agent binaries installed under `~/.local/bin`, `~/.opencode/bin`
 * or `~/.grok/bin` never end up on storage that Android mounts noexec.
 */
class RootfsPaths(context: Context) {
    val appContext: Context = context.applicationContext

    private val appInfo = appContext.applicationInfo

    val nativeLibDir: File = File(appInfo.nativeLibraryDir)
    val prootFile: File = File(nativeLibDir, "libproot.so")
    val loaderFile: File = File(nativeLibDir, "libproot-loader.so")

    val baseDir: File = File(appContext.filesDir, "linux")
    val rootfsDir: File = File(baseDir, "rootfs")
    val tmpDir: File = File(baseDir, "tmp")
    val markerFile: File = File(baseDir, "install.properties")
    val downloadsDir: File = File(appContext.cacheDir, "rootfs-downloads")

    /** Projects live in app-specific external storage when available (USB/MTP reachable). */
    val projectsDir: File = (appContext.getExternalFilesDir(null) ?: appContext.filesDir).let { File(it, "projects") }

    fun ensureLayout() {
        listOf(baseDir, tmpDir, downloadsDir, projectsDir).forEach { it.mkdirs() }
    }

    fun rootfsFile(guestPath: String): File = File(rootfsDir, guestPath.trimStart('/'))

    /** proot and its ELF loader are shipped as lib*.so in jniLibs. */
    fun assertProotBinaries() {
        val missing = listOf(prootFile, loaderFile).filter {
            !it.isFile || it.length() == 0L || !it.canExecute()
        }
        if (missing.isNotEmpty()) {
            throw IOException(
                "No se encontraron los binarios de proot en ${nativeLibDir.absolutePath}: " +
                    missing.joinToString { it.name } +
                    ". El APK debe incluir jniLibs para esta ABI (${appInfo.nativeLibraryDir}).",
            )
        }
    }
}
