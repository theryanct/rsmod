package org.rsmod.api.server.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.notExists
import kotlin.io.path.writeText
import org.rsmod.api.parsers.toml.Toml

public class ServerConfigLoader @Inject constructor(@Toml private val objectMapper: ObjectMapper) {
    private val logger = InlineLogger()

    public fun loadOrCreate(file: Path): ServerConfig =
        if (file.exists()) {
            load(file)
        } else {
            // Not create(): another JVM may write the file between the check above and its
            // require. Both write the same defaults (rsmod-backlog#314).
            writeDefault(file)
        }

    /** A field the file leaves out takes its [ServerConfig] default; an empty file is all defaults. */
    public fun load(file: Path): ServerConfig =
        if (file.fileSize() == 0L) {
            ServerConfig()
        } else {
            objectMapper.readValue(file.toFile(), ServerConfig::class.java)
        }

    public fun create(file: Path): ServerConfig {
        require(file.notExists()) { "File already exists: ${file.toAbsolutePath()}" }
        return writeDefault(file)
    }

    private fun writeDefault(file: Path): ServerConfig {
        val config = createDefault()
        val contents = objectMapper.writeValueAsString(config.toWriteConfig())
        writeAtomically(file, contents)
        logger.info { "Created default server config in file: $file" }
        return config
    }

    /**
     * rsmod-backlog#314: written whole to a temp file beside [file], then moved into place, so a
     * reader never sees a half-written config (test JVMs share .data/server.toml). Two writers
     * write the same defaults, so the last move winning is harmless.
     */
    private fun writeAtomically(file: Path, contents: String) {
        val dir = file.toAbsolutePath().parent
        val temp = Files.createTempFile(dir, "${file.fileName}.", ".tmp")
        try {
            temp.writeText(contents)
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (notAtomic: AtomicMoveNotSupportedException) {
                logger.debug { "Server config: no atomic move here (${notAtomic.message}); a plain replace." }
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun createDefault(): ServerConfig {
        return ServerConfig(realm = ServerConfig.DEFAULT_REALM, world = ServerConfig.DEFAULT_WORLD, firstLaunch = true)
    }

    // We want to strip the `firstLaunch` flag in the config that will be written to disk.
    private fun ServerConfig.toWriteConfig() = copy(firstLaunch = false)
}
