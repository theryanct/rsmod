package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hunllef.HunllefScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Crystalline Hunllef (specs/crystalline_hunllef.toml, hunllef/Hunllef.kt) spawned by his arena's own entry, with the
 * real combat scripts and the boss engine, on an empty test map (Wiki "Crystalline Hunllef"):
 * - he prays melee first and attacks ranged first, changing style every four attacks (his attack limit follows);
 * - a player under him is stomped, which isn't one of the four;
 * - every sixth off-prayer hit switches his prayer, zeros included, and his id shows it; a hit into his prayer counts
 *   for nothing;
 * - his max hit follows the crystal armour worn (through the prayer: 12/10/8/6);
 * - the magic orb that disables prayers turns them off;
 * - a summon brings 1, 2 or 3 tornadoes by his hitpoints, gone after 20 ticks;
 * - the floor lights up warning, then hurts every tick a player stands on it, and a tile off it is safe.
 * The real map's kill is content/quests HunllefRouteTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HunllefFightTest {
    @Test
    fun GameTestState.`he prays melee, attacks ranged first and changes style every four attacks`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.noPrayerOff(h)
            check(s.prayerSwitch.protecting(h) == HitType.Melee) { state(h) }
            check(s.style(h) == HitType.Ranged) { "not ranged first: ${state(h)}" }
            check(BossAttackLimits.of(h) == setOf("crystal")) { "limit ${BossAttackLimits.of(h)}" }
            repeat(HunllefScript.STYLE_EVERY - s.inStyle(h)) { hook(h, HunllefScript.RANGED_HOOK) }
            check(s.style(h) == HitType.Magic && s.inStyle(h) == 0) { "no change after four: ${state(h)}" }
            check(BossAttackLimits.of(h) == setOf("orb")) { "limit ${BossAttackLimits.of(h)}" }
            repeat(HunllefScript.STYLE_EVERY - 1) { hook(h, HunllefScript.MAGIC_HOOK) }
            check(s.style(h) == HitType.Magic) { "changed before the fourth: ${state(h)}" }
            hook(h, HunllefScript.MAGIC_HOOK)
            check(s.style(h) == HitType.Ranged) { "no change back: ${state(h)}" }
        }

    /** The spec's range 10 on all three ids (HunllefReachEditor): he attacks from where he stands, never walking in. */
    @Test
    fun GameTestState.`he attacks from a distance without walking up`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.floorOff(h)
            val spot = h.coords.translate(2, -AFAR)
            val from = h.coords
            player.placeAt(spot)
            var hurt = false
            var ticks = 0
            while (!hurt && ticks++ < AFAR_WAIT) {
                advance()
                if (player.hitpoints < PLAYER_HP) hurt = true
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (player.coords != spot) player.placeAt(spot)
            }
            check(hurt) { "no attack from $AFAR tiles in $AFAR_WAIT ticks: ${state(h)}" }
            check(h.coords == from) { "he walked from $from to ${h.coords} to attack: ${state(h)}" }
        }

    /** Played out (the spec engine calls his hooks itself): four attacks from afar, then he throws orbs. */
    @Test
    fun GameTestState.`played out, his four crystals are followed by orbs`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.noPrayerOff(h)
            s.floorOff(h)
            val spot = h.coords.translate(2, -AFAR)
            player.placeAt(spot)
            var ticks = 0
            while (s.style(h) == HitType.Ranged && ticks++ < SWITCH_WAIT) {
                advance()
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (player.coords != spot) player.placeAt(spot)
            }
            check(s.style(h) == HitType.Magic && s.inStyle(h) == 0) { "no switch to magic in $SWITCH_WAIT ticks: ${state(h)}" }
            check(ticks >= (HunllefScript.STYLE_EVERY - 1) * HunllefScript.ATTACK_TICKS) { "four attacks in $ticks ticks: faster than his speed" }
            check(BossAttackLimits.of(h) == setOf("orb")) { "limit ${BossAttackLimits.of(h)}" }
        }

    /** Played out: the player stands under him and the ticks run, no hook called by hand. */
    @Test
    fun GameTestState.`under him he stomps, stays where he is, and the stomp isn't one of the four`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.floorOff(h)
            val from = h.coords
            val spot = h.coords.translate(2, 2)
            player.placeAt(spot)
            val before = s.inStyle(h)
            var stomps = 0
            repeat(STOMP_WAIT) {
                advance()
                if (client.mapOf<MessageGame, String> { m -> m.message }.contains(HunllefScript.STOMP_MESSAGE)) stomps++
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (player.coords != spot) player.placeAt(spot)
            }
            check(stomps >= 2) { "$stomps stomps in $STOMP_WAIT ticks under him: ${state(h)}" }
            check(stomps <= STOMP_WAIT / HunllefScript.ATTACK_TICKS + 1) { "$stomps stomps: faster than his attack speed" }
            check(h.coords == from) { "he stepped from $from to ${h.coords}" }
            check(s.inStyle(h) == before) { "a stomp counted: ${state(h)}" }
        }

    /** Played out: a stomp uses up his attack; stepping out after it, the next one waits his attack speed. */
    @Test
    fun GameTestState.`after a stomp, stepping out, he doesn't attack again before his attack speed`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.noPrayerOff(h)
            s.floorOff(h)
            val under = h.coords.translate(2, 2)
            player.placeAt(under)
            var stomped = false
            var ticks = 0
            while (!stomped && ticks++ < STOMP_WAIT) {
                advance()
                stomped = client.mapOf<MessageGame, String> { m -> m.message }.contains(HunllefScript.STOMP_MESSAGE)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (player.coords != under) player.placeAt(under)
            }
            check(stomped) { "no stomp in $STOMP_WAIT ticks under him: ${state(h)}" }
            val spot = h.coords.translate(2, -AFAR)
            player.placeAt(spot)
            val inStyle = s.inStyle(h)
            val style = s.style(h)
            repeat(HunllefScript.ATTACK_TICKS - 1) { t ->
                advance()
                // His attacks count in inStyle as they start (the stomp's own hit may still land: hitpoints say nothing).
                check(s.inStyle(h) == inStyle && s.style(h) == style) {
                    "he attacked ${t + 1} tick(s) after the stomp: ${state(h)}"
                }
                if (player.coords != spot) player.placeAt(spot)
            }
        }

    @Test
    fun GameTestState.`every sixth off-prayer hit switches his prayer, zeros included, and blocked hits count for nothing`() =
        fight {
            val h = setUp()
            val p = script().prayerSwitch
            repeat(4) { hit(h, HitType.Melee, 20) }
            check(p.protecting(h) == HitType.Melee && h.hitpoints == h.baseHitpointsLvl) { "melee got through: ${state(h)}" }
            repeat(HunllefScript.OFF_PRAYER_SWITCH - 1) { hit(h, HitType.Ranged, 0) }
            check(p.protecting(h) == HitType.Melee) { "switched before the sixth: ${state(h)}" }
            hit(h, HitType.Ranged, 0)
            check(p.protecting(h) == HitType.Ranged) { "six zeros didn't switch him: ${state(h)}" }
            check(h.visType.internalName == "crystal_hunllef_ranged" && h.type.internalName == "crystal_hunllef_melee") { state(h) }
            val hp = h.hitpoints
            hit(h, HitType.Ranged, 30)
            check(h.hitpoints == hp) { "ranged got through his new prayer: ${state(h)}" }
        }

    @Test
    fun GameTestState.`his max hit follows the crystal armour worn`() =
        fight {
            setUp()
            val s = script()
            check(s.maxHit(player, prayed = true) == 12 && s.tierSum(player) == 0) { "no armour: ${s.maxHit(player, true)}" }
            wear(1)
            check(s.tierSum(player) == 3 && s.maxHit(player, prayed = true) == 10) { "basic: ${s.maxHit(player, true)}" }
            wear(3)
            check(s.tierSum(player) == 9 && s.maxHit(player, prayed = true) == 6) { "perfected: ${s.maxHit(player, true)}" }
            check(s.maxHit(player, prayed = false) == HunllefScript.estimate("unprayed_max_t9"))
            check(s.tornadoRange(player) == 5..10) { "tornado ${s.tornadoRange(player)}" }
        }

    @Test
    fun GameTestState.`the prayer-disabling orb turns his target's prayers off`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            random.then = 0
            hook(h, HunllefScript.MAGIC_HOOK)
            var seen = false
            repeat(8) {
                if (!seen) {
                    advance()
                    seen = client.mapOf<MessageGame, String> { m -> m.message }.contains(HunllefScript.PRAYERS_DISABLED)
                }
            }
            check(seen) { "no prayer-disable message" }
            check(player.vars[varbits.protect_from_magic] == 0) { "Protect from Magic is still on" }
        }

    @Test
    fun GameTestState.`a summon brings tornadoes by his hitpoints and they last 20 ticks`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            toFirst(h)
            s.tornadoNext(h)
            hook(h, HunllefScript.RANGED_HOOK)
            check(s.tornadoes(h).size == 1) { "full hitpoints: ${s.tornadoes(h).size} tornadoes" }
            check(s.inStyle(h) == 1) { "the summon wasn't one of the four: ${state(h)}" }
            advance(ticks = HunllefScript.TORNADO_TICKS + 2)
            check(s.tornadoes(h).isEmpty()) { "tornadoes outlived 20 ticks: ${s.tornadoes(h).map { it.coords }}" }
            h.hitpoints = h.baseHitpointsLvl / 4
            s.noTornadoes(h)
            toFirst(h)
            s.tornadoNext(h)
            hook(h, HunllefScript.RANGED_HOOK)
            check(s.tornadoes(h).size == 3) { "under a third: ${s.tornadoes(h).size} tornadoes" }
        }

    /** Wiki (Corrupted Hunllef, the same cycle): a summon "never" is "the last attack before switching styles". */
    @Test
    fun GameTestState.`a summon due on the fourth attack waits for the next style`() =
        fight {
            val h = setUp()
            val s = script()
            s.noTornadoes(h)
            s.noPrayerOff(h)
            toFirst(h)
            repeat(HunllefScript.STYLE_EVERY - 1) { hook(h, styleHook(h)) }
            check(s.inStyle(h) == HunllefScript.STYLE_EVERY - 1) { state(h) }
            val style = s.style(h)
            s.tornadoNext(h)
            hook(h, styleHook(h))
            check(s.tornadoes(h).isEmpty()) { "summoned as the fourth: ${state(h)}" }
            check(s.style(h) != style && s.inStyle(h) == 0) { "the fourth didn't switch him: ${state(h)}" }
            hook(h, styleHook(h))
            check(s.tornadoes(h).isNotEmpty() && s.inStyle(h) == 1) { "no summon as the next style's first: ${state(h)}" }
        }

    /**
     * The floor and three tornadoes at once each take one step a tick, and the tick ends: each of them re-queueing itself
     * on the world queue (which runs what is added while it runs) kept the first tick from ever ending.
     */
    @Test
    fun GameTestState.`with the floor lit and three tornadoes out, one tick steps each once and ends`() =
        fight {
            val h = setUp { for (tile in HunllefScript.FLOOR) placeMapLoc(tile, locTypes.values.first { it.internalName == FLOOR_LOC }, shape = LocShape.GroundDecor) }
            val s = script()
            s.noTornadoes(h)
            s.noPrayerOff(h)
            advanceUntil({ s.floorPattern(h).isNotEmpty() }, timeoutTicks = HunllefScript.estimate("floor_first_ticks") + 3) { "no floor" }
            player.placeAt(HunllefScript.FLOOR.first { !under(h, it) && it !in s.floorPattern(h) })
            h.hitpoints = h.baseHitpointsLvl / 4
            toFirst(h)
            s.tornadoNext(h)
            hook(h, HunllefScript.RANGED_HOOK)
            val tornadoes = s.tornadoes(h)
            check(tornadoes.size == 3) { "under a third: ${tornadoes.size} tornadoes" }
            val at = tornadoes.map { it.coords }
            val step = s.floorStep(h)
            check(step >= 0) { "the floor went out" }
            advance()
            check(s.tornadoes(h) == tornadoes && tornadoes.all { it.isSlotAssigned }) { "a tornado ended: ${s.tornadoes(h).map { it.coords }}" }
            for ((t, from) in tornadoes.zip(at)) check(t.coords.chebyshevDistance(from) <= 1) { "a tornado moved $from -> ${t.coords}" }
            check(s.floorStep(h) == step + 1) { "the floor stepped ${step} -> ${s.floorStep(h)}" }
        }

    /** His attacks until the next is the first of a style (no tornado or prayer orb meanwhile). */
    private fun GameTestScope.toFirst(h: Npc) {
        val s = script()
        repeat(HunllefScript.STYLE_EVERY) { if (s.inStyle(h) != 0) hook(h, styleHook(h)) }
        check(s.inStyle(h) == 0) { state(h) }
    }

    private fun GameTestScope.styleHook(h: Npc): String =
        if (script().style(h) == HitType.Magic) HunllefScript.MAGIC_HOOK else HunllefScript.RANGED_HOOK

    @Test
    fun GameTestState.`the floor warns, then hurts every tick on it and not off it`() =
        fight {
            val h = setUp { for (tile in HunllefScript.FLOOR) placeMapLoc(tile, locTypes.values.first { it.internalName == FLOOR_LOC }, shape = LocShape.GroundDecor) }
            val s = script()
            s.noTornadoes(h)
            advanceUntil({ s.floorPattern(h).isNotEmpty() }, timeoutTicks = HunllefScript.estimate("floor_first_ticks") + 3) { "no floor" }
            val pattern = s.floorPattern(h)
            val lit = pattern.first()
            check(s.floorAt(lit)?.id == loc("${FLOOR_LOC}_warning")) { "not the warning tile: ${s.floorAt(lit)}" }
            val off = HunllefScript.FLOOR.first { it !in pattern }
            check(s.floorAt(off)?.id == loc(FLOOR_LOC)) { "a tile off the pattern lit: ${s.floorAt(off)}" }
            // Warning only: standing on it does nothing yet (his own attacks aside: at most one in a few ticks).
            player.placeAt(pattern.first { !under(h, it) })
            check(hurtTicks(2) <= 1) { "the warning floor hurt" }
            advanceUntil({ s.floorHurts(h) }, timeoutTicks = 15) { "never hurt" }
            check(s.floorAt(lit)?.id == loc("${FLOOR_LOC}_hit")) { "not the hit tile: ${s.floorAt(lit)}" }
            check(hurtTicks(2) == 2) { "the lit floor didn't hurt every tick" }
        }

    /* Helpers */

    private fun GameTestScope.script(): HunllefScript = checkNotNull(HunllefScript.live) { "hunllef script not booted" }

    /** Spawned by the arena's own entry (as the entrance does), praying melee. */
    private fun GameTestScope.setUp(map: GameTestScope.() -> Unit = {}): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        map()
        player.placeAt(ROOM_LAND)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance()
        BossArenas.enter(player, HunllefScript.KEY)
        advance()
        val h = npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == "crystal_hunllef_melee" }
        checkNotNull(h) { "the arena didn't spawn him" }
        h.infoProtocol = ObservedNpcInfo
        return h
    }

    private fun GameTestScope.hook(h: Npc, name: String) {
        val event = BossHookEvent(h, player, name)
        eventBus.publish(event)
        check(event.answered) { "$name wasn't answered" }
    }

    private fun GameTestScope.hit(h: Npc, type: HitType, damage: Int) {
        h.queueHit(player, 1, type, damage)
        advance(ticks = 2)
    }

    private fun GameTestScope.wear(tier: Int) {
        player.worn[Wearpos.Hat.slot] = InvObj(objTypes.values.first { it.internalName == "gauntlet_helmet_t$tier" })
        player.worn[Wearpos.Torso.slot] = InvObj(objTypes.values.first { it.internalName == "gauntlet_chestplate_t$tier" })
        player.worn[Wearpos.Legs.slot] = InvObj(objTypes.values.first { it.internalName == "gauntlet_platelegs_t$tier" })
    }

    /** Of the next [ticks] ticks, how many hurt the player (hitpoints held at full between them). */
    private fun GameTestScope.hurtTicks(ticks: Int): Int {
        var hurt = 0
        repeat(ticks) {
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance()
            if (player.hitpoints < PLAYER_HP) hurt++
        }
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        return hurt
    }

    private fun under(h: Npc, c: CoordGrid): Boolean = c.x in h.coords.x until h.coords.x + 5 && c.z in h.coords.z until h.coords.z + 5

    private fun GameTestScope.loc(name: String): Int = locTypes.values.first { it.internalName == name }.id

    private fun GameTestScope.state(h: Npc): String {
        val p = script().prayerSwitch
        val him = "hunllef as ${h.visType.internalName} hp=${h.hitpoints} prays=${p.protecting(h)} hits=${p.hits(h)}"
        val style = "style=${script().style(h)} inStyle=${script().inStyle(h)}"
        return "$him $style; player hp=${player.hitpoints} at ${player.coords}"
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

    class Deps @Inject constructor()

    private fun GameTestState.fight(block: GameTestScope.() -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ -> block() }

    private companion object {
        /** The spec's spawn and the entry's land. */
        val SPAWN = CoordGrid(1909, 5686, 1)
        val ROOM_LAND = CoordGrid(1911, 5682, 1)
        const val PLAYER_HP = 99
        /** Tiles south of his south edge: inside his room, out of melee reach. */
        const val AFAR = 4
        /** His first attacks (every 5 ticks), with room for misses and zeros. */
        const val AFAR_WAIT = 60
        /** His first four attacks at his speed of 5, with the spawn's wait and room to spare. */
        const val SWITCH_WAIT = 60
        /** Ticks under him: room for at least two stomps at his speed of 5. */
        const val STOMP_WAIT = 16
        const val FLOOR_LOC = "prif_gauntlet_floor_tile_01"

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
                HunllefScript::class,
            )
    }
}
