package org.rsmod.content.skills.magic.utility

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.objs.OpObjT
import net.rsprot.protocol.game.outgoing.interfaces.IfSetEventsV2
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.net.rsprot.handlers.OpObjTHandler
import org.rsmod.api.registry.obj.ObjRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Ryan (Varrock rooftop, 2026-11-29): Telekinetic Grab on a mark of grace did nothing. The client
 * did send the cast (input.log 16:51:25/28: OpObjT on 218:30 from 3208,3414,3), so the spellbook's
 * target mask was fine; the mark had spawned at 3205,3417,3, inside the slate roof
 * (fai_varrock_roofkit_slate: blockwalk + blockrange), so neither Take (REACH_REFUSED) nor the
 * spell's line of sight could reach it. agility.tsv now spawns it on the clothesline ledge.
 *
 * Every cast here is the client's real path: the spellbook overlay open, the effective target
 * mask for the spell component (server IF_SETEVENTS when sent, else the cache's static events, as
 * the client reads them) checked for the target, then an OpObjT packet queued on the test client
 * and handled by the real [OpObjTHandler].
 */
@Execution(ExecutionMode.SAME_THREAD)
class TelegrabTargetTest {
    class Deps @Inject constructor(val opObjT: OpObjTHandler, val objs: ObjRegistry)

    @Test
    fun GameTestState.`telegrab pulls a ground item from 6 tiles away into the inventory`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            allocZoneCollision(OPEN_FROM)
            prepare(OPEN_FROM)
            val coins = obj("coins")
            val target = OPEN_FROM.translateX(6)
            objRepo.add(coins, target, duration = 500, receiver = player, count = 25)

            val mask = openSpellbookAndMask(telegrab)
            println("TELEGRAB: effective mask=0x${mask.toString(16)} serverSent=${serverSent(telegrab)}")
            assertTrue(mask and IfEvent.TgtObj.bitmask != 0L) { "telegrab offers no ground-item target (mask $mask)" }

