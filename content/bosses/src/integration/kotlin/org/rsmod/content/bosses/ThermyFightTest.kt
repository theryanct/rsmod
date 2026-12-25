package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.util.EnumSet
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.formulas.attributes.CombatSpellAttributes
import org.rsmod.api.combat.formulas.attributes.collector.CombatNpcAttributeCollector
import org.rsmod.api.combat.formulas.maxhit.magic.MagicMaxHitOperations
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.thermy.ThermyScript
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
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Thermonuclear smoke devil (specs/thermonuclear_smoke_devil.toml) in his real lair, spawned by its entry (the
 * on-entry arena, through npcRepo.add), with the real combat scripts:
 * - His lair's smoke (Wiki, Smoke Dungeon numbers): without a mask 20 every 20 ticks, never below 1 Hitpoint; a facemask
 *   keeps it out.
 * - His attack goes through Protect from Missiles (Wiki: 100% prayer penetration).
 * - Air spells hit him 20% harder (Wiki elemental weakness).
 * - A kill drops his Wiki table (ashes always) and counts the kill.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ThermyFightTest {
    class Deps
    @Inject
    constructor(val objRepo: ObjRepository, val ai: AiPlayerInteractions, val npcs: NpcList, val attacks: BossSpecAttacks)

    /**
     * Wiki infobox: his attack is "Magical ranged", his ranged against the player's magic defence. His real spec's hit,
     * rolled [ROLLS] times in robes (magic defence, no ranged defence) and in rune plate (ranged defence, magic -6):
     * the plate lets more through, and robes fewer. A plain ranged roll would do the opposite, so this goes red without
     * `against_magic_defence` (and with no `accuracy` everything lands in both).
     */
    @Test
    fun GameTestState.`his ranged attack rolls against magic defence`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val thermy = enterLair(deps)
            for (stat in listOf(stats.defence, stats.magic)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            val spec = BossSpecLoader.load(ThermyScript.KEY)
            val attack = spec.attacks.single { it.name == "smoke" }
            val effect = spec.specials.single { it.name == "smoke_hit" }.effects.single { it.effect == "hits" }
            val hit = BossAttackRules.hits(attack, effect.params).single()
            fun landed(body: String, legs: String): Int {
                player.worn[Wearpos.Torso.slot] = InvObj(objTypes.values.first { it.internalName == body })
                player.worn[Wearpos.Legs.slot] = InvObj(objTypes.values.first { it.internalName == legs })
                return (1..ROLLS).count { deps.attacks.rollsIn(thermy, player, hit) }
            }
            val robes = landed("barrows_ahrim_body", "barrows_ahrim_legs")
            val plate = landed("rune_platebody", "rune_platelegs")
            assertTrue(plate - robes >= ROLLS / 20) {
                "of $ROLLS: $robes landed in robes, $plate in rune plate; against magic defence the plate lets more through (hit $hit)"
            }
        }

    @Test
    fun GameTestState.`without a mask the smoke hurts every 20 ticks and never below 1`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val thermy = enterLair(deps)
            advance(ticks = ThermyScript.SMOKE_TICKS + 1)
            assertTrue(player.hitpoints == PLAYER_HP - ThermyScript.SMOKE_DAMAGE) {
                "after one smoke: hp ${player.hitpoints}, not ${PLAYER_HP - ThermyScript.SMOKE_DAMAGE}; ${state(thermy)}"
            }
            player.setCurrentLevel(stats.hitpoints, LOW_HP)
            advance(ticks = ThermyScript.SMOKE_TICKS)
            assertTrue(player.hitpoints == 1) { "the smoke left ${player.hitpoints}, not 1; ${state(thermy)}" }
            advance(ticks = ThermyScript.SMOKE_TICKS)
            assertTrue(player.hitpoints == 1) { "the smoke took the last Hitpoint: ${player.hitpoints}" }
        }

    @Test
    fun GameTestState.`a facemask keeps the smoke out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            player.worn[Wearpos.Hat.slot] = InvObj(objTypes.values.first { it.internalName == "slayer_facemask" })
            val thermy = enterLair(deps)
            advance(ticks = 2 * ThermyScript.SMOKE_TICKS + 1)
            assertTrue(player.hitpoints == PLAYER_HP) { "hurt with a facemask on: hp ${player.hitpoints}; ${state(thermy)}" }
        }

    /** The player attacks him (Slayer 93, Wiki) and he fights back: Protect from Missiles doesn't stop his hits. */
    @Test
    fun GameTestState.`his attack goes through protect from missiles`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            player.worn[Wearpos.Hat.slot] = InvObj(objTypes.values.first { it.internalName == "slayer_facemask" })
            val thermy = enterLair(deps)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            player.opNpc2(thermy)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                "no hit through Protect from Missiles; ${state(thermy)}"
            }
        }

    @Test
    fun GameTestState.`killing him drops his wiki table and counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            player.worn[Wearpos.Hat.slot] = InvObj(objTypes.values.first { it.internalName == "slayer_facemask" })
            val thermy = enterLair(deps)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.placeAt(thermy.coords.translate(thermy.type.size, 0))
            thermy.hitpoints = 1
            val spot = thermy.coords
            player.opNpc2(thermy)
            // Hold him at 1 hp and the player at full: the kill and its drops are under test, not the fight.
            var ticks = 0
            var diedAt: Int? = null
            while ("ashes" !in droppedAt(deps, spot) && ticks < KILL_TICKS && (diedAt == null || ticks - diedAt < DEATH_TICKS)) {
                if (thermy.hitpoints > 1) thermy.hitpoints = 1
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                ticks++
                if (diedAt == null && thermy.hitpoints == 0) diedAt = ticks
            }
            // A death that never ends (no loot after the blow) is its own red, apart from a kill that came late.
            assertTrue(diedAt != null) { "the player never killed him in $KILL_TICKS ticks; ${state(thermy)}" }
            assertTrue("ashes" in droppedAt(deps, spot)) {
                "died at tick $diedAt, no loot at $spot by tick $ticks: ${droppedAt(deps, spot)}; ${state(thermy)}"
            }
            val kc = player.collectionLog.kills["thermonuclear smoke devil"]
            assertTrue(kc == 1) { "kill count not +1: ${player.collectionLog.kills}" }
        }

    /** Wiki infobox: Air weakness 20%. An air spell's max hit gains 20% of its base; any other spell's doesn't. */
    @Test
    fun GameTestState.`an air spell hits him harder and a fire spell does not`() = runGameTest {
        val type = npcTypes.values.first { it.internalName == "smoke_devil_boss" }
        val attributes = CombatNpcAttributeCollector().collect(type, currHp = 240, maxHp = 240, slayerTask = false)
        val percent = type.param(params.elemental_weakness_percent)
        assertTrue(percent == 20) { "weakness percent $percent, not 20" }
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
        assertTrue(max(CombatSpellAttributes.WindSpell) == BASE_HIT + BASE_HIT * 20 / 100) {
            "air spell max ${max(CombatSpellAttributes.WindSpell)}; attributes $attributes"
        }
        assertTrue(max(CombatSpellAttributes.FireSpell) == BASE_HIT) { "fire spell max ${max(CombatSpellAttributes.FireSpell)}" }
    }

    /**
     * The crevice's Peek (op coverage: a cache option with no handler fails boot) says who is in the room: no one,
     * then the player once they are inside (counted by the arena's area).
     */
    @Test
    fun GameTestState.`peeking through the crevice counts the players in his room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(CREVICE.translate(dx, dz))
            val type = findLocTypes { it.internalName == "slayer_cave_smokedevil_boss_entrance" }.first()
            val op = type.op.indexOfFirst { it.equals("Peek", ignoreCase = true) } + 1
            check(op == 2) { "the crevice's Peek moved: ${type.op.toList()}" }
            // As the real map has it: a wall on the east edge of its tile, used from the east.
            val crevice = placeMapLoc(CREVICE, type, LocShape.WallStraight, LocAngle.East)
            player.placeAt(CREVICE.translate(1, 0))
            advance(ticks = CLOCK_WARMUP)
            player.opLoc2(crevice)
            val empty = BossArenas.peekMessage(0)
            var said = false
            val seen = ArrayList<String>()
            for (t in 0 until PEEK_TICKS) {
                advance(ticks = 1)
                val sent = runCatching { assertMessageSent(empty) }
                if (sent.isSuccess) {
                    said = true
                    break
                }
                seen += "t$t: ${sent.exceptionOrNull()?.message?.substringAfter("(messages=")} route=${player.routeDestination.toList()} " +
                    "interaction=${player.interaction}"
            }
            assertTrue(said) { "no '$empty' within $PEEK_TICKS ticks: at ${player.coords}, ops ${type.op.toList()}; ${seen.joinToString(" | ")}" }
            assertTrue(player.coords == CREVICE.translate(1, 0)) { "peeking moved the player to ${player.coords}" }
            assertTrue(BossArenas.peekMessage(1) != empty && "2" in BossArenas.peekMessage(2)) { "peek lines don't count" }
        }

    /** Through the crevice's entry: the arena spawns him (on_entry). */
    private fun GameTestScope.enterLair(deps: Deps): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(INSIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        // Wiki: Slayer 93 to hurt him (the cache-enricher's slayer_req); below it the player can't attack.
        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
        // The test clock starts near 0, and for the first 8 ticks isInPvpCombat holds ("I'm already under attack.").
        advance(ticks = CLOCK_WARMUP)
        BossArenas.enter(player, ThermyScript.KEY)
        val thermy = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == "smoke_devil_boss" }) { "no Thermy spawned" }
        thermy.infoProtocol = ObservedNpcInfo
        return thermy
    }

    private fun GameTestScope.droppedAt(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -1..4) for (dz in -1..4) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) {
                objTypes[obj].internalName?.removePrefix("cert_")?.let(names::add)
            }
        }
        return names
    }

    private fun GameTestScope.state(thermy: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} interaction=${player.interaction} delayed=${player.isDelayed}; " +
            "thermy hp=${thermy.hitpoints} at ${thermy.coords} mode=${thermy.mode} targetable=${thermy.isTargetable} " +
            "visible=${thermy.isVisible} delayed=${thermy.isDelayed} slot=${thermy.isSlotAssigned}; ${messages()}"

    /** The player's game messages (assertMessageSent lists them all when the text isn't there). */
    private fun GameTestScope.messages(): String =
        try {
            assertMessageSent("\u0000no such message")
            "messages: ?"
        } catch (e: AssertionError) {
            e.message.orEmpty().substringAfter("(messages=", "messages: ?")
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
        /** specs/thermonuclear_smoke_devil.toml: his spawn, and a tile inside the lair within his reach of 8. */
        val SPAWN = CoordGrid(2360, 9452)
        val INSIDE = CoordGrid(2370, 9453)
        /** The boss crevice (loc 535), the real map's tile; Peek is its op2. */
        val CREVICE = CoordGrid(2378, 9452)
        const val PEEK_TICKS = 6
        const val PLAYER_HP = 99
        const val SLAYER_LEVEL = 93
        /** Past isInPvpCombat's 8 ticks from clock 0 (OborFightTest waits 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** Wind Wave's base max hit. */
        const val BASE_HIT = 20
        const val LOW_HP = 15
        const val FIGHT_TICKS = 40
        /**
         * Unarmed, attack 99 against his defence 360 and crush +9 hits about 12% of the time, a swing every 4 ticks: 60
         * ticks failed about once in 7. 300 leaves about 1 in 10,000; the loop ends as soon as he drops.
         */
        const val KILL_TICKS = 300
        /**
         * Defence and magic 99, his ranged roll (310 + 9) x 64: against magic defence 70% land in Ahrim's top and legs
         * (magic +52) and 86% in rune plate (magic -10); a plain ranged roll would land 83% and 49% (ranged 0 and +129).
         * 2000 rolls put the 16-point gap about 8 standard deviations above the ROLLS / 20 it needs.
         */
        const val ROLLS = 2000
        /** From the killing blow to his drop: his death seq, with room to spare. */
        const val DEATH_TICKS = 30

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
                ThermyScript::class,
            )
    }
}
