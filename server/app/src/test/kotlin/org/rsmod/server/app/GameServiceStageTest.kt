package org.rsmod.server.app

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.game.GameProcess

class GameServiceStageTest {
    /** Services save in the default stage, 0. */
    @Test
    fun `the game stops before the services that save`() {
        val process =
            object : GameProcess {
                override fun startup() {}

                override fun cycle() {}

                override fun preShutdown() {}

                override fun shutdown() {}
            }
        val service = GameService(process)
        assertTrue(service.shutdownStage < 0, "stage ${service.shutdownStage}")
    }
}
