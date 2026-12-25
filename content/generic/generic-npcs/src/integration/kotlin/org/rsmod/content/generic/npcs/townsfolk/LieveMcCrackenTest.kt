package org.rsmod.content.generic.npcs.townsfolk

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.varobjs
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.obj.charges.ObjChargeManager
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.map.CoordGrid

/**
 * Lieve McCracken by the Kraken Cove (townsfolk/LieveMcCracken.kt): her Talk-to opens her dialogue (Transcript:Lieve
 * McCracken); tentacles handed in are kept in her varbit; 10 of them enhance a trident.
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class LieveMcCrackenTest {
    class Deps
    @Inject
    constructor(
        val npcT: NpcTInteractions,
        val npcTypes: NpcTypeList,
        val objTypes: ObjTypeList,
        val resume: ResumePauseButtonHandler,
        val charges: ObjChargeManager,
    )

    @Test
    fun GameTestState.`talk-to opens her dialogue`() =
        runInjectedGameTest(Deps::class, null, LieveMcCrackenScript::class) { deps ->
            val lieve = spawnLieve(deps)
            player.opNpc1(lieve)
            advance(ticks = OPEN_TICKS)
            check(chatModal() != null) { "her dialogue didn't open in $OPEN_TICKS ticks; at ${player.coords}" }
        }

    @Test
    fun GameTestState.`noted and unnoted tentacles handed in are gone and her varbit holds the sum`() =
        runInjectedGameTest(Deps::class, null, LieveMcCrackenScript::class, NpcUOpScript::class) { deps ->
            val lieve = spawnLieve(deps)
            val tentacle = obj(deps, "kraken_tentacle")
            val noted = obj(deps, "cert_kraken_tentacle")
            player.setVarBit(LieveVarBits.tentacles_stored, 2)
            player.inv[0] = InvObj(tentacle.id, 1)
            player.inv[1] = InvObj(tentacle.id, 1)
            player.inv[2] = InvObj(noted.id, 5)
            deps.npcT.interact(player, lieve, components.inv_items, 0, tentacle)
            advance(ticks = OPEN_TICKS)
            press(deps, components.chat_left_pbutton) // "I see ya got 7 tentacles there..."
            press(deps, components.chat_left_pbutton) // "Remember, I won't give 'em back..."
            press(deps, components.chatmenu_pbutton, sub = 1) // "Give them to her."
            assertEquals(0, player.count(LieveObjs.kraken_tentacle))
            assertEquals(0, player.count(LieveObjs.cert_kraken_tentacle))
            assertEquals(9, player.vars[LieveVarBits.tentacles_stored])
        }

    @Test
    fun GameTestState.`ten stored and a charged trident give its enhanced form with the same charges`() =
        runInjectedGameTest(Deps::class, null, LieveMcCrackenScript::class, NpcUOpScript::class) { deps ->
            val lieve = spawnLieve(deps)
            val charged = obj(deps, "tots_charged")
            val uncharged = obj(deps, "tots_uncharged")
            player.setVarBit(LieveVarBits.tentacles_stored, 10)
            player.inv[0] = InvObj(uncharged.id, 1)
            deps.charges.addCharges(player.inv, 0, CHARGES, varobjs.charges_32767, 2_500)
            val before = deps.charges.getCharges(player.inv[0], varobjs.charges_32767)
            check(before == CHARGES && player.inv[0]?.id == charged.id) { "set-up: ${player.inv[0]?.id} with $before charges, not ${charged.id} with $CHARGES" }
            deps.npcT.interact(player, lieve, components.inv_items, 0, charged)
            advance(ticks = OPEN_TICKS)
            assertEquals(LieveObjs.tots_i_charged.id, player.inv[0]?.id)
            assertEquals(CHARGES, deps.charges.getCharges(player.inv[0], varobjs.charges_32767))
            assertEquals(0, player.vars[LieveVarBits.tentacles_stored])
        }

    @Test
    fun GameTestState.`a full trident becomes the enhanced one with 2,500 charges`() =
        runInjectedGameTest(Deps::class, null, LieveMcCrackenScript::class, NpcUOpScript::class) { deps ->
            val lieve = spawnLieve(deps)
            val full = obj(deps, "tots")
            player.setVarBit(LieveVarBits.tentacles_stored, 10)
            player.inv[0] = InvObj(full.id, 1)
            deps.npcT.interact(player, lieve, components.inv_items, 0, full)
            advance(ticks = OPEN_TICKS)
            val held = player.inv[0]
            check(held != null && held.id != full.id) { "the full trident wasn't enhanced: ${held?.id}" }
            assertEquals(2_500, deps.charges.getCharges(held, varobjs.charges_32767))
            assertEquals(0, player.vars[LieveVarBits.tentacles_stored])
        }

    @Test
    fun GameTestState.`nine stored refuse the trident and change nothing`() =
        runInjectedGameTest(Deps::class, null, LieveMcCrackenScript::class, NpcUOpScript::class) { deps ->
            val lieve = spawnLieve(deps)
            val charged = obj(deps, "tots_charged")
            val uncharged = obj(deps, "tots_uncharged")
            player.setVarBit(LieveVarBits.tentacles_stored, 9)
            player.inv[0] = InvObj(uncharged.id, 1)
            deps.charges.addCharges(player.inv, 0, CHARGES, varobjs.charges_32767, 2_500)
            check(player.inv[0]?.id == charged.id) { "set-up: ${player.inv[0]?.id}, not the charged trident ${charged.id}" }
            deps.npcT.interact(player, lieve, components.inv_items, 0, charged)
            advance(ticks = OPEN_TICKS)
            check(chatModal() != null) { "she said nothing" }
            assertEquals(charged.id, player.inv[0]?.id)
            assertEquals(CHARGES, deps.charges.getCharges(player.inv[0], varobjs.charges_32767))
            assertEquals(9, player.vars[LieveVarBits.tentacles_stored])
        }

    private fun GameTestScope.spawnLieve(deps: Deps): Npc {
        for (tile in listOf(LIEVE, BESIDE)) allocZoneCollision(tile)
        val type = checkNotNull(deps.npcTypes.values.firstOrNull { it.internalName == "slayer_kraken_cove_lieve" }) { "no npc type" }
        val lieve = spawnNpc(LIEVE, type) { mode = NpcMode.None }
        player.teleport(BESIDE)
        player.clearInv()
        return lieve
    }

    private fun obj(deps: Deps, name: String): UnpackedObjType = deps.objTypes.values.first { it.internalName == name }

    /** Clicks [button] (option [sub] of a menu) and lets the dialogue go on. */
    private fun GameTestScope.press(deps: Deps, button: ComponentType, sub: Int = -1) {
        check(chatModal() != null) { "no dialogue open to press ${button.interfaceId}:${button.component}" }
        client.queue(deps.resume, ResumePauseButton(CombinedId(button.interfaceId, button.component), sub))
        advance(ticks = 2)
    }

    private fun GameTestScope.chatModal() = player.ui.getModalOrNull(components.chatbox_chatmodal)

    private companion object {
        /** Wiki infobox map: 2280,3609. */
        val LIEVE = CoordGrid(2280, 3609, 0)
        val BESIDE = CoordGrid(2281, 3609, 0)
        const val OPEN_TICKS = 4
        const val CHARGES = 1_234
    }
}
