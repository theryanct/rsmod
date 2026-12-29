package org.rsmod.api.server.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.dataformat.toml.TomlFactory
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** rsmod-backlog#314: a partial or empty config loads with defaults; a new one is written whole. */
class ServerConfigLoaderTest {
    // As the toml module's mapper (ObjectMapperProvider) builds it.
    private val loader =
        ServerConfigLoader(
            ObjectMapper(TomlFactory())
                .registerKotlinModule()
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        )

    @Test
    fun `a config without realm loads with the default realm`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        file.writeText("world = 2\n")
        assertEquals(ServerConfig(realm = ServerConfig.DEFAULT_REALM, world = 2), loader.load(file))
    }

    @Test
    fun `an empty config loads as all defaults`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        file.writeText("")
        assertEquals(ServerConfig(), loader.load(file))
    }

    @Test
    fun `a missing config is written whole and leaves no temp file`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        val created = loader.loadOrCreate(file)
        assertEquals(listOf(file), dir.listDirectoryEntries())
        assertEquals(created.copy(firstLaunch = false), loader.load(file))
    }
}
