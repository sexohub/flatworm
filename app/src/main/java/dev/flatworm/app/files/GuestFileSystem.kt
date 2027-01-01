package dev.flatworm.app.files

import dev.flatworm.app.util.deleteTreeNoFollow
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** User-facing filesystem error (already localized to Spanish). */
class GuestFsException(message: String) : Exception(message)

/** A guest path resolved to the real host file the app process can open. */
data class ResolvedGuestPath(val guestPath: String, val hostFile: File)

/** One row in a browsed folder. Symlink fields describe the *resolved* target. */
data class GuestEntry(
    val name: String,
    val guestPath: String,
    val isDirectory: Boolean,
    val isFile: Boolean,
    val isSymlink: Boolean,
    val isBroken: Boolean,
    val sizeBytes: Long?,
    val modifiedAtMs: Long?,
)

/** A selected entry ready to be shared, zipped, opened or exported. */
data class ResolvedShareItem(
    val guestPath: String,
    val name: String,
    val hostFile: File,
    val isDirectory: Boolean,
)

/**
 * Direct, proot-free access to the guest filesystem.
 *
 * The rootfs lives in the app's private storage (`filesDir/linux/rootfs`), the
 * projects folder in app-specific external storage and `/tmp` in private
 * storage, so the app process can read them with plain file APIs. Symlinks are
 * resolved with *guest* semantics: an absolute link like `/usr/bin/x` points
 * inside the rootfs, never to Android's `/usr/bin`; `/proc`, `/sys` and `/dev`
 * are proot's virtual mounts and are not browsable. The resolver walks guest
 * components and maps to the host only at the end, so `..` can never climb out
 * of a mounted folder into the Android filesystem.
 */
