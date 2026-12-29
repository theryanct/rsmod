package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossRealm
import org.rsmod.content.bosses.toolkit.BossRealmScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.whisperer.WhispererScript
import org.rsmod.content.bosses.whisperer.WhispererSpecials
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Whisperer (specs/whisperer.toml, whisperer/Whisperer.kt, whisperer/WhispererSpecials.kt) on the test world's open
 * floor at her cathedral's tiles (the real map's walls and way in: generic-locs LassarUndercityRouteTest). Wiki "The
 * Whisperer" and its Strategies page:
 * - Without the blackstone fragment "the player will refuse to fight her": ours until DT2, a player with none anywhere
 *   gets the plain one at the Odd Figure, one in the bank is refused with a line.
 * - Disturbing the figure knocks the player back (3 tiles, Estimate), never onto a blocked tile; she emerges.
 * - Her volley pattern by the specials used; at 720 she begins a special and takes 70% less from the real realm.
 * - At 0 she heals 140, once, and pulls everyone inside into the Shadow Realm.
 * - Nobody is left in the Shadow Realm: walking out of it, logging in inside it, and her reset all end in the real one.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WhispererFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val collision: CollisionFlagMap,
        val npcHit: NpcHitModifier,
        val objRepo: ObjRepository,
    )

    @Test
    fun GameTestState.`the figure gives a fragment to a player with none and refuses one whose fragment is banked`() =
        fightTest { deps ->
            val figure = setUp()
            player.opNpc1(figure)
            advanceUntil({ player.inv.any { it?.id == fragment().id } || bossOf(deps) != null }, timeoutTicks = OP_TICKS) {
                "no fragment given at the figure: inv ${player.inv.mapNotNull { it?.id }}"
            }
            assertMessageSent(WhispererScript.GIVEN_LINE)
            advanceUntil({ bossOf(deps) != null }, timeoutTicks = EMERGE_ROOM) { "she never emerged after the gift" }
            advanceUntil({ script().fight(checkNotNull(bossOf(deps))) != null }, timeoutTicks = 2) { "no fight" }
            endFights(deps)
            advance(ticks = 1)
            // Banked: refused, nothing given, no fight.
            for (i in player.inv.indices) player.inv[i] = null
            val bank = player.invMap.getOrPut(cacheTypes.invs[invs.bank])
            bank[0] = InvObj(fragment())
            val again = figureOf(deps) ?: setUp()
            player.placeAt(SOUTH_OF_HER)
            player.opNpc1(again)
            check(seenWithin(WhispererScript.REFUSE_LINE, OP_TICKS)) { "no '${WhispererScript.REFUSE_LINE}'" }
            check(player.inv.none { it?.id == fragment().id }) { "a second fragment was given with one in the bank" }
            check(bossOf(deps) == null) { "she came out for a player whose fragment is in the bank" }
        }

    @Test
    fun GameTestState.`disturbing her knocks the player back three open tiles and she emerges`() =
        fightTest { deps ->
            val figure = setUp()
            player.inv[0] = InvObj(fragment())
            player.opNpc1(figure)
            advanceUntil({ player.coords.z <= SOUTH_OF_HER.z - KNOCKBACK }, timeoutTicks = OP_TICKS) {
                "no knockback: at ${player.coords}"
            }
            check(player.coords == SOUTH_OF_HER.translate(0, -KNOCKBACK)) { "knocked to ${player.coords}" }
            advanceUntil({ bossOf(deps) != null }, timeoutTicks = EMERGE_ROOM) { "she never emerged" }
            val boss = checkNotNull(bossOf(deps))
            check(boss.coords == FIGURE_AT) { "she emerged at ${boss.coords}" }
            check(figureOf(deps) == null) { "the figure stayed beside her" }
            check(player.inv.any { it?.id == fragmentActive().id }) { "the fragment didn't charge: ${player.inv.mapNotNull { it?.id }}" }
        }

    @Test
    fun GameTestState.`the knockback stops short of a blocked tile`() =
        fightTest { deps ->
            val figure = setUp()
            player.inv[0] = InvObj(fragment())
            val wall = SOUTH_OF_HER.translate(0, -2)
            deps.collision.add(wall.x, wall.z, wall.level, CollisionFlag.LOC)
            try {
                player.opNpc1(figure)
                advanceUntil({ bossOf(deps) != null }, timeoutTicks = OP_TICKS + EMERGE_ROOM) { "she never emerged" }
                check(player.coords == SOUTH_OF_HER.translate(0, -1)) { "knocked to ${player.coords} with $wall blocked" }
            } finally {
                deps.collision.remove(wall.x, wall.z, wall.level, CollisionFlag.LOC)
            }
        }

    @Test
    fun GameTestState.`her volleys follow the specials used`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            repeat(PATTERN_TRIES) {
                fight.specialsUsed = 0
                val none = script().pattern(fight)
                check(none.distinct().size == 1) { "before any special: $none" }
                fight.specialsUsed = 1
                val one = script().pattern(fight)
                check(one[0] == one[1] && one[2] != one[0]) { "after one special: $one" }
                fight.specialsUsed = 3
                val three = script().pattern(fight)
                check(three[0] == three[2] && three[1] != three[0]) { "after three specials: $three" }
            }
        }

    @Test
    fun GameTestState.`at 720 she begins a special and takes 70 percent less from the real realm`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            boss.hitpoints = WhispererSpecials.THRESHOLDS[0] + 1
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ fight.specialsStarted == 1 }, timeoutTicks = SPECIAL_ROOM) { "no special at ${boss.hitpoints}" }
            val before = boss.hitpoints
            boss.queueHit(player, 1, HitType.Melee, BIG_HIT, deps.npcHit)
            advance(ticks = 3)
            val taken = before - boss.hitpoints
            check(taken == BIG_HIT * 30 / 100) { "took $taken of $BIG_HIT in her special (want ${BIG_HIT * 30 / 100})" }
        }

    @Test
    fun GameTestState.`at 0 she heals 140 once and pulls the player into the shadow realm`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            fight.specialsStarted = WhispererSpecials.THRESHOLDS.size
            fight.specialsUsed = WhispererSpecials.THRESHOLDS.size
            boss.hitpoints = 5
            boss.queueHit(player, 1, HitType.Melee, 5, deps.npcHit)
            advanceUntil({ fight.enraged }, timeoutTicks = SPECIAL_ROOM) { "no enrage at ${boss.hitpoints}" }
            check(boss.hitpoints == WhispererScript.ENRAGE_HEAL) { "${boss.hitpoints} after her enrage" }
            check(BossRealm.inTwinOfSpec(spec(), player.coords)) { "not pulled in: ${player.coords}" }
            advance(ticks = 2)
            check(BossRealm.inTwinOfSpec(spec(), boss.coords)) { "she stayed in the real realm: ${boss.coords}" }
        }

    @Test
    fun GameTestState.`walking out of the shadow realm or logging in inside it ends on the real map`() =
        fightTest { deps ->
            setUp()
            val twinLobby = LOBBY.translate(TWIN_DX, 0)
            player.placeAt(FLOOR.translate(TWIN_DX, 0))
            advance(ticks = 3)
            player.placeAt(twinLobby)
            advanceUntil({ player.coords == LOBBY }, timeoutTicks = WALK_TICKS) { "left the twin to ${player.coords}" }
            player.placeAt(FLOOR.translate(TWIN_DX, 0))
            advance(ticks = 2)
            relog()
            advance(ticks = 2)
            check(!BossRealm.inTwinOfSpec(spec(), player.coords)) { "logged in inside the twin: ${player.coords}" }
        }

    @Test
    fun GameTestState.`her reset brings everyone back to the real realm and the figure returns`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            player.placeAt(FLOOR.translate(TWIN_DX, 0))
            advance(ticks = 2)
            script().end(fight, died = false)
            advance(ticks = 1)
            check(!BossRealm.inTwinOfSpec(spec(), player.coords)) { "still in the twin after her reset: ${player.coords}" }
            check(bossOf(deps) == null) { "she stayed after her reset" }
            check(figureOf(deps) != null) { "the figure didn't come back" }
            check(player.inv.none { it?.id == fragmentActive().id }) { "the fragment stayed charged after the fight" }
        }

    @Test
    fun GameTestState.`her death in the shadow realm brings the player back before her loot falls`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            fight.specialsStarted = WhispererSpecials.THRESHOLDS.size
            fight.specialsUsed = WhispererSpecials.THRESHOLDS.size
            boss.hitpoints = 1
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ fight.enraged }, timeoutTicks = SPECIAL_ROOM) { "no enrage" }
            check(BossRealm.inTwinOfSpec(spec(), player.coords)) { "the enrage didn't pull the player in: ${player.coords}" }
            boss.hitpoints = 1
            // A queued hit gives no hero points (a real attack does: PlayerAttackManager); without a hero NpcDeath drops
            // nothing (CI 52449619383: no obj anywhere). The player is her killer, as in a real fight.
            boss.heroPoints(player, 1)
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ !boss.isSlotAssigned || boss.hitpoints <= 0 && script().fight(boss) == null }, timeoutTicks = DEATH_TICKS) {
                "she never died: ${boss.hitpoints}"
            }
            check(!BossRealm.inTwinOfSpec(spec(), player.coords)) { "left in the Shadow Realm at her death: ${player.coords}" }
            val diedAt = boss.coords
            advance(ticks = DEATH_TICKS)
            // Over her whole arena, both realms: where it fell, printed (CI 52446383353 found none beside her tile).
            val inTwin = arenaObjs(deps, TWIN_DX)
            val real = arenaObjs(deps, 0)
            println("WHISP LOOT died at $diedAt, player ${player.coords}; real ${real.map { "${it.type}@${it.coords}" }}; twin ${inTwin.map { "${it.type}@${it.coords}" }}")
            check(inTwin.isEmpty()) { "loot in the Shadow Realm: ${inTwin.map { it.coords }}" }
            check(real.isNotEmpty()) { "no loot anywhere in her arena on the real map (she died at $diedAt, player at ${player.coords})" }
            // Where they can reach it: her tile or theirs (NpcDeath's reach rule), on the real map.
            check(real.all { !BossRealm.inTwinOfSpec(spec(), it.coords) }) { "loot off the real map: ${real.map { it.coords }}" }
        }

    @Test
    fun GameTestState.`her screech puts her south of her tile and she stays there`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            val home = boss.spawnCoords
            fight.rotation = listOf(WhispererSpecials.Kind.Screech, WhispererSpecials.Kind.Seeds, WhispererSpecials.Kind.Souls)
            boss.hitpoints = WhispererSpecials.THRESHOLDS[0] + 1
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ fight.special != null }, timeoutTicks = SPECIAL_ROOM) { "no special at ${boss.hitpoints}" }
            check(fight.special?.kind == WhispererSpecials.Kind.Screech) { "not her screech: ${fight.special?.kind}" }
            val at = boss.coords
            check(at != home) { "her screech didn't move her: $at" }
            repeat(HOLD_TICKS) {
                advance(ticks = 1)
                check(boss.coords == at) { "she moved from $at to ${boss.coords} in her screech (her tile $home, mode ${boss.mode})" }
            }
        }

    /**
     * Wiki "The Whisperer/Strategies", Soul Siphon: the souls are killed in the Shadow Realm while she fights the player,
     * "a venator bow can kill all of the spirits", and the venator bow's bounce works "in a multicombat area" (Venator
     * bow): a player she has in combat can attack a soul. Single-way, PvNCombatScript refuses it ("I'm already under
     * attack.", 52489789956's lost Soul Siphon).
     */
    @Test
    fun GameTestState.`a lost soul in the shadow realm can be attacked while she has the player in combat`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            advanceUntil({ player.isInPvnCombat() }, timeoutTicks = ENGAGE_TICKS) { "she never had the player in combat" }
            fight.rotation = listOf(WhispererSpecials.Kind.Souls, WhispererSpecials.Kind.Screech, WhispererSpecials.Kind.Seeds)
            boss.hitpoints = WhispererSpecials.THRESHOLDS[0] + 1
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ fight.special != null }, timeoutTicks = SPECIAL_ROOM) { "no special at ${boss.hitpoints}" }
            val run = fight.special as? WhispererSpecials.SoulRun ?: error("not her Soul Siphon: ${fight.special?.kind}")
            val soul = run.souls.first().shadow
            player.placeAt(soul.coords.translate(0, -1))
            advance(ticks = 1)
            check(BossRealm.inTwinOfSpec(spec(), player.coords)) { "not in the twin: ${player.coords}" }
            check(player.isInPvnCombat()) { "the player isn't in combat with her any more: the test shows nothing" }
            player.opNpc2(soul)
            check(!seenWithin(UNDER_ATTACK, SOUL_HIT_TICKS)) { "'$UNDER_ATTACK' on a soul in her Soul Siphon" }
            check(soul.hitpoints < soul.baseHitpointsLvl || !soul.isSlotAssigned || run.souls.first().dead || player.interaction != null) {
                "the player isn't attacking the soul: interaction ${player.interaction}"
            }
        }

    @Test
    fun GameTestState.`a teleport out of the shadow realm lands where it took them`() =
        fightTest { deps ->
            emerge(deps)
            player.placeAt(FLOOR.translate(TWIN_DX, 0))
            advance(ticks = 3)
            check(BossRealm.inTwinOfSpec(spec(), player.coords)) { "not in the twin: ${player.coords}" }
            allocZoneCollision(AWAY)
            player.teleport(AWAY)
            advance(ticks = 3)
            check(player.coords == AWAY) { "the teleport to $AWAY ended at ${player.coords}" }
            check(player.inv.none { it?.id == fragmentActive().id }) { "the fragment stayed charged after leaving" }
        }

    @Test
    fun GameTestState.`her death goes on when her last player leaves as it lands, and she drops from her own table`() =
        fightTest { deps ->
            val boss = emerge(deps)
            val fight = fight(boss)
            fight.specialsStarted = WhispererSpecials.THRESHOLDS.size
            fight.specialsUsed = WhispererSpecials.THRESHOLDS.size
            boss.hitpoints = 1
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ fight.enraged }, timeoutTicks = SPECIAL_ROOM) { "no enrage" }
            boss.hitpoints = 1
            boss.heroPoints(player, 1)
            boss.queueHit(player, 1, HitType.Melee, 1, deps.npcHit)
            advanceUntil({ boss.hitpoints <= 0 }, timeoutTicks = DEATH_TICKS) { "her death never began: ${boss.hitpoints}" }
            val diedAt = boss.coords
            // Out of the arena while her death runs: the arena's leave check resets it (every 4 ticks).
            allocZoneCollision(AWAY)
            player.teleport(AWAY)
            advance(ticks = DEATH_TICKS)
            check(!boss.isSlotAssigned) { "she is still there" }
            // Her killer can't reach her tile from where they are: NpcDeath drops under the killer (NpcDeath.kt:65).
            val loot = (-1..1).flatMap { dx -> (-1..1).flatMap { dz -> deps.objRepo.findAll(AWAY.translate(dx, dz)).toList() } }
            println("WHISP LOOT AWAY died at $diedAt; at the killer ${loot.map { "${it.type}@${it.coords}" }}")
            // Her table (api/death drop_tables.tsv, 12204): never only bones.
            check(loot.any { it.type != BONES && it.type != CERT_BONES }) { "nothing of her own table under the killer: ${loot.map { it.type }}" }
            advance(ticks = WhispererScript.RESPAWN_TICKS + 1)
            check(figureOf(deps) != null) { "the figure didn't come back after her death" }
        }

    /**
     * Seed layout 1 puts two safe seeds (2656,6371 and 2658,6369) under her 3x3 (2656-2658, 6369-6371): a player must be
     * able to step there, or that layout could never be cleared (review 14260d13b). Walked to by a click, as a player.
     */
    @Test
    fun GameTestState.`a player can walk onto the seed tiles under her`() =
        fightTest { deps ->
            val boss = emerge(deps)
            check(boss.coords == FIGURE_AT) { "she isn't on her tile: ${boss.coords}" }
            for (tile in UNDER_HER_SEEDS) {
                player.moveGameClick(tile)
                advanceUntil({ player.coords == tile }, timeoutTicks = UNDER_WALK_TICKS) { "couldn't walk to $tile under her (at ${player.coords})" }
            }
        }

    @Test
    fun GameTestState.`the odd figure waits for a player standing on its tiles`() =
        fightTest { deps ->
            val boss = emerge(deps)
            // Her reset brings the figure back at once; a player on its 3x3 holds it off.
            player.placeAt(FIGURE_AT.translate(1, 1))
            advance(ticks = 1)
            script().end(fight(boss), died = false)
            // The line goes out as end() runs (between ticks): read before the next tick clears it.
            check(sent(WhispererScript.WAIT_LINE)) { "no '${WhispererScript.WAIT_LINE}'" }
            advance(ticks = 3)
            check(figureOf(deps) == null) { "the figure came back on top of the player at ${player.coords}" }
            player.placeAt(SOUTH_OF_HER.translate(0, -3))
            advanceUntil({ figureOf(deps) != null }, timeoutTicks = 3) { "the figure never came back once the tile was free" }
            check(figureOf(deps)?.coords == FIGURE_AT) { "the figure came back at ${figureOf(deps)?.coords}" }
        }

    /* Helpers */

    private fun GameTestState.fightTest(vararg extra: KClass<out PluginScript>, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, *extra) { deps ->
            try {
                body(deps)
            } finally {
                endFights(deps)
            }
        }

    private fun GameTestScope.endFights(deps: Deps) {
        val live = WhispererScript.live ?: return
        for (npc in deps.npcs.filter { it.type.internalName == MAIN }.toList()) live.fight(npc)?.let { live.end(it, died = false) }
    }

    /** Every obj on her arena's floor (x 2643-2669, z 6353-6383), [dx] tiles west for the Shadow Realm. */
    private fun arenaObjs(deps: Deps, dx: Int) =
        (2643..2669).flatMap { x -> (6353..6383).flatMap { z -> deps.objRepo.findAll(CoordGrid(x + dx, z, 0)).toList() } }

    private fun GameTestScope.sent(line: String): Boolean = runCatching { assertMessageSent(line) }.isSuccess

    /** [line] went out within [ticks] (the capture holds one tick's messages: read each tick). */
    private fun GameTestScope.seenWithin(line: String, ticks: Int): Boolean {
        if (sent(line)) return true
        repeat(ticks) {
            advance(ticks = 1)
            if (sent(line)) return true
        }
        return false
    }

    private fun script(): WhispererScript = checkNotNull(WhispererScript.live) { "her script isn't running" }

    private fun fight(boss: Npc): WhispererScript.Fight = checkNotNull(script().fight(boss)) { "no fight" }

    private fun spec() = org.rsmod.content.bosses.spec.BossSpecLoader.load(WhispererScript.KEY)

    private fun GameTestScope.fragment() = findObjType { it.internalName == "blackstone_fragment" }.first()

    private fun GameTestScope.fragmentActive() = findObjType { it.internalName == "blackstone_fragment_active" }.first()

    private fun bossOf(deps: Deps): Npc? = deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned }

    private fun figureOf(deps: Deps): Npc? = deps.npcs.firstOrNull { it.type.internalName == FIGURE && it.isSlotAssigned }

    /** Her floor and lobby, both realms, allocated; the Odd Figure at her tile; the player south of her, ready. */
    private fun GameTestScope.setUp(): Npc {
        for (x in ZONES_X) for (z in ZONES_Z) {
            allocZoneCollision(CoordGrid(x, z, 0))
            allocZoneCollision(CoordGrid(x + TWIN_DX, z, 0))
        }
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = CLOCK_WARMUP)
        val type = npcTypes.values.first { it.internalName == FIGURE }
        val figure = spawnNpc(FIGURE_AT, type)
        figure.infoProtocol = ObservedNpcInfo
        player.placeAt(SOUTH_OF_HER)
        return figure
    }

    private fun GameTestScope.emerge(deps: Deps): Npc {
        val figure = setUp()
        player.inv[0] = InvObj(fragment())
        player.opNpc1(figure)
        advanceUntil({ bossOf(deps) != null }, timeoutTicks = OP_TICKS + EMERGE_ROOM) { "she never emerged" }
        val boss = checkNotNull(bossOf(deps))
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        advanceUntil({ script().fight(boss) != null }, timeoutTicks = 2) { "no fight for her" }
        return boss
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
        const val MAIN = "whisperer"
        const val FIGURE = "whisperer_spawn"
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val OP_TICKS = 6
        /** WhispererScript.EMERGE_TICKS and room. */
        const val EMERGE_ROOM = 8
        const val SPECIAL_ROOM = 6
        const val DEATH_TICKS = 20
        const val WALK_TICKS = 4
        const val KNOCKBACK = WhispererScript.KNOCKBACK_TILES
        const val BIG_HIT = 100
        const val PATTERN_TRIES = 20
        const val TWIN_DX = -256
        /** specs/whisperer.toml: her tile (the figure's world spawn), a floor tile, the lobby (CI 52432344696). */
        val FIGURE_AT = CoordGrid(2656, 6369, 0)
        val FLOOR = CoordGrid(2656, 6360, 0)
        val LOBBY = CoordGrid(2656, 6390, 0)
        /** South of her 3x3, beside its middle. */
        val SOUTH_OF_HER = CoordGrid(2657, 6368, 0)
        val ZONES_X = listOf(2640, 2648, 2656, 2664)
        val ZONES_Z = listOf(6352, 6360, 6368, 6376, 6384)
        /** Far from her arena (Varrock square): where a teleport takes the player. */
        val AWAY = CoordGrid(3213, 3424, 0)
        /** Seed layout 1's two safe tiles under her 3x3, and the ticks to walk to one. */
        val UNDER_HER_SEEDS = listOf(CoordGrid(2656, 6371, 0), CoordGrid(2658, 6369, 0))
        const val UNDER_WALK_TICKS = 12
        /** Ticks she is watched after a move of hers. */
        const val HOLD_TICKS = 4
        /** Her first volley lands within this (her attack speed and the walk out, with room). */
        const val ENGAGE_TICKS = 20
        const val SOUL_HIT_TICKS = 4
        const val UNDER_ATTACK = "I'm already under attack."
        /** Obj ids: bones, and their note. */
        const val BONES = 526
        const val CERT_BONES = 527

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
                PlayerDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                BossMovesScript::class,
                BossRealmScript::class,
                WhispererScript::class,
            )
    }
}
