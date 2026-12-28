package dev.flatworm.app.projects

import dev.flatworm.app.linux.RootfsPaths
import dev.flatworm.app.util.deleteTreeNoFollow
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** Pure naming rules, unit-testable without Android. */
object ProjectRules {
    const val MAX_NAME_LENGTH = 64

    /**
     * Returns a user-facing error message, or null when [rawName] is valid.
     * [existing] is the current project list; [ignore] is the old name during a rename.
     */
    fun validate(rawName: String, existing: Collection<String>, ignore: String? = null): String? {
        val name = rawName.trim()
        if (name.isEmpty()) return "Escribe un nombre para el proyecto."
        if (name.length > MAX_NAME_LENGTH) return "Máximo $MAX_NAME_LENGTH caracteres."
        if (name.any { it == '/' || it == '\\' }) return "El nombre no puede contener / ni \\."
        if (name.any { it.code < 0x20 || it.code == 0x7F }) return "El nombre contiene caracteres no válidos."
        if (name == "." || name == ".." || name.startsWith(".")) return "El nombre no puede empezar por punto."
        val duplicate = existing.any { other ->
            other != ignore && other.equals(name, ignoreCase = true)
        }
        if (duplicate) return "Ya existe un proyecto con ese nombre."
        return null
    }
}

/**
 * Projects are just folders under [RootfsPaths.projectsDir], bind-mounted at
 * `/root/projects` inside the guest. Anything created from the shell shows up
 * here; everything done from the UI is a plain directory operation.
 */
class ProjectStore(private val paths: RootfsPaths) {

    /** Visible project folders: real directories, not hidden, no symlinks. */
    fun list(): List<String> {
        paths.ensureLayout()
        val entries = paths.projectsDir.listFiles() ?: return emptyList()
        return entries.asSequence()
            .filter { file ->
                !file.name.startsWith(".") &&
                    Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                    !Files.isSymbolicLink(file.toPath())
            }
            .map { it.name }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
            .toList()
    }

    fun exists(name: String): Boolean = name in list()

    fun create(rawName: String): Result<String> {
        val name = rawName.trim()
        ProjectRules.validate(name, list())?.let { return Result.failure(IllegalArgumentException(it)) }
        return runCatching {
            paths.ensureLayout()
            val dir = File(paths.projectsDir, name)
            if (dir.exists()) throw IOException("Ya existe una carpeta con ese nombre.")
            if (!dir.mkdirs() && !dir.isDirectory) throw IOException("No se pudo crear la carpeta del proyecto.")
            name
        }
    }

    fun rename(oldName: String, rawNewName: String): Result<String> {
        val existing = list()
        if (oldName !in existing) {
            return Result.failure(IllegalStateException("El proyecto «$oldName» ya no existe."))
        }
        val newName = rawNewName.trim()
        if (newName == oldName) return Result.success(oldName)
        ProjectRules.validate(newName, existing, ignore = oldName)?.let {
            return Result.failure(IllegalArgumentException(it))
        }
        return runCatching {
            val oldDir = File(paths.projectsDir, oldName)
            val newDir = File(paths.projectsDir, newName)
            // Emulated external storage is case-insensitive: "blog" and "Blog"
            // are the same directory there, so newDir.exists() would be true for
            // a case-only rename. Move through a hidden temporary name instead
            // (also valid on case-sensitive filesystems).
            val caseOnly = oldName.equals(newName, ignoreCase = true)
            if (!caseOnly) {
                if (newDir.exists()) throw IOException("Ya existe una carpeta con ese nombre.")
                Files.move(oldDir.toPath(), newDir.toPath())
            } else {
                val tempDir = File(paths.projectsDir, ".flatworm-rename-${UUID.randomUUID()}")
                Files.move(oldDir.toPath(), tempDir.toPath())
                try {
                    Files.move(tempDir.toPath(), newDir.toPath())
                } catch (t: Throwable) {
                    runCatching { if (!oldDir.exists()) Files.move(tempDir.toPath(), oldDir.toPath()) }
                    throw t
                }
            }
            newName
        }
    }

    fun delete(name: String): Result<Unit> {
        if (name !in list()) {
            return Result.failure(IllegalStateException("El proyecto «$name» ya no existe."))
        }
        return runCatching {
            // walkFileTree does not follow symlinks: a link left by an agent into
            // the rootfs is unlinked, never followed out of the project.
            deleteTreeNoFollow(File(paths.projectsDir, name).toPath())
            Unit
        }
    }
}
