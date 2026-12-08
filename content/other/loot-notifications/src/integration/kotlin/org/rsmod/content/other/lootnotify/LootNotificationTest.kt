package org.rsmod.content.other.lootnotify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.api.market.MarketPrices
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.type.obj.UnpackedObjType

class LootNotificationTest {
    private val prices =
        object : MarketPrices {
            override fun get(type: UnpackedObjType): Int? = if (type.internalName == "rune_platebody") 38_000 else null
        }
    private val script = LootNotificationScript(prices)

    @Test
    fun GameTestState.`valuable and untradeable drop messages follow the toggles and threshold`() = runGameTest {
        val plate = objTypes.values.first { it.internalName == "rune_platebody" }
        val untradeable = objTypes.values.first { !it.tradeable && it.name != "null" && !it.isCert }

        assertEquals(
            "<col=ef1020>Valuable drop: Rune platebody (38,000 coins)</col>",
            script.message(plate, 1, valuable = true, untradeable = false, threshold = 1),
        )
        assertEquals(
            "<col=ef1020>Valuable drop: 2 x Rune platebody (76,000 coins)</col>",
            script.message(plate, 2, valuable = true, untradeable = false, threshold = 50_000),
        )
        assertNull(script.message(plate, 1, valuable = true, untradeable = false, threshold = 50_000))
        assertNull(script.message(plate, 1, valuable = false, untradeable = true, threshold = 1))
        assertEquals(
            "<col=ef1020>Untradeable drop: ${untradeable.name}</col>",
            script.message(untradeable, 1, valuable = false, untradeable = true, threshold = 1),
        )
        assertNull(script.message(untradeable, 1, valuable = true, untradeable = false, threshold = 1))
    }
}
