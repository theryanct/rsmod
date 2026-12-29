package org.rsmod.api.server.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.PropertyNamingStrategies
import com.fasterxml.jackson.dataformat.toml.TomlFactory
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * rsmod-backlog#314: a missing config is written whole; a damaged one (empty, or a field left out)
 * stops the boot instead of starting under the default realm.
 */
class ServerConfigLoaderTest {
    // As the toml module's mapper (ObjectMapperProvider) builds it.
    private val loader =
        ServerConfigLoader(
            ObjectMapper(TomlFactory())
                .registerKotlinModule()
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        )

    @Test
    fun `a config without realm is refused`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        file.writeText("world = 2\nfirst_launch = false\n")
        val refused = assertThrows(IllegalStateException::class.java) { loader.loadOrCreate(file) }
        assertTrue("can't be used" in refused.message.orEmpty()) { refused.message }
    }

    @Test
    fun `a config without world is refused`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        file.writeText("realm = 'dev'\nfirst_launch = false\n")
        val refused = assertThrows(IllegalStateException::class.java) { loader.loadOrCreate(file) }
        assertTrue("can't be used" in refused.message.orEmpty()) { refused.message }
    }

    @Test
    fun `an empty config is refused`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        file.writeText("")
        val refused = assertThrows(IllegalStateException::class.java) { loader.loadOrCreate(file) }
        assertTrue("it is empty" in refused.message.orEmpty()) { refused.message }
    }

    @Test
    fun `a missing config is written whole and leaves no temp file`(@TempDir dir: Path) {
        val file = dir.resolve("server.toml")
        val created = loader.loadOrCreate(file)
        assertEquals(ServerConfig.DEFAULT_REALM, created.realm)
        assertEquals(listOf(file), dir.listDirectoryEntries())
        assertEquals(created.copy(firstLaunch = false), loader.load(file))
    }
}
