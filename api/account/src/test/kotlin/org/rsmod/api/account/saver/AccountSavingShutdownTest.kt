package org.rsmod.api.account.saver

import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.rsmod.api.account.character.CharacterDataStage
import org.rsmod.api.account.character.CharacterMetadataList
import org.rsmod.api.account.character.main.CharacterAccountApplier
import org.rsmod.api.account.character.main.CharacterAccountRepository
import org.rsmod.api.account.saver.request.AccountSaveRequest
import org.rsmod.api.account.saver.request.AccountSaveResponse
import org.rsmod.api.db.DatabaseConfig
import org.rsmod.api.db.DatabaseConnection
import org.rsmod.api.db.sqlite.SqliteConnection
import org.rsmod.api.db.sqlite.SqliteDatabase
import org.rsmod.api.realm.Realm
import org.rsmod.game.entity.Player
import org.rsmod.game.type.mod.ModLevelTypeBuilder
import org.rsmod.game.type.mod.ModLevelTypeList
import org.rsmod.game.type.varp.VarpTypeList

@Timeout(60)
class AccountSavingShutdownTest {
    /** The server cancels the saving loop while it is writing the first of three queued saves. */
    @Test
    fun `saves taken from the queue but not written yet are written at shutdown`() = runBlocking {
        val written = mutableListOf<Int>()
        val answers = mutableListOf<AccountSaveResponse>()
        var loop: Job? = null
        val service = createService { characterId ->
            written += characterId
            loop?.cancel()
        }
        for (id in 1..3) {
            service.queue(AccountSaveRequest(id, id, createPlayer(), { answers += it }))
        }

        loop = launch { service.run() }
        loop.join()
        service.shutdown()

        assertEquals(listOf(1, 2, 3), written)
        assertEquals(3, answers.filterIsInstance<AccountSaveResponse.Success>().size, "$answers")
    }

    private fun createPlayer(): Player {
        val player = Player()
        player.modLevel = ModLevelTypeBuilder("player").build(0)
        return player
    }

    private suspend fun createService(onSave: (Int) -> Unit): AccountSavingService {
        val database = SqliteDatabase()
        database.connect(SqliteConnection(DatabaseConfig("jdbc:sqlite:", ":memory:", null, null)))
        database.withTransaction { connection ->
            for (table in TABLES) {
                connection.prepareStatement(table).use { it.executeUpdate() }
            }
        }
        val pipeline =
            object : CharacterDataStage.Pipeline {
                override fun append(
                    connection: DatabaseConnection,
                    metadata: CharacterMetadataList,
                ) {}

                override fun save(connection: DatabaseConnection, player: Player, characterId: Int) =
                    onSave(characterId)
            }
        val repository =
            CharacterAccountRepository(
                ObjectMapper(),
                Realm("test"),
                CharacterAccountApplier(ModLevelTypeList(mutableMapOf())),
                VarpTypeList(mutableMapOf()),
            )
        return AccountSavingService(database, repository, setOf(pipeline))
    }

    private companion object {
        /** The columns that `CharacterAccountRepository.save` writes. */
        val TABLES =
            listOf(
                "CREATE TABLE accounts (id INTEGER, display_name TEXT, known_device INTEGER, modlevel TEXT)",
                "CREATE TABLE characters (id INTEGER, x INTEGER, z INTEGER, level INTEGER, varps TEXT, " +
                    "last_login TEXT, last_logout TEXT, run_energy INTEGER, xp_rate_in_hundreds INTEGER)",
            )
    }
}
