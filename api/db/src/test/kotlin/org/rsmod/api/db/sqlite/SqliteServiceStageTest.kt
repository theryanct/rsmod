package org.rsmod.api.db.sqlite

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.db.DatabaseConfig
import org.rsmod.api.db.migration.FlywayMigration

class SqliteServiceStageTest {
    /** Services save in the default stage, 0. */
    @Test
    fun `the database closes after the services that save`() {
        val config = DatabaseConfig("jdbc:sqlite:", ":memory:", null, null)
        val service =
            SqliteService(config, FlywayMigration(config), SqliteConnection(config), SqliteDatabase())
        assertTrue(service.shutdownStage > 0, "stage ${service.shutdownStage}")
    }
}
