package org.rsmod.api.testing.account

import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.rsmod.api.account.character.CharacterDataStage
import org.rsmod.api.account.character.CharacterMetadataList
import org.rsmod.api.account.character.main.CharacterAccountRepository
import org.rsmod.api.db.DatabaseConfig
import org.rsmod.api.db.DatabaseConnection
import org.rsmod.api.db.migration.FlywayMigration
import org.rsmod.api.db.sqlite.SqliteConnection
import org.rsmod.api.db.sqlite.SqliteDatabase
import org.rsmod.api.realm.Realm
import org.rsmod.game.entity.Player
import org.rsmod.game.type.mod.ModLevelTypeList

/**
 * A real, temp-file SQLite character database for "log out and back in" tests.
 *
 * The file is created on first use: the production Flyway migrations run against it, then the
 * test realm's row and one account + character row (per login name) are inserted through the
 * production [CharacterAccountRepository]. [save] and [load] mirror the production services:
 * - save: `AccountSavingService.saveSegments` ([CharacterAccountRepository.save], then every bound
 *   [CharacterDataStage.Pipeline.save], in one transaction);
 * - load: `AccountLoaderService.handleRequest` ([CharacterAccountRepository
 *   .selectAndCreateMetadataList], then every [CharacterDataStage.Pipeline.append]), and
 *   `AccountLoadResponseHook.createPlayer` (a new [Player] with every metadata transformer, i.e.
 *   the matching [CharacterDataStage.Applier], applied in order).
 *
 * The pipelines are the real `Set<CharacterDataStage.Pipeline>` multibinding from
 * `CharacterModule` (installed in the test scope's injector), so a pipeline added there is covered
 * here without a test change.
 */