            cast(deps, telegrab, coins, target)
            advanceUntil({ player.inv.count(coins) == 25 }, timeoutTicks = 10) {
                "Telegrab from $OPEN_FROM to $target: inv=${player.inv.count(coins)} messages=${messages()}"
            }
            assertTrue(deps.objs.findAll(target).none { it.type == coins.id }) { "The coins stayed on the ground." }
        }

    @Test
    fun GameTestState.`telegrab takes the varrock rooftop mark of grace from the clothesline ledge`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            val grace = obj("grace")
            prepare(VARROCK_LEDGE)
            objRepo.add(grace, VARROCK_MARK, duration = 1000, receiver = player)
            openSpellbookAndMask(telegrab)

            cast(deps, telegrab, grace, VARROCK_MARK)
            advanceUntil({ player.inv.count(grace) == 1 }, timeoutTicks = 10) {
                "Telegrab $VARROCK_LEDGE -> $VARROCK_MARK: messages=${messages()}"
            }
            println("TELEGRAB VARROCK: mark at $VARROCK_MARK grabbed from $VARROCK_LEDGE")
        }

    /**
     * Ryan's live state: the level-up box (Agility) was open and suspended when he cast. The cast
     * closes it (clearpendingaction) and still grabs the mark.
     */
    @Test
    fun GameTestState.`telegrab works with the level-up box open`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            val grace = obj("grace")
            prepare(VARROCK_LEDGE)
            objRepo.add(grace, VARROCK_MARK, duration = 1000, receiver = player)
            openSpellbookAndMask(telegrab)
            player.withProtectedAccess { levelUpBox(null, emptyList(), "Agility level up", "Well done") }
            advance()
            println("TELEGRAB LEVELUP: modals=${player.ui.modals.values} coroutine=${player.activeCoroutine}")

            cast(deps, telegrab, grace, VARROCK_MARK)
            advanceUntil({ player.inv.count(grace) == 1 }, timeoutTicks = 10) {
                "Telegrab with the level-up box open: messages=${messages()} modals=${player.ui.modals.values}"
            }
        }

    /**
     * The old spawn tile, inside the slate roof (Ryan's cast: OpObjT logged OK, nothing happened).
     * Whatever the line of sight says, the cast must never be silent: either the mark arrives or
     * the player is told why.
     */
    @Test
    fun GameTestState.`the old varrock mark tile inside the slate roof is never a silent cast`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            val grace = obj("grace")
            prepare(VARROCK_LEDGE)
            objRepo.add(grace, OLD_VARROCK_MARK, duration = 1000, receiver = player)
            openSpellbookAndMask(telegrab)
            val onGround = deps.objs.findAll(OLD_VARROCK_MARK).count { it.type == grace.id }
            val los = realLos(VARROCK_LEDGE, OLD_VARROCK_MARK)
            val flags =
                listOf(OLD_VARROCK_MARK, CoordGrid(3207, 3415, 3), CoordGrid(3206, 3416, 3), VARROCK_MARK).joinToString {
                    "$it=0x${realFlags(it).toString(16)}"
                }

            cast(deps, telegrab, grace, OLD_VARROCK_MARK)
            val seen = ArrayList<String>()
            for (tick in 1..10) {
                seen += messages()
                if (player.inv.count(grace) == 1 || seen.isNotEmpty()) break
                advance()
            }
            println(
                "TELEGRAB OLD VARROCK TILE: onGround=$onGround los=$los flags=[$flags] inv=${player.inv.count(grace)} " +
                    "messages=$seen modals=${player.ui.modals.values} delayed=${player.isDelayed}"
            )
            assertTrue(player.inv.count(grace) == 1 || seen.isNotEmpty()) {
                "Silent cast: onGround=$onGround los=$los flags=[$flags]"
            }
        }

    /**
     * Scale-out: every targeted spell component of the four books (cache 243, magic_spellbook): the
     * mask the client uses (server IF_SETEVENTS if any, else the cache static events) must carry
     * exactly the cache's target bits. The server sends no IF_SETEVENTS on magic_spellbook, so
     * this pins that it stays that way (an if_setevents range sent without the target bits would
     * silently drop the spell's targets, the failure this test was written to rule out).
     */
    @Test
    fun GameTestState.`every targeted spell keeps the cache target mask`() =
        runSpellTest { _ ->
            prepare(OPEN_FROM.also { allocZoneCollision(it) })
            val spells =
                cacheTypes.components.values.filter { comp ->
                    comp.internalName?.startsWith("magic_spellbook:") == true && TARGETS.any { comp.hasEvent(it) }
                }
            check(spells.size > 50) { "Only ${spells.size} targeted spell components decoded." }
            client.clearOutgoing()
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
            advance()
            val byMask = sortedMapOf<String, Int>()
            val mismatches = ArrayList<String>()
            for (comp in spells) {
                val cache = TARGETS.filter { comp.hasEvent(it) }.toSet()
                val effective = TARGETS.filter { effectiveMask(comp) and it.bitmask != 0L }.toSet()
                byMask.merge(cache.joinToString("+") { it.name }, 1, Int::plus)
                if (cache != effective) mismatches += "${comp.internalName}: cache=$cache client=$effective"
            }
            println("TELEGRAB SCALE-OUT: ${spells.size} targeted spells, masks=$byMask, mismatches=${mismatches.size}")
            mismatches.forEach { println("TELEGRAB SCALE-OUT MISMATCH: $it") }
            assertTrue(mismatches.isEmpty()) { mismatches.joinToString("\n") }
        }

    private fun GameTestScope.prepare(at: CoordGrid) {
        player.clearInv()
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        player.inv[26] = InvObj(obj("airrune"), 10)
        player.inv[27] = InvObj(obj("lawrune"), 10)
        player.teleport(at)
        advance(ticks = 2)
    }

    /** Opens the spellbook like the gameframe and returns [comp]'s mask as the client sees it. */
    private fun GameTestScope.openSpellbookAndMask(comp: UnpackedComponentType): Long {
        client.clearOutgoing()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        advance()
        return effectiveMask(comp)
    }

    private fun GameTestScope.serverSent(comp: UnpackedComponentType): List<IfSetEventsV2> =
        client.filterIsInstance<IfSetEventsV2>().filter {
            it.interfaceId == comp.interfaceId && it.componentId == comp.component && it.start <= 0
        }

    /** Server if_setevents for the static slot overrides the cache events; else the cache's. */
    private fun GameTestScope.effectiveMask(comp: UnpackedComponentType): Long {
        val sent = serverSent(comp).lastOrNull()
        if (sent != null) return (sent.events1.toLong() and 0xFFFFFFFFL) or (sent.events2.toLong() shl 32)
        return IfEvent.entries.filter { comp.hasEvent(it) }.fold(0L) { acc, e -> acc or e.bitmask }
    }

    private fun GameTestScope.cast(deps: Deps, comp: UnpackedComponentType, type: UnpackedObjType, at: CoordGrid) {
        client.clearOutgoing()
        val message = OpObjT(type.id, at.x, at.z, false, CombinedId(comp.interfaceId, comp.component), -1, -1)
        client.queue(deps.opObjT, message)
        advance()
    }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    private fun GameTestState.realLos(from: CoordGrid, to: CoordGrid): Boolean =
        rayCastValidator.hasLineOfSight(from, to, extraFlag = BLOCK_PLAYERS)

    private fun GameTestState.realFlags(at: CoordGrid): Int = collision[at.x, at.z, at.level]

    private fun GameTestState.telegrabButton(): UnpackedComponentType =
        cacheTypes.components.values.first { it.internalName == "magic_spellbook:telegrab" }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            MagicUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            body(it)
        }

    /** The live server's spell and rune bindings (the test injector has neither by default). */
    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** routefinder CollisionFlag.BLOCK_PLAYERS (ProtectedAccess.lineOfSight's extra flag). */
        const val BLOCK_PLAYERS = 0x100000
        val TARGETS =
            listOf(IfEvent.TgtObj, IfEvent.TgtNpc, IfEvent.TgtLoc, IfEvent.TgtPlayer, IfEvent.TgtInv, IfEvent.TgtCom)
        /** An empty zone off the map: nothing in the way of the 6-tile cast. */
        val OPEN_FROM = CoordGrid(1609, 1610, 0)
        /** The clothesline's landing tile (agility.tsv varrock step 2 end). */
        val VARROCK_LEDGE = CoordGrid(3208, 3414, 3)
        /** agility.tsv varrock mark spawn (the clothesline ledge). */
        val VARROCK_MARK = CoordGrid(3205, 3414, 3)
        val OLD_VARROCK_MARK = CoordGrid(3205, 3417, 3)
    }
}