class GuestFileSystem(
    private val rootfsDir: File,
    private val projectsDir: File,
    private val tmpDir: File,
    private val trashStore: TrashStore = TrashStore(
        internalDir = File(rootfsDir.parentFile ?: rootfsDir, "trash"),
        externalDir = File(projectsDir.parentFile ?: projectsDir, ".trash"),
    ),
) {

    fun resolve(guestPath: String, followLast: Boolean = true): ResolvedGuestPath {
        val normalized = GuestPath.normalize(guestPath)
            ?: throw GuestFsException("Ruta no válida.")
        val remaining = ArrayDeque<String>()
        remaining.addAll(normalized.split('/').filter { it.isNotEmpty() })
        val resolved = ArrayList<String>()
        var hops = 0

        while (remaining.isNotEmpty()) {
            val component = remaining.removeFirst()
            if (component.isEmpty() || component == ".") continue
            if (component == "..") {
                if (resolved.isNotEmpty()) resolved.removeAt(resolved.lastIndex)
                continue
            }
            resolved.add(component)
            if (remaining.isEmpty() && !followLast) break

            val currentGuest = "/" + resolved.joinToString("/")
            val host = hostForGuest(currentGuest)
            val isLink = runCatching { Files.isSymbolicLink(host.toPath()) }.getOrDefault(false)
            if (!isLink) continue

            hops++
            if (hops > MAX_SYMLINK_HOPS) {
                throw GuestFsException("Demasiados enlaces simbólicos en «$normalized».")
            }
            val target = try {
                Files.readSymbolicLink(host.toPath()).toString()
            } catch (t: Throwable) {
                throw GuestFsException("No se pudo leer el enlace «${GuestPath.nameOf(currentGuest)}».")
            }
            // The link itself is not part of the resolved target.
            resolved.removeAt(resolved.lastIndex)
            val targetParts = target.split('/').filter { it.isNotEmpty() }
            // Absolute targets are guest-rooted; relative targets stay in the
            // link's parent folder (already in [resolved]).
            if (target.startsWith("/")) resolved.clear()
            for (i in targetParts.indices.reversed()) remaining.addFirst(targetParts[i])
        }

        val guest = "/" + resolved.joinToString("/")
        return ResolvedGuestPath(guest, hostForGuest(guest))
    }

    /** Lists a folder, directories first, case-insensitive; hidden files included. */
    fun list(guestPath: String): List<GuestEntry> {
        val normalized = GuestPath.normalize(guestPath) ?: throw GuestFsException("Ruta no válida.")
        val resolved = resolve(normalized)
        val directory = resolved.hostFile
        if (!directory.exists()) throw GuestFsException("La carpeta ya no existe.")
        if (!directory.isDirectory) throw GuestFsException("No es una carpeta.")
        val children = directory.listFiles() ?: throw GuestFsException("No se pudo leer la carpeta.")
        val hideVirtual = resolved.guestPath == GuestPath.ROOT

        return children.asSequence()
            .filter { child -> !(hideVirtual && GuestPath.isVirtualName(child.name)) }
            .mapNotNull { child ->
                buildEntry(child, GuestPath.join(normalized, child.name))
            }
            .sortedWith(
                compareBy<GuestEntry> { !it.isDirectory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.name },
            )
            .toList()
    }

    fun createDirectory(parentGuestPath: String, rawName: String): String =
        createEntry(parentGuestPath, rawName, directory = true)

    fun createFile(parentGuestPath: String, rawName: String): String =
        createEntry(parentGuestPath, rawName, directory = false)

    fun rename(guestPath: String, rawNewName: String): String {
        val normalized = GuestPath.normalize(guestPath) ?: throw GuestFsException("Ruta no válida.")
        val newName = validatedName(rawNewName)
        val resolved = resolve(normalized, followLast = false)
        // Check protection against the *resolved* guest path so a symlink
        // alias (e.g. /root/projects-alias/p1) cannot bypass it.
        ensureModifiable(resolved.guestPath)
        val source = resolved.hostFile
        if (!Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("El elemento ya no existe.")
        }
        if (newName == source.name) return normalized

        val parentGuest = GuestPath.parent(normalized)
            ?: throw GuestFsException("No se puede renombrar la raíz.")
        val parent = resolve(parentGuest).hostFile
        val dest = File(parent, newName)
        val caseOnly = source.name.equals(newName, ignoreCase = true)
        if (!caseOnly && Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("Ya existe un elemento con ese nombre.")
        }
        try {
            if (caseOnly) {
                // Emulated external storage is case-insensitive: "blog" and
                // "Blog" are the same directory, so go through a temporary name.
                val temp = File(parent, ".flatworm-rename-${UUID.randomUUID()}")
                Files.move(source.toPath(), temp.toPath())
                try {
                    Files.move(temp.toPath(), dest.toPath())
                } catch (t: Throwable) {
                    runCatching { if (!Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.move(temp.toPath(), source.toPath()) }
                    throw t
                }
            } else {
                Files.move(source.toPath(), dest.toPath())
            }
        } catch (t: Throwable) {
            if (t is GuestFsException) throw t
            throw GuestFsException("No se pudo renombrar «${source.name}».")
        }
        return GuestPath.join(parentGuest, newName)
    }

    /** Deletes a file, folder tree or the symlink itself; never follows links out. */
    fun delete(guestPath: String) {
        val normalized = GuestPath.normalize(guestPath) ?: throw GuestFsException("Ruta no válida.")
        val resolved = resolve(normalized, followLast = false)
        // Use the resolved guest path: following parent symlinks must not let
        // /root/alias-to-projects/<project> evade the project protection.
        ensureModifiable(resolved.guestPath)
        val target = resolved.hostFile.toPath()
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("«${GuestPath.nameOf(normalized)}» ya no existe.")
        }
        deleteTreeNoFollow(target)
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("No se pudo eliminar «${GuestPath.nameOf(normalized)}».")
        }
    }

    /** Resolves an entry for sharing/exporting; only folders and regular files are allowed. */
    fun resolveForShare(guestPath: String): ResolvedShareItem {
        val normalized = GuestPath.normalize(guestPath) ?: throw GuestFsException("Ruta no válida.")
        if (normalized == GuestPath.ROOT) throw GuestFsException("No se puede compartir la raíz del entorno.")
        val resolved = resolve(normalized)
        val name = GuestPath.nameOf(normalized).ifEmpty { resolved.hostFile.name }
        val attrs = readAttrs(resolved.hostFile.toPath(), follow = true)
            ?: throw GuestFsException("«$name» ya no existe.")
        if (!attrs.isDirectory && !attrs.isRegularFile) {
            throw GuestFsException("«$name» no es un archivo normal.")
        }
        return ResolvedShareItem(
            guestPath = normalized,
            name = name,
            hostFile = resolved.hostFile,
            isDirectory = attrs.isDirectory,
        )
    }

    // ------------------------------------------------------------------
    // Papelera: mover en vez de borrar, restaurar y deshacer
    // ------------------------------------------------------------------

    fun trash(guestPath: String, batchId: String = UUID.randomUUID().toString()): TrashEntry {
        val normalized = GuestPath.normalize(guestPath) ?: throw GuestFsException("Ruta no válida.")
        val resolved = resolve(normalized, followLast = false)
        ensureModifiable(resolved.guestPath)
        val source = resolved.hostFile
        val name = GuestPath.nameOf(resolved.guestPath).ifEmpty { source.name }
        val attrs = readAttrs(source.toPath(), follow = false)
            ?: throw GuestFsException("«$name» ya no existe.")
        if (!Files.exists(source.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("«$name» ya no existe.")
        }
        // Project files live on external storage; keep their trash on the same
        // filesystem so the move is an atomic rename. Everything else
        // (rootfs and /tmp) shares filesDir/linux with the internal trash.
        val domain = if (resolved.guestPath == GuestPath.PROJECTS ||
            resolved.guestPath.startsWith("${GuestPath.PROJECTS}/")
        ) {
            TrashDomain.EXTERNAL
        } else {
            TrashDomain.INTERNAL
        }
        return try {
            trashStore.moveToTrash(
                source = source,
                domain = domain,
                originalGuestPath = resolved.guestPath,
                name = name,
                isDirectory = attrs.isDirectory,
                batchId = batchId,
            )
        } catch (t: Throwable) {
            throw GuestFsException("No se pudo mover «$name» a la papelera.")
        }
    }

    fun listTrash(): List<TrashEntry> = trashStore.entries()

    /** Restores one trashed item to its original guest path; fails if it is occupied. */
    fun restoreFromTrash(id: String): TrashEntry {
        val entry = trashStore.entries().firstOrNull { it.id == id }
            ?: throw GuestFsException("El elemento ya no está en la papelera.")
        val original = GuestPath.normalize(entry.originalGuestPath)
            ?: throw GuestFsException("La ruta original no es válida.")
        ensureModifiable(original)
        val parentGuest = GuestPath.parent(original)
            ?: throw GuestFsException("No se puede restaurar en la raíz.")
        GuestPath.validateName(entry.name)?.let { throw GuestFsException("El nombre guardado no es válido.") }
        val parent = resolve(parentGuest).hostFile
        if (!parent.isDirectory) throw GuestFsException("La carpeta original ya no existe.")
        val destination = File(parent, entry.name)
        if (Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("Ya existe «${entry.name}» en $parentGuest.")
        }
        try {
            trashStore.restore(entry, destination)
        } catch (e: FileAlreadyExistsException) {
            throw GuestFsException("Ya existe «${entry.name}» en $parentGuest.")
        } catch (t: Throwable) {
            throw GuestFsException("No se pudo restaurar «${entry.name}».")
        }
        return entry
    }

    /** Restores every item of a delete batch (shallowest original paths first). */
    fun restoreTrashBatch(batchId: String): TrashRestoreResult {
        val pending = trashStore.entries()
            .filter { it.batchId == batchId }
            .sortedBy { it.originalGuestPath.length }
        var restored = 0
        var failed = 0
        var firstError: String? = null
        for (entry in pending) {
            runCatching { restoreFromTrash(entry.id) }
                .onSuccess { restored++ }
                .onFailure { t ->
                    failed++
                    if (firstError == null) firstError = t.message ?: "No se pudo restaurar «${entry.name}»."
                }
        }
        return TrashRestoreResult(restored, failed, firstError)
    }

    fun emptyTrash() {
        try {
            trashStore.empty()
        } catch (t: Throwable) {
            throw GuestFsException("No se pudo vaciar la papelera.")
        }
    }

    /** Old or oversized trash is removed off the main thread at startup/on demand. */
    fun pruneTrash(
        maxAgeMs: Long = TrashStore.DEFAULT_MAX_AGE_MS,
        maxTotalBytes: Long = TrashStore.DEFAULT_MAX_TOTAL_BYTES,
    ) {
        runCatching { trashStore.prune(maxAgeMs, maxTotalBytes) }
    }

    // ------------------------------------------------------------------

    private fun createEntry(parentGuestPath: String, rawName: String, directory: Boolean): String {
        val name = validatedName(rawName)
        val parentNormalized = GuestPath.normalize(parentGuestPath) ?: throw GuestFsException("Ruta no válida.")
        val parent = resolve(parentNormalized).hostFile
        if (!parent.isDirectory) throw GuestFsException("La carpeta de destino no existe.")
        val target = File(parent, name)
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw GuestFsException("Ya existe un elemento con ese nombre.")
        }
        try {
            if (directory) Files.createDirectory(target.toPath()) else Files.createFile(target.toPath())
        } catch (t: IOException) {
            throw GuestFsException(if (directory) "No se pudo crear la carpeta." else "No se pudo crear el archivo.")
        }
        return GuestPath.join(parentNormalized, name)
    }

    private fun validatedName(raw: String): String {
        GuestPath.validateName(raw)?.let { throw GuestFsException(it) }
        return raw.trim()
    }

    private fun ensureModifiable(normalized: String) {
        if (!GuestPath.isProtectedFromModify(normalized)) return
        throw GuestFsException(
            when {
                GuestPath.parent(normalized) == GuestPath.PROJECTS ->
                    "Los proyectos se renombran o eliminan desde la pantalla de Proyectos."

                GuestPath.parent(normalized) == GuestPath.ROOT ->
                    "Las carpetas y archivos raíz del sistema no se pueden renombrar ni eliminar desde Archivos."

                else ->
                    "Esa carpeta es parte del sistema y no se puede modificar desde Archivos."
            },
        )
    }

    private fun hostForGuest(normalizedGuest: String): File {
        if (GuestPath.isVirtual(normalizedGuest)) {
            throw GuestFsException("Las carpetas /proc, /sys y /dev son virtuales de proot y no se pueden explorar.")
        }
        return when {
            normalizedGuest == GuestPath.TMP || normalizedGuest.startsWith("${GuestPath.TMP}/") -> {
                mountFile(tmpDir, normalizedGuest.removePrefix(GuestPath.TMP))
            }
            normalizedGuest == GuestPath.PROJECTS || normalizedGuest.startsWith("${GuestPath.PROJECTS}/") -> {
                mountFile(projectsDir, normalizedGuest.removePrefix(GuestPath.PROJECTS))
            }
            else -> mountFile(rootfsDir, normalizedGuest)
        }
    }

    private fun mountFile(mountDir: File, guestSuffix: String): File {
        val relative = guestSuffix.trim('/')
        return if (relative.isEmpty()) mountDir else File(mountDir, relative)
    }

    private fun buildEntry(child: File, childGuest: String): GuestEntry? {
        val base = readAttrs(child.toPath(), follow = false) ?: return null
        if (!base.isSymbolicLink) {
            return GuestEntry(
                name = child.name,
                guestPath = childGuest,
                isDirectory = base.isDirectory,
                isFile = base.isRegularFile,
                isSymlink = false,
                isBroken = false,
                sizeBytes = if (base.isRegularFile) base.size() else null,
                modifiedAtMs = base.lastModifiedTime().toMillis(),
            )
        }
        // Symlink: resolve with guest semantics to know if it is navigable and
        // how big its target is; loops and dangling links just show as broken.
        var isDirectory = false
        var isFile = false
        var broken = true
        var size: Long? = null
        var modifiedAtMs: Long? = null
        try {
            val target = resolve(childGuest).hostFile
            val targetAttrs = readAttrs(target.toPath(), follow = true)
            if (targetAttrs != null) {
                isDirectory = targetAttrs.isDirectory
                isFile = targetAttrs.isRegularFile
                if (isFile) size = targetAttrs.size()
                modifiedAtMs = targetAttrs.lastModifiedTime().toMillis()
                // A link to a device/FIFO/socket is not broken, just not usable.
                broken = !isDirectory && !isFile
            }
        } catch (_: GuestFsException) {
            broken = true
        }
        return GuestEntry(
            name = child.name,
            guestPath = childGuest,
            isDirectory = isDirectory,
            isFile = isFile,
            isSymlink = true,
            isBroken = broken,
            sizeBytes = size,
            modifiedAtMs = modifiedAtMs,
        )
    }

    private fun readAttrs(path: Path, follow: Boolean): BasicFileAttributes? = runCatching {
        if (follow) {
            Files.readAttributes(path, BasicFileAttributes::class.java)
        } else {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }
    }.getOrNull()

    companion object {
        const val MAX_SYMLINK_HOPS = 40
    }
}
