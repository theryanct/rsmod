@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.util.EnumSet
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.formulas.attributes.CombatSpellAttributes
import org.rsmod.api.combat.formulas.attributes.collector.CombatNpcAttributeCollector
import org.rsmod.api.combat.formulas.maxhit.magic.MagicMaxHitOperations
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.NpcRespawnTicks
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.kraken.KrakenScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Kraken (specs/kraken.toml, kraken/Kraken.kt) in his room, spawned by its entry (on_entry), with the real combat
 * scripts. Wiki "Kraken", "Kraken/Strategies", "Enormous Tentacle":
 * - He and four tentacles wait as whirlpools; a disturbed small whirlpool raises its tentacle (the hit does nothing).
 * - The large whirlpool doesn't respond until all four tentacles are up, then he rises.
 * - A fishing explosive on the large whirlpool raises all five at once.
 * - His attack goes through Protect from Magic.
 * - Earth spells hit him 50% harder (Wiki elemental weakness).
 * - Ranged hurts him a seventh (BossSpecLoadTest covers the rule); a kill counts and drops from his Wiki table.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KrakenFightTest {
    class Deps
    @Inject
    constructor(
        val objRepo: ObjRepository,
        val npcs: NpcList,
        val npcRepo: NpcRepository,
        val npcT: NpcTInteractions,
        val index: AreaIndex,
    )

    @Test
    fun GameTestState.`he and four tentacles wait as whirlpools`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            assertTrue(kraken.transmog?.internalName == WHIRLPOOL) { "kraken shown as ${kraken.transmog?.internalName}" }
            val tentacles = tentacles(deps)
            assertTrue(tentacles.size == 4) { "tentacles: ${tentacles.map { it.coords }}" }
            assertTrue(tentacles.all { it.transmog?.internalName == SMALL_WHIRLPOOL }) {
                "tentacles shown as ${tentacles.map { it.transmog?.internalName }}"
            }
            // Wiki: not aggressive. Nobody attacks a player who waits.
            advance(ticks = WAIT_TICKS)
            assertTrue(player.hitpoints == PLAYER_HP) { "hurt while everything sleeps: hp ${player.hitpoints}" }
        }

    @Test
    fun GameTestState.`the large whirlpool waits for all four tentacles`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            disturb(kraken)
            assertTrue(kraken.transmog != null) { "he rose before the tentacles" }
            assertTrue(kraken.hitpoints == KRAKEN_HP) { "the disturbing hit hurt him: ${kraken.hitpoints}" }
            for (tentacle in tentacles(deps)) {
                disturb(tentacle)
                assertTrue(tentacle.transmog == null) { "tentacle at ${tentacle.coords} still asleep" }
                assertTrue(tentacle.hitpoints == tentacle.type.hitpoints) { "the disturbing hit hurt a tentacle" }
            }
            disturb(kraken)
            assertTrue(kraken.transmog == null) { "all four tentacles up and he still sleeps" }
        }

    /**
     * A tentacle that ran out its time asleep (the script's hour cap, the same delete npcRepo does then) is gone and no
     * longer holds him down: the other three raised, he rises to a disturb.
     */
    @Test
    fun GameTestState.`a tentacle gone while asleep does not keep him asleep`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            val tentacles = tentacles(deps)
            assertTrue(tentacles.size == 4) { "tentacles: ${tentacles.map { it.coords }}" }
            val gone = tentacles.first()
            deps.npcRepo.del(gone, Int.MAX_VALUE)
            advance(ticks = 1)
            assertTrue(!gone.isSlotAssigned) { "the expired tentacle is still in the world" }
            for (tentacle in tentacles.drop(1)) disturb(tentacle)
            disturb(kraken)
            assertTrue(kraken.transmog == null) { "three tentacles up, the fourth gone, and he still sleeps" }
        }

    /**
     * Wiki "Multicombat area": "Inner Kraken Cove" (our multiway.json: x 2270-2290, z 10022-10044, his room). The four
     * tentacles are woken one after another and the player is never refused ("I'm already under attack.").
     */
    @Test
    fun GameTestState.`all four tentacles are woken one after another in his multi-combat room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            enter(deps)
            val tentacles = tentacles(deps)
            assertTrue(tentacles.size == 4) { "tentacles: ${tentacles.map { it.coords }}" }
            for (tentacle in tentacles) {
                val heard = disturb(tentacle)
                assertTrue(heard.none { REFUSED in it }) { "refused at ${tentacle.coords}: $heard" }
                assertTrue(tentacle.transmog == null) { "tentacle at ${tentacle.coords} still asleep" }
            }
        }

    @Test
    fun GameTestState.`a fishing explosive raises all five and he hits through protect from magic`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            val explosive = objTypes.values.first { it.internalName == "fishing_explosive" }
            player.inv[0] = InvObj(explosive, 1)
            deps.npcT.interact(player, kraken, components.inv_items, 0, explosive)
            advanceUntil({ kraken.transmog == null }, timeoutTicks = WAIT_TICKS) { "the explosive didn't raise him; ${state(kraken)}" }
            assertTrue(tentacles(deps).none { it.transmog != null }) { "a tentacle stayed asleep" }
            assertTrue(player.inv[0] == null) { "the explosive wasn't used up: ${player.inv[0]}" }
            // Only his hits from here: the tentacles go.
            for (tentacle in tentacles(deps)) deps.npcRepo.del(tentacle, Int.MAX_VALUE)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                "no hit through Protect from Magic; ${state(kraken)}"
            }
        }

    /**
     * A real kill (Wiki "Kraken/Strategies": magic, Auto Retaliate off, a fishing explosive to start): Earth Wave cast
     * by hand at him from the bridge until he dies. The kill counts, his drop is there within 2 ticks of it, and he
     * comes back as the large whirlpool 10-14 ticks after he goes (Wiki infobox: respawn 10-14 ticks).
     */
    @Test
    fun GameTestState.`a spell kill counts, drops, and he comes back asleep 10 to 14 ticks later`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val earthWave = cacheTypes.components.values.first { it.internalName == "magic_spellbook:earth_wave" }
            val kraken = enter(deps)
            player.setBaseLevel(stats.magic, 99)
            player.setCurrentLevel(stats.magic, 99)
            // Auto Retaliate off: the tentacles' hits don't turn the player onto them.
            player.setVarp(varps.option_nodef, 1)
            val explosive = objTypes.values.first { it.internalName == "fishing_explosive" }
            player.inv[0] = InvObj(explosive, 1)
            player.inv[1] = InvObj(obj("earthrune"), RUNES)
            player.inv[2] = InvObj(obj("airrune"), RUNES)
            player.inv[3] = InvObj(obj("bloodrune"), RUNES)
            deps.npcT.interact(player, kraken, components.inv_items, 0, explosive)
            advanceUntil({ kraken.transmog == null }, timeoutTicks = WAIT_TICKS) { "the explosive didn't raise him; ${state(kraken)}" }
            val spot = kraken.coords
            var ticks = 0
            var casts = 0
            while (player.collectionLog.kills[KrakenScript.KEY] != 1) {
                check(ticks < KILL_TICKS) { "no kill in $KILL_TICKS ticks ($casts casts); ${state(kraken)}" }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (player.interaction == null && kraken.hitpoints > 0) {
                    deps.npcT.interact(player, kraken, earthWave, -1, null)
                    casts++
                }
                advance(ticks = 1)
                ticks++
            }
            advanceUntil({ droppedAt(deps, spot).isNotEmpty() }, timeoutTicks = DROP_TICKS) { "no Kraken drop near $spot" }
            advanceUntil({ !kraken.isVisible }, timeoutTicks = WAIT_TICKS) { "he never went after his death; ${state(kraken)}" }
            var gone = 0
            while (!kraken.isVisible) {
                check(gone <= RESPAWN_MAX) { "not back ${RESPAWN_MAX + 1} ticks after he went; ${state(kraken)}" }
                advance(ticks = 1)
                gone++
            }
            assertTrue(gone >= RESPAWN_MIN) { "back $gone ticks after he went, under $RESPAWN_MIN" }
            assertTrue(kraken.transmog?.internalName == WHIRLPOOL) { "back as ${kraken.transmog?.internalName}, not asleep" }
            println("KRAKEN-SPELL-KILL $ticks ticks, $casts casts, back after $gone ticks")
        }

    /**
     * `[npc] respawn_ticks` (SCHEMA.md), the other half: only the npcs of specs that set it above 0 have a row
     * (api/death NpcRespawnTicks), and the rest respawn on their type's own rate as before: Obor (his spec says 0) and
     * a man (no spec), each killed and timed.
     */
    @Test
    fun GameTestState.`npcs whose spec has no respawn_ticks respawn on their type's own rate`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            enter(deps)
            val asked = BossSpecLoader.loadAll().filter { it.npc.respawnTicks > 0 }.flatMap { it.npc.names }.toSet()
            check(NpcRespawnTicks.names() == asked) { "respawn_ticks rows ${NpcRespawnTicks.names()}, specs ask for $asked" }
            for ((i, name) in listOf(OBOR, "man").withIndex()) {
                val type = npcTypes.values.first { it.internalName == name }
                val npc = Npc(type, BRIDGE.translate(-4 - 4 * i, -4))
                deps.npcRepo.add(npc, Int.MAX_VALUE)
                npc.infoProtocol = ObservedNpcInfo
                check(npc.respawns) { "$name doesn't respawn" }
                check(NpcRespawnTicks.of(npc) == null) { "$name has respawn ticks ${NpcRespawnTicks.of(npc)}, its spec asks none" }
                npc.heroPoints(player, KILL_HIT)
                npc.queueHit(player, 1, HitType.Typeless, KILL_HIT)
                advanceUntil({ !npc.isVisible }, timeoutTicks = WAIT_TICKS) { "$name never died: hp ${npc.hitpoints}" }
                var gone = 0
                while (!npc.isVisible) {
                    check(gone <= type.respawnRate + 1) { "$name not back ${gone} ticks after it went (its rate ${type.respawnRate})" }
                    advance(ticks = 1)
                    gone++
                }
                check(gone in type.respawnRate..type.respawnRate + 1) { "$name back after $gone ticks, its rate ${type.respawnRate}" }
            }
        }

    /**
     * Wiki "Kraken" trivia: the live game fights him with Defence and Magic 1 (the cache's 150 and 390 are the intended
     * numbers an adopted engine bug set to 1). Asleep, risen and after a respawn.
     */
    @Test
    fun GameTestState.`he has defence and magic 1 asleep, risen and after a respawn`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            fun levels(): String = "defence ${kraken.baseDefenceLvl}/${kraken.defenceLvl} magic ${kraken.baseMagicLvl}/${kraken.magicLvl}"
            fun live(): Boolean = listOf(kraken.baseDefenceLvl, kraken.defenceLvl, kraken.baseMagicLvl, kraken.magicLvl).all { it == 1 }
            assertTrue(live()) { "asleep: ${levels()}" }
            val explosive = objTypes.values.first { it.internalName == "fishing_explosive" }
            player.inv[0] = InvObj(explosive, 1)
            deps.npcT.interact(player, kraken, components.inv_items, 0, explosive)
            advanceUntil({ kraken.transmog == null }, timeoutTicks = WAIT_TICKS) { "the explosive didn't raise him; ${state(kraken)}" }
            assertTrue(live()) { "risen: ${levels()}" }
            deps.npcRepo.despawn(kraken, RESPAWN_TICKS)
            advance(ticks = RESPAWN_TICKS + 2)
            assertTrue(kraken.isSlotAssigned && kraken.transmog != null) { "no respawn as the whirlpool; ${state(kraken)}" }
            assertTrue(live()) { "after a respawn: ${levels()}" }
        }

    /**
     * Wiki infoboxes: Earth weakness 50%, his and the risen Enormous Tentacle's. An earth spell's max hit gains 50% of
     * its base; a fire spell's doesn't.
     */
    @Test
    fun GameTestState.`an earth spell hits him harder and a fire spell does not`() = runGameTest {
        val tentacle = npcTypes.values.first { it.internalName == KrakenScript.TENTACLE }
        val tentaclePercent = tentacle.param(params.elemental_weakness_percent)
        assertTrue(tentaclePercent == 50) { "tentacle weakness percent $tentaclePercent, not 50" }
        val type = npcTypes.values.first { it.internalName == KrakenScript.MAIN }
        val attributes = CombatNpcAttributeCollector().collect(type, currHp = KRAKEN_HP, maxHp = KRAKEN_HP, slayerTask = false)
        val percent = type.param(params.elemental_weakness_percent)
        assertTrue(percent == 50) { "weakness percent $percent, not 50" }
        fun max(spell: CombatSpellAttributes): Int =
            MagicMaxHitOperations.modifySpellDamageRange(
                    modifiedDamage = BASE_HIT,
                    baseDamage = BASE_HIT,
                    attackRate = 5,
                    targetWeaknessPercent = percent,
                    spellAttributes = EnumSet.of(spell),
                    npcAttributes = attributes,
                )
                .last
        assertTrue(max(CombatSpellAttributes.EarthSpell) == BASE_HIT + BASE_HIT * 50 / 100) {
            "earth spell max ${max(CombatSpellAttributes.EarthSpell)}; attributes $attributes"
        }
        assertTrue(max(CombatSpellAttributes.FireSpell) == BASE_HIT) { "fire spell max ${max(CombatSpellAttributes.FireSpell)}" }
    }

    /** Through the crevice: the arena spawns him (on_entry). The player stands on the bridge with a bow. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // The map's area index marks multiway zones at boot from multiway.json; the test map has none, so mark his
        // room's zones (multiway.json: x 2270-2290, z 10022-10044) as SweepingMeleeSpecialTest does.
        val zones = HashSet<ZoneKey>()
        for (x in ROOM_X) for (z in ROOM_Z) zones += ZoneKey.from(CoordGrid(x, z))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        player.placeAt(BRIDGE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.hitpoints, stats.ranged)) {
            player.setBaseLevel(stat, PLAYER_HP)
            player.setCurrentLevel(stat, PLAYER_HP)
        }
        // Wiki: Slayer 87 to hurt him or his tentacles.
        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
        player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "magic_shortbow" })
        player.worn[Wearpos.Quiver.slot] = InvObj(objTypes.values.first { it.internalName == "rune_arrow" }, ARROWS)
        // The test clock starts near 0, and for the first 8 ticks isInPvpCombat holds ("I'm already under attack.").
        advance(ticks = CLOCK_WARMUP)
        BossArenas.enter(player, KrakenScript.KEY)
        player.placeAt(BRIDGE)
        val kraken = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == KrakenScript.MAIN }) { "no Kraken spawned" }
        kraken.infoProtocol = ObservedNpcInfo
        for (tentacle in tentacles(deps)) tentacle.infoProtocol = ObservedNpcInfo
        return kraken
    }

    private fun GameTestScope.tentacles(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName == KrakenScript.TENTACLE && it.hitpoints > 0 }

    /** One of the player's arrows flies at [npc] and lands (its "Disturb"): then the player stops. Its messages. */
    private fun GameTestScope.disturb(npc: Npc): List<String> {
        val arrows = arrowsLeft()
        player.opNpc2(npc)
        // advance() clears the captured messages every tick: keep each tick's.
        val seen = ArrayList<String>()
        var ticks = 0
        while (arrowsLeft() >= arrows && ticks < WAIT_TICKS) {
            advance(ticks = 1)
            ticks++
            seen += messages()
        }
        check(arrowsLeft() < arrows) {
            "no arrow at ${npc.type.internalName} (shown ${npc.visType.internalName}) at ${npc.coords}; player at ${player.coords} " +
                "interaction=${player.interaction} delayed=${player.isDelayed}; npc targetable=${npc.isTargetable} " +
                "visible=${npc.isVisible} slot=${npc.isSlotAssigned} mode=${npc.mode}; messages by tick: $seen"
        }
        player.clearInteraction()
        advance(ticks = LAND_TICKS)
        return seen
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.arrowsLeft(): Int = player.worn[Wearpos.Quiver.slot]?.count ?: 0

    private fun GameTestScope.droppedAt(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -2..5) for (dz in -2..5) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) {
                objTypes[obj].internalName?.let(names::add)
            }
        }
        for (dx in -2..2) for (dz in -2..2) {
            for (obj in deps.objRepo.findAll(player.coords.translate(dx, dz))) {
                objTypes[obj].internalName?.let(names::add)
            }
        }
        return names
    }

    private fun GameTestScope.state(kraken: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; kraken hp=${kraken.hitpoints} at ${kraken.coords} " +
            "shown ${kraken.transmog?.internalName}"

    /** The player's game messages this tick (assertMessageSent lists them all when the text isn't there). */
    private fun GameTestScope.messages(): String =
        try {
            assertMessageSent("\u0000no such message")
            "?"
        } catch (e: AssertionError) {
            e.message.orEmpty().substringAfter("(messages=", "?")
        }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** specs/kraken.toml: his spawn; the bridge's end in front of him. */
        val SPAWN = CoordGrid(2278, 10034)
        val BRIDGE = CoordGrid(2280, 10030)
        const val WHIRLPOOL = "slayer_kraken_boss_whirlpool"
        const val SMALL_WHIRLPOOL = "slayer_kraken_boss_tentacle_whirlpool"
        const val KRAKEN_HP = 255
        const val PLAYER_HP = 99
        /** Earth Wave's base max hit. */
        const val BASE_HIT = 19
        const val SLAYER_LEVEL = 87
        /** Past isInPvpCombat's 8 ticks from clock 0 (OborFightTest waits 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** multiway.json's polygon for his room, x 2270-2290 and z 10022-10044. */
        val ROOM_X = 2270..2290
        val ROOM_Z = 10022..10044
        const val REFUSED = "I'm already under attack."
        const val ARROWS = 500
        const val WAIT_TICKS = 30
        /** A short respawn for the test (as BossSpawnHookTest). */
        const val RESPAWN_TICKS = 3
        const val FIGHT_TICKS = 40
        /** Earth Wave every 5 ticks at his (solo-scaled) hitpoints: well within this. */
        const val KILL_TICKS = 400
        const val RUNES = 1000
        /** His drop is on the ground within this of the kill. */
        const val DROP_TICKS = 2
        /** Wiki infobox: respawn 10-14 ticks. */
        const val RESPAWN_MIN = 10
        const val RESPAWN_MAX = 14
        /** Obor's npc (specs/obor.toml: no respawn_ticks). */
        const val OBOR = "hillgiant_boss"
        /** Over any npc's hitpoints here. */
        const val KILL_HIT = 1000
        /** An arrow fired from the bridge lands within this. */
        const val LAND_TICKS = 4

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                KrakenScript::class,
            )
    }
}
