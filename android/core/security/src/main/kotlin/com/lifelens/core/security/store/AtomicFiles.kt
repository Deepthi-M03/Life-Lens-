package com.lifelens.core.security.store

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Whole-file writes that are either fully applied or not at all: write a temp file, fsync it,
 * then atomically rename it over the target. A crash leaves the old or the new content, never
 * a mix. (A leftover `.tmp` file from a crash is ignored and overwritten next time.)
 */
internal object AtomicFiles {

    fun write(file: File, bytes: ByteArray) {
        val dir = file.parentFile ?: error("no parent directory for $file")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) error("cannot create $dir")
        val tmp = File(dir, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun readOrNull(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

    fun delete(file: File) {
        if (file.exists() && !file.delete()) error("cannot delete $file")
    }
}