public class TestCharacterDatabase
@Inject
constructor(
    private val repository: CharacterAccountRepository,
    private val pipelines: Set<@JvmSuppressWildcards CharacterDataStage.Pipeline>,
    private val modLevelTypes: ModLevelTypeList,
    private val realm: Realm,
) : AutoCloseable {
    private var directory: Path? = null
    private var database: SqliteDatabase? = null

    /** login name -> (account row id, character row id). */
    private val rows = HashMap<String, Pair<Int, Int>>()

    /** The pipeline classes [save] and [load] run (the production multibinding). */
    public val pipelineNames: List<String>
        get() = pipelines.map { it.javaClass.simpleName }.sorted()

    /** The database file, once [save] has created it. */
    public val file: Path?
        get() = directory?.resolve(FILE_NAME)

    /**
     * Saves [player] as the character of [loginName] (created on first save), exactly as a logout
     * save does. Returns the character row id.
     */
    public fun save(player: Player, loginName: String = DEFAULT_LOGIN): Int {
        val database = open()
        // A real login always assigns one (CharacterAccountApplier); test players never get one,
        // and the account row save reads it.
        try {
            player.modLevel
        } catch (_: UninitializedPropertyAccessException) {
            player.modLevel = modLevelTypes.default()
        }
        val (accountId, characterId) = rows.getOrPut(loginName) { createRows(database, loginName) }
        runBlocking {
            database.withTransaction { connection ->
                repository.save(connection, player, accountId, characterId)
                for (pipeline in pipelines) {
                    pipeline.save(connection, player, characterId)
                }
            }
        }
        return characterId
    }

    /**
     * Loads [loginName]'s character into a new, unregistered [Player], exactly as a login does
     * before the player is registered to the world. The caller registers it (and initialises its
     * default invs, as `InvMapInitScript` does on `onPlayerInit`).
     */
    public fun load(loginName: String = DEFAULT_LOGIN): Player {
        val database = checkNotNull(database) { "Nothing was saved yet for '$loginName'." }
        val metadata =
            runBlocking {
                database.withTransaction { connection ->
                    val list =
                        repository.selectAndCreateMetadataList(connection, loginName)
                            ?: error("No character row for login '$loginName'.")
                    for (pipeline in pipelines) {
                        pipeline.append(connection, list)
                    }
                    list
                }
            }
        return createPlayer(metadata)
    }

    /**
     * Loads [loginName] from [copy], a COPY of a server's game.db (bot `login mirror`), through the
     * same repository + pipelines as [load]. The copy's character row is moved to this test realm
     * first (the repository selects by realm), so the copy is written to: never pass a live save.
     * Callers must check the path (BotSession refuses anything outside its own directory).
     */
    public fun loadMirror(copy: Path, loginName: String): Player {
        val path = copy.toAbsolutePath().toString().replace('\\', '/')
        val config = DatabaseConfig("jdbc:sqlite:", path, null, null)
        FlywayMigration(config).migrate()
        val mirror = SqliteDatabase()
        mirror.connect(SqliteConnection(config))
        try {
            val metadata =
                runBlocking {
                    mirror.withTransaction { connection ->
                        connection.insertRealmRow()
                        val move =
                            connection.prepareStatement(
                                "UPDATE characters SET realm_id = ? WHERE account_id = " +
                                    "(SELECT id FROM accounts WHERE lower(login_username) = ?)"
                            )
                        move.use {
                            it.setInt(1, realm.config.id)
                            it.setString(2, loginName.lowercase())
                            it.executeUpdate()
                        }
                        val list =
                            repository.selectAndCreateMetadataList(connection, loginName)
                                ?: error("No character row for login '$loginName' in $copy.")
                        for (pipeline in pipelines) {
                            pipeline.append(connection, list)
                        }
                        list
                    }
                }
            return createPlayer(metadata)
        } finally {
            runCatching { mirror.close() }
        }
    }

    private fun createPlayer(metadata: CharacterMetadataList): Player {
        val player = Player()
        for (transform in metadata) {
            transform.apply(player)
        }
        return player
    }

    private fun createRows(database: SqliteDatabase, loginName: String): Pair<Int, Int> =
        runBlocking {
            database.withTransaction { connection ->
                val accountId =
                    repository.insertOrSelectAccountId(connection, loginName, TEST_PASSWORD_HASH)
                        ?: error("Could not create the account row for '$loginName'.")
                val characterId =
                    repository.insertAndSelectCharacterId(connection, accountId)
                        ?: error("Could not create the character row for '$loginName'.")
                accountId to characterId
            }
        }

    private fun open(): SqliteDatabase {
        database?.let {
            return it
        }
        val dir = Files.createTempDirectory("rsmod-test-characters-")
        val path = dir.resolve(FILE_NAME).toAbsolutePath().toString().replace('\\', '/')
        val config = DatabaseConfig("jdbc:sqlite:", path, null, null)
        FlywayMigration(config).migrate()
        val database = SqliteDatabase()
        database.connect(SqliteConnection(config))
        directory = dir
        this.database = database
        runBlocking { database.withTransaction { it.insertRealmRow() } }
        return database
    }

    /** The migrations only seed realms 1 and 2; `characters.realm_id` is a foreign key. */
    private fun DatabaseConnection.insertRealmRow() {
        val insert =
            prepareStatement("INSERT OR IGNORE INTO realms (id, name, description) VALUES (?, ?, ?)")
        insert.use {
            it.setInt(1, realm.config.id)
            it.setString(2, realm.name)
            it.setString(3, "Test realm")
            it.executeUpdate()
        }
    }

    override fun close() {
        val database = database ?: return
        this.database = null
        runCatching { database.close() }
        directory?.let { dir ->
            runCatching { dir.toFile().deleteRecursively() }
            directory = null
        }
        rows.clear()
    }

    public companion object {
        public const val DEFAULT_LOGIN: String = "playthrough"
        private const val FILE_NAME = "game.db"
        private const val TEST_PASSWORD_HASH = "test-suite"
    }
}
