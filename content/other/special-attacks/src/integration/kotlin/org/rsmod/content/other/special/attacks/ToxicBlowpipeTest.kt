package org.rsmod.content.other.special.attacks

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import com.google.inject.multibindings.Multibinder
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.bonus.Blowpipes
import org.rsmod.api.player.bonus.WornBonuses
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.IfOverlayButtonT
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponModule
import org.rsmod.content.other.diaries.LumbridgeEasyScript
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipe
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipeScript
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipeSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipeWeapons
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The toxic and blazing blowpipes (OSRS Wiki "Toxic blowpipe", "Blazing blowpipe"): loading by the real item-on-item
 * clicks, Check, Unload, Uncharge and Dismantle by their inventory ops (the dialogs answered by the chat menu), the
 * ornament kit, the dart's ranged strength in the worn bonuses, and a real fight: each shot spends a dart and at most a
 * scale, and Toxic Siphon spends 50% and heals half of what it dealt.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ToxicBlowpipeTest {
    class Deps
    @Inject
    constructor(
        val objTypes: ObjTypeList,
        val heldU: HeldUInteractions,
        val bonuses: WornBonuses,
        val resume: ResumePauseButtonHandler,
        val bus: EventBus,
    )

    /** High Level Alchemy on a loaded one is refused by the real spell button: the pipe and its load stay. */
    @Test
    fun GameTestState.`high alchemy refuses a loaded one and keeps its load`() {
        val alch = component("magic_spellbook:high_alchemy")
        val items = component("inventory:items")
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, MagicUtilityScript::class) { deps ->
            setUp()
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            val pipe = loaded(deps, "toxic_blowpipe_loaded", scales = 300, dart = "rune_dart", darts = 40)
            player.inv[0] = pipe
            player.inv[1] = InvObj(obj(deps, "firerune"), 5)
            player.inv[2] = InvObj(obj(deps, "naturerune"), 1)
            deps.bus.publish(IfOverlayButtonT(player, -1, null, 0, deps.objTypes[pipe], alch, items))
            assertMessageSent(ToxicBlowpipeScript.NO_ALCHEMY)
            assertEquals(pipe, player.inv[0], "the pipe and its load")
            assertEquals(1, count(deps, "naturerune"), "no cast")
            assertEquals(0, count(deps, "coins"))
        }
    }

    /** The Explorer's ring's free alchemy asks the same hooks: a loaded one is refused there too. */
    @Test
    fun GameTestState.`the explorer's ring refuses a loaded one and keeps its load`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, LumbridgeEasyScript::class) { deps ->
            setUp()
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            val pipe = loaded(deps, "toxic_blowpipe_loaded", scales = 300, dart = "rune_dart", darts = 40)
            player.inv[0] = pipe
            player.inv[1] = InvObj(obj(deps, "lumbridge_ring_easy"))
            use(deps, 0, 1)
            assertMessageSent(ToxicBlowpipeScript.NO_ALCHEMY)
            assertEquals(pipe, player.inv[0], "the pipe and its load")
            assertEquals(0, count(deps, "coins"))
        }

    private fun GameTestState.component(name: String): Component =
        cacheTypes.components.values.first { it.internalName == name }.let { Component(it.interfaceId, it.component) }

    @Test
    fun GameTestState.`what it holds is kept in the cache's varobj bits`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val rune = obj(deps, "rune_dart")
            val vars = Blowpipes.vars(0, scales = Blowpipes.MAX, dart = rune, count = 1234)
            val loaded = InvObj(obj(deps, "toxic_blowpipe_loaded"), 1, vars)
            assertEquals(Blowpipes.MAX, Blowpipes.scales(loaded))
            assertEquals(1234, Blowpipes.darts(loaded))
            assertEquals(rune.id, Blowpipes.dartType(loaded)?.id)
            assertEquals("Darts: Rune dart x 1,234. Scales: 16,383 (100.0%).", ToxicBlowpipe.checkText(loaded, deps.objTypes))
            val none = InvObj(obj(deps, "toxic_blowpipe_loaded"), 1, Blowpipes.vars(0, 10, null, 0))
            assertEquals(null, Blowpipes.dartType(none))
            assertEquals("Darts: None. Scales: 10 (0.1%).", ToxicBlowpipe.checkText(none, deps.objTypes))
            assertTrue(runCatching { Blowpipes.vars(0, Blowpipes.MAX + 1, null, 0) }.isFailure) { "over 16,383 scales taken" }
            assertTrue(runCatching { Blowpipes.vars(0, 1, obj(deps, "rune_dart_p"), 1) }.isFailure) { "a poisoned dart taken" }
        }

    /**
     * The cache as the Wiki has it: the loaded one is untradeable and off the Grand Exchange (Infobox: tradeable2 and
     * exchange2 No), so the shops' "You can't sell this item." and the Exchange's refusal keep its load; the empty one
     * trades. Both loaded ones ask 75 Ranged to wield ("requires 75 Ranged to wield").
     */
    @Test
    fun GameTestState.`a loaded one never trades and asks 75 ranged, as the cache says`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (name in listOf("toxic_blowpipe_loaded", "toxic_blowpipe_loaded_ornament")) {
                val type = obj(deps, name)
                assertTrue(!type.tradeable && !type.stockmarket) { "$name tradeable ${type.tradeable} exchange ${type.stockmarket}" }
                assertEquals(stats.ranged.id, type.paramOrNull(params.statreq1_skill)?.id, "$name: the skill it asks")
                assertEquals(75, type.paramOrNull(params.statreq1_level), "$name: the level")
            }
            assertTrue(obj(deps, "toxic_blowpipe").stockmarket, "the empty one is on the Exchange")
        }

    @Test
    fun GameTestState.`scales then darts load it, another dart swaps in, Check and Unload`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp()
            player.inv[0] = InvObj(obj(deps, "toxic_blowpipe"))
            player.inv[1] = InvObj(obj(deps, "rune_dart"), 100)
            // Darts before scales: refused.
            use(deps, 1, 0)
            assertMessageSent(ToxicBlowpipeScript.DARTS_NEED_SCALES)
            assertEquals("toxic_blowpipe", name(deps, 0))
            player.inv[2] = InvObj(obj(deps, "snakeboss_scale"), 500)
            use(deps, 2, 0)
            assertEquals("toxic_blowpipe_loaded", name(deps, 0), "scales made it the loaded one")
            assertEquals(500, Blowpipes.scales(player.inv[0]))
            assertEquals(null, player.inv[2], "every scale went in")
            use(deps, 1, 0)
            assertEquals(100, Blowpipes.darts(player.inv[0]))
            assertEquals("rune_dart", Blowpipes.dartType(player.inv[0])?.let { deps.objTypes[it].internalName })
            // Another kind swaps in: the rune darts come back out.
            player.inv[3] = InvObj(obj(deps, "dragon_dart"), 50)
            use(deps, 3, 0)
            assertEquals("dragon_dart", Blowpipes.dartType(player.inv[0])?.let { deps.objTypes[it].internalName })
            assertEquals(50, Blowpipes.darts(player.inv[0]))
            assertEquals(100, count(deps, "rune_dart"), "the rune darts came back")
            op(3)
            assertMessageSent("Darts: Dragon dart x 50. Scales: 500 (3.1%).")
            op(4)
            assertEquals(50, count(deps, "dragon_dart"), "unloaded")
            assertEquals(0, Blowpipes.darts(player.inv[0]))
            assertEquals(500, Blowpipes.scales(player.inv[0]), "Unload keeps the scales")
        }

    @Test
    fun GameTestState.`uncharge gives back all, dismantle gives 20,000 scales, the kit only on an empty one`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp()
            player.inv[0] = loaded(deps, "toxic_blowpipe_loaded", scales = 300, dart = "rune_dart", darts = 40)
            player.inv[1] = InvObj(obj(deps, "toxic_blowpipe_ornament_kit"))
            use(deps, 1, 0)
            assertMessageSent(ToxicBlowpipeScript.KIT_NEEDS_EMPTY)
            // Uncharge: its warning, then Proceed.
            op(5)
            answer(deps, 1)
            assertEquals("toxic_blowpipe", name(deps, 0), "empty after Uncharge")
            assertEquals(300, count(deps, "snakeboss_scale"))
            assertEquals(40, count(deps, "rune_dart"))
            // The kit on the empty one: the blazing blowpipe; Dismantle on that gives back both.
            use(deps, 1, 0)
            assertTrue(slotOf(deps, "toxic_blowpipe_ornament") != null) { "no blazing blowpipe: ${names(deps)}" }
            assertEquals(0, count(deps, "toxic_blowpipe_ornament_kit"))
            op(4, slot = checkNotNull(slotOf(deps, "toxic_blowpipe_ornament")))
            assertEquals(1, count(deps, "toxic_blowpipe"))
            assertEquals(1, count(deps, "toxic_blowpipe_ornament_kit"))
            // Dismantle the empty toxic one, then Proceed.
            val scales = count(deps, "snakeboss_scale")
            op(4, slot = checkNotNull(slotOf(deps, "toxic_blowpipe")))
            answer(deps, 1)
            assertEquals(0, count(deps, "toxic_blowpipe"))
            assertEquals(scales + ToxicBlowpipe.DISMANTLE_SCALES, count(deps, "snakeboss_scale"))
        }

    @Test
    fun GameTestState.`the loaded dart's ranged strength adds to the blowpipe's`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp()
            player.worn[Wearpos.RightHand.slot] = loaded(deps, "toxic_blowpipe_loaded", scales = 100, dart = "dragon_dart", darts = 10)
            // Wiki: "using dragon darts on the charged blowpipe will increase its Ranged strength to +55".
            assertEquals(55, deps.bonuses.rangedStrengthBonus(player))
            // The blazing one: the same +20 of its own (the cache) and the dart's +35.
            player.worn[Wearpos.RightHand.slot] = loaded(deps, "toxic_blowpipe_loaded_ornament", scales = 100, dart = "dragon_dart", darts = 10)
            assertEquals(55, deps.bonuses.rangedStrengthBonus(player))
            // Emptied of darts: the blowpipe's own +20 only.
            player.worn[Wearpos.RightHand.slot] = loaded(deps, "toxic_blowpipe_loaded", scales = 100, dart = "dragon_dart", darts = 0)
            assertEquals(20, deps.bonuses.rangedStrengthBonus(player))
        }

    @Test
    fun GameTestState.`a shot spends one dart and at most one scale`() {
        val state = this
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp()
            player.worn[Wearpos.RightHand.slot] = loaded(deps, "toxic_blowpipe_loaded", scales = 1000, dart = "rune_dart", darts = 100)
            varp(state, "sa_attack", 0)
            val npc = target(state)
            val hp = npc.hitpoints
            player.opNpc2(npc)
            advanceUntil({ Blowpipes.darts(player.worn[Wearpos.RightHand.slot]) < 100 }, timeoutTicks = 10) { "no shot" }
            val worn = player.worn[Wearpos.RightHand.slot]
            assertEquals(99, Blowpipes.darts(worn), "one dart (no Ava's device)")
            assertTrue(Blowpipes.scales(worn) in 999..1000) { "scales ${Blowpipes.scales(worn)}" }
            advanceUntil({ npc.hitpoints < hp }, timeoutTicks = 30) { "no shot ever hit" }
        }
    }

    @Test
    fun GameTestState.`toxic siphon spends 50 percent and heals half the damage dealt`() {
        val state = this
        val energyEnum = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            setUp()
            val pipe = obj(deps, "toxic_blowpipe_loaded")
            assertEquals(500, energyEnum.primitiveMap[pipe.id] as? Int, "cache energy (50%)")
            player.worn[Wearpos.RightHand.slot] = loaded(deps, "toxic_blowpipe_loaded", scales = 1000, dart = "rune_dart", darts = 100)
            val npc = target(state)
            // Until one lands for more than 1 (accuracy is rolled), each a fresh special at 50 hitpoints.
            var dealt = 0
            var healed = 0
            repeat(TRIES) {
                if (dealt > 1) return@repeat
                player.setCurrentLevel(stats.hitpoints, LOW)
                varp(state, "sa_energy", 1000)
                varp(state, "sa_attack", 1)
                advance(ticks = 5)
                val hp = npc.hitpoints
                player.opNpc2(npc)
                advanceUntil({ energy(state) < 1000 }, timeoutTicks = 10) { "no special" }
                assertEquals(500, energy(state), "50% spent")
                player.clearInteraction()
                advance(ticks = 6)
                dealt = hp - npc.hitpoints
                healed = player.hitpoints - LOW
            }
            assertTrue(dealt > 1) { "no special landed in $TRIES" }
            assertEquals(dealt / 2, healed, "healed half of $dealt, rounded down")
        }
    }

    /* Helpers */

    private fun GameTestScope.setUp() {
        for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        for (stat in listOf(stats.ranged, stats.hitpoints, stats.defence)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
    }

    private fun GameTestScope.target(state: GameTestState): Npc {
        val type = state.cacheTypes.npcs.values.first { it.internalName == "man" }
        val npc = spawnNpc(player.coords.translate(-type.size - 2, 0), type)
        npc.infoProtocol = ObservedNpcInfo
        npc.baseDefenceLvl = 1
        npc.defenceLvl = 1
        npc.baseHitpointsLvl = 990
        npc.hitpoints = 990
        return npc
    }

    private fun obj(deps: Deps, name: String): UnpackedObjType = deps.objTypes.values.first { it.internalName == name }

    private fun loaded(deps: Deps, pipe: String, scales: Int, dart: String, darts: Int): InvObj =
        InvObj(obj(deps, pipe), 1, Blowpipes.vars(0, scales, obj(deps, dart), darts))

    private fun GameTestScope.name(deps: Deps, slot: Int): String? = player.inv[slot]?.let { deps.objTypes[it].internalName }

    private fun GameTestScope.names(deps: Deps): List<String> = player.inv.objs.filterNotNull().map { deps.objTypes[it].internalName ?: "?" }

    private fun GameTestScope.count(deps: Deps, name: String): Int =
        player.inv.objs.filterNotNull().filter { deps.objTypes[it].internalName == name }.sumOf { it.count }

    private fun GameTestScope.slotOf(deps: Deps, name: String): Int? =
        player.inv.indices.firstOrNull { slot -> player.inv[slot]?.let { deps.objTypes[it].internalName } == name }

    /*
     * No tick after a click: these handlers run at once, and each tick (advance) starts by clearing the messages the
     * client captured, so a tick here would drop the message the test then looks for.
     */

    /** The inventory's Use of [selected] on [target]. */
    private fun GameTestScope.use(deps: Deps, selected: Int, target: Int) {
        val a = deps.objTypes[checkNotNull(player.inv[selected])]
        val b = deps.objTypes[checkNotNull(player.inv[target])]
        player.withProtectedAccess { deps.heldU.interact(this, player.inv, a, selected, b, target) }
    }

    /** The inventory's op [op] (3-5) on [slot]. */
    private fun GameTestScope.op(op: Int, slot: Int = 0) {
        player.withProtectedAccess {
            when (op) {
                3 -> opHeld3(slot)
                4 -> opHeld4(slot)
                else -> opHeld5(slot)
            }
        }
    }

    /** The chat menu's [option] (1 = the first): the answer is read in the next tick, whose messages stay. */
    private fun GameTestScope.answer(deps: Deps, option: Int) {
        val button = CombinedId(components.chatmenu_pbutton.interfaceId, components.chatmenu_pbutton.component)
        client.queue(deps.resume, ResumePauseButton(button, option))
        advance(ticks = 1)
    }

    private fun GameTestScope.varp(state: GameTestState, name: String, value: Int) =
        VarPlayerIntMapSetter.set(player, state.cacheTypes.varps.values.first { it.internalName == name }, value)

    private fun GameTestScope.energy(state: GameTestState): Int =
        player.vars[state.cacheTypes.varps.values.first { it.internalName == "sa_energy" }]

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(org.rsmod.api.specials.SpecialAttackModule())
            install(WeaponModule())
            Multibinder.newSetBinder(binder(), SpecialAttackMap::class.java)
                .addBinding()
                .to(ToxicBlowpipeSpecialAttack::class.java)
            Multibinder.newSetBinder(binder(), WeaponMap::class.java)
                .addBinding()
                .to(ToxicBlowpipeWeapons::class.java)
        }
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val TRIES = 20
        const val LOW = 50

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> = Class.forName(name).kotlin as KClass<out PluginScript>

        /** No NpcRetaliateScript: the man never hits back, so the player's hitpoints show only the heal. */
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("org.rsmod.api.combat.scripts.PvNCombatScript"),
                script("org.rsmod.api.specials.scripts.SpecialAttackScript"),
                script("org.rsmod.api.weapons.scripts.WeaponScript"),
                ToxicBlowpipeScript::class,
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
            )
    }
}
