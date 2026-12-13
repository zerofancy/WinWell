package com.winwell.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.FileSystems
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

class ImageRepository {
    private var watchJob: Job? = null
    private var activeWatchService: WatchService? = null

    suspend fun scanFolders(folders: List<String>, includeSubfolders: Boolean): List<Path> =
        withContext(Dispatchers.IO) {
            val results = LinkedHashSet<Path>()
            for (folderStr in folders) {
                val root = runCatching { Paths.get(folderStr) }.getOrNull() ?: continue
                if (!Files.exists(root) || !Files.isDirectory(root)) continue

                val maxDepth = if (includeSubfolders) Int.MAX_VALUE else 1
                runCatching {
                    Files.walkFileTree(
                        root,
                        emptySet<FileVisitOption>(),
                        maxDepth,
                        object : SimpleFileVisitor<Path>() {
                            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                                if (attrs.isRegularFile && isSupportedImage(file)) {
                                    results.add(file.toAbsolutePath().normalize())
                                }
                                return FileVisitResult.CONTINUE
                            }

                            override fun visitFileFailed(file: Path, exc: java.io.IOException?): FileVisitResult {
                                return FileVisitResult.CONTINUE
                            }
                        },
                    )
                }
            }
            results.sortedBy { it.toString().lowercase() }
        }

    fun watchFolders(
        scope: CoroutineScope,
        folders: List<String>,
        includeSubfolders: Boolean,
        onChanged: suspend () -> Unit,
    ) {
        stopWatching()
        if (folders.isEmpty()) return

        watchJob = scope.launch(Dispatchers.IO) {
            val watchService = runCatching { FileSystems.getDefault().newWatchService() }.getOrNull()
                ?: return@launch
            activeWatchService = watchService

            try {
                val registeredDirs = HashSet<Path>()
                fun registerDir(dir: Path) {
                    if (!Files.isDirectory(dir)) return
                    val normalized = dir.toAbsolutePath().normalize()
                    if (registeredDirs.add(normalized)) {
                        runCatching {
                            normalized.register(watchService, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
                        }
                    }
                }

                for (folderStr in folders) {
                    val root = runCatching { Paths.get(folderStr) }.getOrNull() ?: continue
                    if (!Files.isDirectory(root)) continue
                    registerDir(root)
                    if (includeSubfolders) {
                        runCatching {
                            Files.walk(root).use { stream ->
                                stream.filter { Files.isDirectory(it) }.forEach { registerDir(it) }
                            }
                        }
                    }
                }

                var debounceJob: Job? = null
                while (isActive) {
                    val key: WatchKey = try {
                        watchService.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    } catch (_: Exception) {
                        break
                    }

                    val parentDir = key.watchable() as? Path
                    var relevantChange = false
                    for (event in key.pollEvents()) {
                        val kind = event.kind()
                        if (kind == OVERFLOW) {
                            relevantChange = true
                            continue
                        }
                        val rel = event.context() as? Path ?: continue
                        val full = parentDir?.resolve(rel)
                        if (includeSubfolders && kind == ENTRY_CREATE && full != null && Files.isDirectory(full)) {
                            registerDir(full)
                            relevantChange = true
                        } else if (isSupportedImage(rel)) {
                            relevantChange = true
                        }
                    }
                    key.reset()

                    if (relevantChange) {
                        debounceJob?.cancel()
                        debounceJob = launch {
                            delay(600)
                            onChanged()
                        }
                    }
                }
            } finally {
                runCatching { watchService.close() }
                if (activeWatchService === watchService) {
                    activeWatchService = null
                }
            }
        }
    }

    fun stopWatching() {
        watchJob?.cancel()
        watchJob = null
        runCatching { activeWatchService?.close() }
        activeWatchService = null
    }

    companion object {
        val SUPPORTED_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp")

        fun isSupportedImage(path: Path): Boolean {
            val name = path.fileName?.toString() ?: return false
            val dot = name.lastIndexOf('.')
            if (dot < 0 || dot == name.lastIndex) return false
            return name.substring(dot + 1).lowercase() in SUPPORTED_EXTENSIONS
        }
    }
}
