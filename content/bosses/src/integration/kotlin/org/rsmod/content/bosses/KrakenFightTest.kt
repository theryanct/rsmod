@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.io.File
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
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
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
        val attacks: BossSpecAttacks,
    )

    /**
     * Strategies: "Kraken's attacks are fairly inaccurate": his real spec's hit rolls his accuracy (magic 1, risen),
     * so of [ACCURACY_ROLLS] against a player with defence and magic 99 some miss. Red without `accuracy = true` (then
     * every hit gets through).
     */
    @Test
    fun GameTestState.`his attack can miss by his accuracy`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            val explosive = objTypes.values.first { it.internalName == "fishing_explosive" }
            player.inv[0] = InvObj(explosive, 1)
            deps.npcT.interact(player, kraken, components.inv_items, 0, explosive)
            advanceUntil({ kraken.transmog == null }, timeoutTicks = WAIT_TICKS) { "the explosive didn't raise him; ${state(kraken)}" }
            for (stat in listOf(stats.defence, stats.magic)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            val spec = BossSpecLoader.loadAll().single { it.key == KrakenScript.KEY }
            val attack = spec.attacks.single { it.name == "fire_wave" }
            val effect = spec.specials.single { it.name == attack.special }.effects.single { it.effect == "hits" }
            val hit = BossAttackRules.hits(attack, effect.params).single()
            val missed = (1..ACCURACY_ROLLS).count { !deps.attacks.rollsIn(kraken, player, hit) }
            assertTrue(missed >= ACCURACY_ROLLS / 10) { "$missed of $ACCURACY_ROLLS missed; hit $hit; ${state(kraken)}" }
        }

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
     * Wiki "Multicombat area": "Inner Kraken Cove" (multiway.json's "Kraken" box, [RoomMultiway]: he, his tentacles and the
     * bridge are inside it). The four tentacles are woken one after another and the player is never refused ("I'm
     * already under attack.").
     */
    @Test
    fun GameTestState.`all four tentacles are woken one after another in his multi-combat room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            enter(deps)
            val tentacles = tentacles(deps)
            assertTrue(tentacles.size == 4) { "tentacles: ${tentacles.map { it.coords }}" }
            val outside = tentacles.filter { !RoomMultiway.covers(it.coords, it.size) } + listOf(player).filter { !RoomMultiway.covers(it.coords, 1) }
            assertTrue(outside.isEmpty()) { "outside multiway.json's Kraken area ${RoomMultiway.box}: ${outside.map { it.coords }}" }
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
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = HIT_TICKS) {
                "no hit through Protect from Magic; ${state(kraken)}"
            }
        }

    /**
     * A kill (raised by a fishing explosive, then one magic hit for all his health): it counts, his drop is there within
     * 2 ticks of it, and he comes back as the large whirlpool 10-14 ticks after he goes (Wiki infobox: respawn 10-14
     * ticks). The kill by real casts, with the live spell wiring, is KrakenRouteTest's (quests' strict world).
     */
    @Test
    fun GameTestState.`a kill counts, drops, and he comes back asleep 10 to 14 ticks later`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val kraken = enter(deps)
            val explosive = objTypes.values.first { it.internalName == "fishing_explosive" }
            player.inv[0] = InvObj(explosive, 1)
            deps.npcT.interact(player, kraken, components.inv_items, 0, explosive)
            advanceUntil({ kraken.transmog == null }, timeoutTicks = WAIT_TICKS) { "the explosive didn't raise him; ${state(kraken)}" }
            val spot = kraken.coords
            kraken.heroPoints(player, KRAKEN_HP)
            kraken.queueHit(player, 1, HitType.Magic, KRAKEN_HP)
            var ticks = 0
            while (player.collectionLog.kills[KrakenScript.KEY] != 1) {
                check(ticks < WAIT_TICKS) { "no kill $WAIT_TICKS ticks after the hit; ${state(kraken)}" }
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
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
            println("KRAKEN-KILL counted $ticks ticks after the hit, back after $gone ticks")
        }

    /**
     * `[npc] respawn_ticks` (SCHEMA.md), the other half: his spec's 10 has its row (api/death NpcRespawnTicks), and
     * the npcs without one respawn on their type's own rate as before: Obor (his spec says 0) and a man (no spec), each
     * killed and timed.
     */
    @Test
    fun GameTestState.`npcs whose spec has no respawn_ticks respawn on their type's own rate`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val kraken = enter(deps)
            // His own spec only (a test over every spec belongs on affected_tests.py's EVERY_SPEC_TESTS).
            check(NpcRespawnTicks.of(kraken) == RESPAWN_MIN) { "his respawn ticks ${NpcRespawnTicks.of(kraken)}, his spec asks $RESPAWN_MIN" }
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
        // room's zones, read from the file itself (RoomMultiway), as SweepingMeleeSpecialTest does.
        for (zone in RoomMultiway.zones()) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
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
        const val REFUSED = "I'm already under attack."
        const val ARROWS = 500
        const val WAIT_TICKS = 30
        /** A short respawn for the test (as BossSpawnHookTest). */
        const val RESPAWN_TICKS = 3
        const val FIGHT_TICKS = 40
        /** His hits roll accuracy (about even against this player's level 1 defence): 20 of his attacks, with room. */
        const val HIT_TICKS = 80
        /** Magic 1 against defence and magic 99: well over half miss, so a tenth of 400 is far below what he misses. */
        const val ACCURACY_ROLLS = 400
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

/**
 * multiway.json's "Kraken" area (the cache enricher's, which the live boot marks multiway), read from the file itself.
 * The same reader as KrakenRouteTest's KrakenMultiway (quests' integration tests can't share this module's).
 */
private object RoomMultiway {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

    /** Its x and z, from the polygon's corners (it must be one box). */
    val box: Pair<IntRange, IntRange> by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"Kraken\"")
        check(start >= 0) { "no Kraken area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "the Kraken area isn't one box: $corners" }
        xs.min()..xs.max() to zs.min()..zs.max()
    }

    /** Every tile of a [size]-wide entity at [at] is inside it. */
    fun covers(at: CoordGrid, size: Int): Boolean =
        at.x >= box.first.first && at.x + size - 1 <= box.first.last && at.z >= box.second.first && at.z + size - 1 <= box.second.last

    fun zones(): Set<ZoneKey> = box.first.flatMap { x -> box.second.map { z -> ZoneKey.from(CoordGrid(x, z)) } }.toSet()
}
