@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.features.setBossDropMultiplier
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.freeze.isStunned
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hespori.HesporiClears
import org.rsmod.content.bosses.hespori.HesporiReachEditor
import org.rsmod.content.bosses.hespori.HesporiScript
import org.rsmod.content.bosses.hespori.HesporiVarbits
import org.rsmod.content.bosses.hespori.HesporiVarps
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Hespori (specs/hespori.toml, hespori/Hespori.kt, the toolkit's `shielded_by` and `entangle`) in his cave, spawned by
 * the arena (on_entry), with the real combat scripts. Wiki "Hespori", "Hespori/Strategies":
 * - Four flowers open as he rises, again at 66% and 33%; while one lives no hit hurts him; each dies to one hit.
 * - The vines hold the player 10 ticks, then 40 unless they break free: five clicks loosen them, the sixth frees.
 *   Leaving the cave, logging out, dying or his death frees them too, and nothing of the hold stays behind.
 * - "Clear the Hespori patch to receive its drops": the kill leaves the patch dead for its hero (saved, through a
 *   logout); Clear pays once, into the inventory or beside the player; the kill counts; no Farming xp.
 * - The static cave (the owner's rule): a second player's Harvest while he is out gets "Hespori is already out.", and
 *   once nobody is in the cave he and his flowers go.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HesporiFightTest {
    class Deps
    @Inject
    constructor(val npcs: NpcList, val moves: BossMovesScript, val objRepo: ObjRepository, val collision: CollisionFlagMap)

    /** Red without `shielded_by` (his hp drops with the flowers open). */
    @Test
    fun GameTestState.`his four flowers keep him from harm until the last one dies`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val open = open(deps)
            assertTrue(open.size == 4) { "open flowers: ${open.map { it.coords }}" }
            hit(boss, HIT)
            assertTrue(boss.hitpoints == HESPORI_HP) { "hurt with four flowers open: ${boss.hitpoints}" }
            for (flower in open.drop(1)) killFlower(flower)
            hit(boss, HIT)
            assertTrue(boss.hitpoints == HESPORI_HP) { "hurt with one flower open: ${boss.hitpoints}" }
            assertTrue(closed(deps).size == 3) { "closed flowers: ${closed(deps).map { it.coords }}" }
            killFlower(open.first())
            hit(boss, HIT)
            assertTrue(boss.hitpoints == HESPORI_HP - HIT) { "not hurt with every flower closed: ${boss.hitpoints}" }
        }

    @Test
    fun GameTestState.`he and his flowers, open or closed, never leave their spots`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            val spots = HesporiScript.FLOWER_SPOTS.map { (dx, dz) -> home.translate(dx, dz) }.toSet()
            assertTrue(open(deps).map { it.coords }.toSet() == spots) { "open flowers: ${open(deps).map { it.coords }}, spots $spots" }
            // Their types' default Wander (range 5) would have moved some of four flowers by now.
            stayPut(deps, boss, home, spots)
            killFlower(open(deps).first())
            assertTrue(closed(deps).size == 1) { "closed flowers: ${closed(deps).map { it.coords }}" }
            stayPut(deps, boss, home, spots)
        }

    /**
     * In combat he stays rooted, also against a player who keeps moving several tiles away: his reach covers the cave
     * (HesporiReachEditor). With his type's default reach of 1 he walked up to the player like a melee npc and took his
     * flowers with him, out of a melee player's reach (HesporiRouteTest, CI 51796930075: he stood 5 east, 1 north).
     */
    @Test
    fun GameTestState.`in combat he attacks a player who moves about the cave and never leaves his spawn tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            check(home == SPAWN) { "he rose at $home, not $SPAWN" }
            for (flower in open(deps)) killFlower(flower)
            val attacks = ArrayList<CoordGrid>()
            val previous = CombatHooks.listener
            CombatHooks.listener = HitsOn(player) { attacks += boss.coords }
            try {
                boss.actionDelay = boss.currentMapClock
                val tiles = AROUND.map { walkableNear(deps, it) }
                assertEquals(PICKED, tiles)
                // The player's hit from afar and his retaliation, as when a player attacks (the hit alone started no
                // fight, CI 51798265006); he keeps the player as his target while they move.
                player.placeAt(tiles.first())
                boss.queueHit(player, 1, HitType.Magic, 0)
                boss.queueCombatRetaliate(player)
                for (tick in 0 until tiles.size * MOVE_TICKS) {
                    if (tick % MOVE_TICKS == 0) player.placeAt(tiles[tick / MOVE_TICKS])
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                    assertTrue(boss.coords == home) { "tick $tick: he walked to ${boss.coords} from $home (player at ${player.coords})" }
                }
            } finally {
                CombatHooks.listener = previous
            }
            assertTrue(attacks.size >= MIN_ATTACKS) { "he attacked ${attacks.size} times in ${AROUND.size * MOVE_TICKS} ticks" }
            assertTrue(attacks.all { it == home }) { "attacked from ${attacks.toSet()}" }
            assertTrue(boss.type.attackRange >= HesporiReachEditor.REACH) { "his reach ${boss.type.attackRange}" }
        }

    /** The walkable tile of the real map nearest [aim] (within [AIM_SLACK]), off his 3x3. */
    private fun walkableNear(deps: Deps, aim: CoordGrid): CoordGrid {
        val candidates =
            (-AIM_SLACK..AIM_SLACK).flatMap { dx -> (-AIM_SLACK..AIM_SLACK).map { dz -> aim.translate(dx, dz) } }
                .filter { it.x !in SPAWN.x..SPAWN.x + 2 || it.z !in SPAWN.z..SPAWN.z + 2 }
                .filter { deps.collision[it.x, it.z, it.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0 }
        return checkNotNull(candidates.minByOrNull { maxOf(kotlin.math.abs(it.x - aim.x), kotlin.math.abs(it.z - aim.z)) }) {
            "no walkable tile within $AIM_SLACK of $aim"
        }
    }

    /** Counts the npc hits queued on [player]. */
    private class HitsOn(private val player: Player, private val onHit: () -> Unit) : CombatListener {
        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === player && hit.isFromNpc) onHit()
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
    }

    @Test
    fun GameTestState.`the flowers open again at 66 and at 33 percent, once each`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            boss.hitpoints = HESPORI_HP * 2 / 3 + 1
            advance(ticks = 2)
            assertTrue(open(deps).isEmpty()) { "opened above 66%: ${open(deps).size}" }
            boss.hitpoints = HESPORI_HP * 2 / 3
            advance(ticks = 2)
            assertTrue(open(deps).size == 4) { "not open at 66%: ${open(deps).size}" }
            for (flower in open(deps)) killFlower(flower)
            advance(ticks = 2)
            assertTrue(open(deps).isEmpty()) { "opened twice at 66%" }
            boss.hitpoints = HESPORI_HP / 3
            advance(ticks = 2)
            assertTrue(open(deps).size == 4) { "not open at 33%: ${open(deps).size}" }
        }

    /**
     * Wiki "Hespori": "clicking repeatedly on either a new tile or the Hespori"; its strategy: "clicking to move or attack".
     * Attack clicks on him count as walk clicks do (the test above), and the held player stays put and doesn't attack.
     */
    @Test
    fun GameTestState.`attack clicks on him loosen the vines too`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            val hp = boss.hitpoints
            entangle(deps, boss)
            assertTrue(player in deps.moves.heldPlayers()) { "not held" }
            for (click in 1..LOOSEN) {
                player.opNpc2(boss)
                advance(ticks = 1)
                assertMessageSent(LOOSEN_MESSAGE)
                assertTrue(player in deps.moves.heldPlayers()) { "freed after $click attack clicks" }
            }
            player.opNpc2(boss)
            advance(ticks = 1)
            assertFree(deps, player)
            assertTrue(player.coords == STAND) { "moved while held: ${player.coords}" }
            assertTrue(boss.hitpoints == hp) { "attacked while held: hp ${boss.hitpoints} from $hp" }
        }

    @Test
    fun GameTestState.`five clicks loosen the vines and the sixth frees the player without the hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            entangle(deps, boss)
            assertTrue(player.isFrozen() && player in deps.moves.heldPlayers()) { "not held" }
            for (click in 1..LOOSEN) {
                player.moveGameClick(STAND.translate(3, 0))
                advance(ticks = 1)
                assertMessageSent(LOOSEN_MESSAGE)
                assertTrue(player in deps.moves.heldPlayers()) { "freed after $click clicks" }
                assertTrue(player.coords == STAND) { "walked while held: ${player.coords}" }
            }
            player.moveGameClick(STAND.translate(3, 0))
            advance(ticks = 1)
            assertFree(deps, player)
            advance(ticks = ENTANGLE_TICKS + 2)
            assertTrue(player.hitpoints == PLAYER_HP) { "hit after breaking free: hp ${player.hitpoints}" }
        }

    @Test
    fun GameTestState.`held to the end, the vines hit for 40`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            entangle(deps, boss)
            assertMessageSent(ENTANGLE_MESSAGE)
            advance(ticks = ENTANGLE_TICKS + 2)
            assertFree(deps, player)
            assertTrue(player.hitpoints == PLAYER_HP - ENTANGLE_DAMAGE) { "hp ${player.hitpoints}, want ${PLAYER_HP - ENTANGLE_DAMAGE}" }
        }

    @Test
    fun GameTestState.`leaving the cave, logging out, dying or his death frees the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            var boss = enter(deps)
            // Leaving the cave.
            entangle(deps, boss)
            player.teleport(OUTSIDE)
            advance(ticks = 2)
            assertFree(deps, player)
            awaitReset(deps)
            // Logging out (and back in: the login lands outside, safe_logout).
            boss = enter(deps)
            entangle(deps, boss)
            val back = relog()
            advance(ticks = 2)
            assertTrue(deps.moves.heldPlayers().isEmpty()) { "still held after a logout" }
            assertFree(deps, back)
            // Dying.
            boss = enter(deps)
            entangle(deps, boss)
            player.setCurrentLevel(stats.hitpoints, 0)
            advance(ticks = 2)
            assertTrue(player !in deps.moves.heldPlayers()) { "still held after dying" }
            assertTrue(!player.isFrozen() && !player.isStunned()) { "frozen ${player.isFrozen()} stunned ${player.isStunned()} after dying" }
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            // No player death script here: out by hand, so that the arena resets as for a respawn elsewhere.
            player.teleport(OUTSIDE)
            awaitReset(deps)
            // His death.
            boss = enter(deps)
            entangle(deps, boss)
            for (flower in open(deps)) killFlower(flower)
            kill(boss)
            assertFree(deps, player)
        }

    /** Condition 1: kept in a saved varp through a logout, rolled at Clear, nothing to the floor at the kill. */
    @Test
    fun GameTestState.`a kill leaves the patch dead for its hero through a logout, and Clear pays`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val boss = enter(deps)
            val farmingXp = player.statMap.getFineXP(stats.farming)
            for (flower in open(deps)) killFlower(flower)
            val spot = boss.coords
            kill(boss)
            assertTrue(player.collectionLog.kills[HesporiScript.KEY] == 1) { "kill not counted: ${player.collectionLog.kills}" }
            assertTrue(dead(player) == 1) { "not owed after the kill" }
            assertTrue(patch(player) == HesporiScript.PATCH_DEAD) { "patch shows ${patch(player)} after the kill" }
            assertTrue(floorNear(deps, spot).isEmpty()) { "dropped at the kill: ${floorNear(deps, spot)}" }
            val back = relog()
            assertTrue(dead(back) == 1) { "the owed loot didn't survive the logout" }
            assertTrue(patch(back) == HesporiScript.PATCH_DEAD) { "patch shows ${patch(back)} after login" }
            val paid = HesporiClears.paid
            clearPatch()
            assertTrue(HesporiClears.paid == paid + 1) { "Clear paid ${HesporiClears.paid - paid} times" }
            assertTrue(player.inv.objs.filterNotNull().any { objTypes[it].internalName in ANIMA }) { "no anima seed: ${invNames()}" }
            assertTrue(dead(player) == 0 && patch(player) == HesporiScript.PATCH_GROWN) { "still dead after Clear" }
            assertTrue(player.statMap.getFineXP(stats.farming) == farmingXp) { "Farming xp given" }
        }

    /** The boss drop multiplier at Clear: x3 rolls one kill's loot three times (each roll 1 or 2 anima seeds, so 3+). */
    @Test
    fun GameTestState.`the boss drop multiplier rolls Clear's loot that many times`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            kill(boss)
            assertTrue(dead(player) == 1) { "not owed after the kill" }
            player.setBossDropMultiplier(MULTIPLIER)
            clearPatch()
            val seeds = player.inv.objs.filterNotNull().filter { objTypes[it].internalName in ANIMA }.sumOf { it.count }
            assertTrue(seeds >= MULTIPLIER) { "$seeds anima seeds from $MULTIPLIER rolls: ${invNames()}" }
            assertTrue(dead(player) == 0) { "still owed after Clear" }
        }

    @Test
    fun GameTestState.`with a full inventory Clear puts the loot beside the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            kill(boss)
            player.fillInv()
            clearPatch()
            assertTrue(dead(player) == 0) { "still owed" }
            val floor = floorNear(deps, player.coords)
            assertTrue(floor.any { it in ANIMA }) { "no anima seed beside the player: $floor" }
        }

    @Test
    fun GameTestState.`a double click on Clear in one tick pays once`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            val boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            kill(boss)
            val paid = HesporiClears.paid
            clearPatch(clicks = 2)
            clearPatch()
            assertTrue(HesporiClears.paid == paid + 1) { "paid ${HesporiClears.paid - paid} times" }
        }

    /** A second kill before the first Clear (as hero of someone else's fight) is kept, not overwritten: Clear pays both. */
    @Test
    fun GameTestState.`a second kill before Clear is owed too`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            for (fight in 1..2) {
                val boss = enter(deps)
                for (flower in open(deps)) killFlower(flower)
                kill(boss)
                player.teleport(OUTSIDE)
                advance(ticks = RESET_TICKS)
            }
            assertTrue(dead(player) == 2) { "owed ${dead(player)} after two kills" }
            val paid = HesporiClears.paid
            clearPatch()
            assertTrue(HesporiClears.paid == paid + 2) { "paid ${HesporiClears.paid - paid} of 2" }
            assertTrue(dead(player) == 0) { "still owed ${dead(player)}" }
        }

    /**
     * The kill is owed from the start of his death animation (checked right after [dieNow], before the player
     * leaves); the arena's reset waits for the death to be over, so the later checks alone would pass either way
     * (rsmod-backlog#1550).
     */
    @Test
    fun GameTestState.`leaving or logging out during his death animation keeps the kill owed`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, CollectionLogScript::class) { deps ->
            // Leaving.
            var boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            dieNow(boss)
            assertTrue(dead(player) == 1) { "owed ${dead(player)} at the start of his death" }
            player.teleport(OUTSIDE)
            // The reset waits for his death to be over (BossArena DEATH_WAIT_TICKS 30, after the 4-tick inside check).
            advanceUntil({ !boss.isSlotAssigned }, timeoutTicks = DEATH_RESET_TICKS) { "he stayed" }
            assertTrue(dead(player) == 1) { "owed ${dead(player)} after leaving during his death" }
            // Logging out.
            boss = enter(deps)
            for (flower in open(deps)) killFlower(flower)
            dieNow(boss)
            val back = relog()
            advance(ticks = RESET_TICKS)
            assertTrue(dead(back) == 2) { "owed ${dead(back)} after a logout during his death" }
        }

    /** The `entangle` move's values, refused as boot refuses them. */
    @Test
    fun GameTestState.`bad entangle values are refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val effect = BossSpecLoader.load(HesporiScript.KEY).specials.single { it.name == "entangle" }.effects.single()
            check(deps.moves.moveProblems(effect).isEmpty()) { deps.moves.moveProblems(effect) }
            fun changed(vararg change: Pair<String, Any?>): List<String> {
                val params = effect.params.toMutableMap()
                for ((k, v) in change) if (v == null) params.remove(k) else params[k] = v
                return deps.moves.moveProblems(effect.copy(params = params))
            }
            check("entangle's ticks is a number from 1" in changed("ticks" to 0L)) { changed("ticks" to 0L) }
            check("entangle's ticks is a number from 1" in changed("ticks" to null)) { changed("ticks" to null) }
            check("entangle's damage is a number from 0" in changed("damage" to -1L)) { changed("damage" to -1L) }
            check("entangle's loosen is a number from 0" in changed("loosen" to -1L)) { changed("loosen" to -1L) }
            check("entangle's loosen needs its loosen_message" in changed("loosen_message" to null)) { changed("loosen_message" to null) }
        }

    /** The patch's Inspect gives its own text and its Guide opens the Farming guide (a floater, as other patches'). */
    @Test
    fun GameTestState.`the patch answers Inspect and Guide`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            prepare()
            val grown = placeMapLoc(PATCH, findLocTypes { it.internalName == "hespori_plant_fullygrown" }.first())
            player.placeAt(STAND)
            player.opLoc2(grown)
            var heard = false
            repeat(OP_TICKS) {
                advance(ticks = 1)
                heard = heard || runCatching { assertMessageSent(GROWN_INSPECT) }.isSuccess
            }
            assertTrue(heard) { "no '$GROWN_INSPECT'" }
            val before = player.ui.overlays.backing.values.toSet()
            player.opLoc4(grown)
            advanceUntil({ player.ui.overlays.backing.values.any { it !in before } }, timeoutTicks = OP_TICKS) {
                "Guide opened no floater: overlays ${player.ui.overlays.backing.values}"
            }
        }

    /** Condition 2: the same answer as every on_entry boss's, and no second Hespori. */
    @Test
    fun GameTestState.`a second player's Harvest while he is out is refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val first = registerPlayer(STAND.translate(2, 0))
            prepare()
            BossArenas.enter(first, HesporiScript.KEY)
            val grown = placeMapLoc(PATCH, findLocTypes { it.internalName == "hespori_plant_fullygrown" }.first())
            player.placeAt(STAND)
            player.opLoc1(grown)
            var heard = false
            repeat(OP_TICKS) {
                advance(ticks = 1)
                heard = heard || runCatching { assertMessageSent(ALREADY_OUT) }.isSuccess
            }
            assertTrue(heard) { "no '$ALREADY_OUT'" }
            val bosses = deps.npcs.filter { it.type.internalName == HesporiScript.MAIN && it.isSlotAssigned }
            assertTrue(bosses.size == 1) { "Hesporis: ${bosses.size}" }
        }

    @Test
    fun GameTestState.`once nobody is in the cave he and his flowers go`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            assertTrue(open(deps).size == 4) { "no flowers" }
            player.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            assertTrue(!boss.isSlotAssigned) { "he stayed" }
            assertTrue(open(deps).isEmpty() && closed(deps).isEmpty()) { "flowers stayed" }
        }

    /**
     * A watcher in by the cave entrance, who never harvests: while they stay after the fighter left he stays; when they
     * leave too, he goes (the cave entrance checks their leaving as the Harvest checks the fighter's).
     */
    @Test
    fun GameTestState.`the last one out resets him, also a watcher who never harvested`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val watcher = registerPlayer(OUTSIDE)
            allocZoneCollision(ENTRANCE)
            val entrance = placeMapLoc(ENTRANCE, findLocTypes { it.internalName == "kebos_farming_guild_hespori_entrance" }.first())
            watcher.opLoc1(entrance)
            advanceUntil({ watcher.coords == HesporiScript.CAVE_IN }, timeoutTicks = WAIT_TICKS) { "the watcher never got in: ${watcher.coords}" }
            player.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            assertTrue(boss.isSlotAssigned && boss.hitpoints > 0) { "he went with the watcher still inside" }
            watcher.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            assertTrue(!boss.isSlotAssigned) { "he stayed after the last one, the watcher, left" }
        }

    /** `shielded_by` refused beside another rule for hits on him, and naming himself. */
    @Test
    fun GameTestState.`shielded_by is refused beside hurt_by, forms or a quest boss`() = runGameTest {
        val spec = BossSpecLoader.load(HesporiScript.KEY)
        check(BossAttackRules.problems(spec).none { "shielded_by" in it }) { BossAttackRules.problems(spec) }
        val hurtBy = BossAttackRules.problems(spec.copy(npc = spec.npc.copy(hurtBy = listOf("magic"))))
        check(hurtBy.any { "shielded_by can't go with hurt_by" in it }) { "$hurtBy" }
        val quest = BossAttackRules.problems(spec.copy(questBoss = true))
        check(quest.any { "shielded_by can't go with a quest_boss" in it }) { "$quest" }
        val self = BossAttackRules.problems(spec.copy(npc = spec.npc.copy(shieldedBy = listOf(HesporiScript.MAIN))))
        check(self.any { "shielded_by names the boss himself" in it }) { "$self" }
    }

    /* Helpers */

    private fun GameTestScope.prepare() {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        allocZoneCollision(OUTSIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
    }

    /** In by the arena (on_entry); he doesn't attack, so only the vines hurt the player. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        prepare()
        player.placeAt(STAND)
        BossArenas.enter(player, HesporiScript.KEY)
        player.placeAt(STAND)
        val boss = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == HesporiScript.MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
            "no Hespori spawned"
        }
        boss.infoProtocol = ObservedNpcInfo
        boss.actionDelay = Int.MAX_VALUE
        for (flower in open(deps)) flower.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun GameTestScope.entangle(deps: Deps, boss: Npc) {
        val spec = BossSpecLoader.load(HesporiScript.KEY)
        val effect = spec.specials.single { it.name == "entangle" }.effects.single()
        deps.moves.startMove(spec, boss, player, effect)
    }

    private fun GameTestScope.assertFree(deps: Deps, who: Player) {
        assertTrue(who !in deps.moves.heldPlayers()) { "still held" }
        assertTrue(!who.isFrozen() && !who.isStunned()) { "frozen ${who.isFrozen()} stunned ${who.isStunned()}" }
        assertTrue(who.actionDelay <= who.currentMapClock + 1) { "action delay ${who.actionDelay} at ${who.currentMapClock}" }
    }

    private fun GameTestScope.open(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName == "hespori_healer_active" && it.isSlotAssigned && it.hitpoints > 0 }

    private fun GameTestScope.closed(deps: Deps): List<Npc> =
        deps.npcs.filter { it.type.internalName == "hespori_healer_inactive" && it.isSlotAssigned }

    /**
     * The arena's reset once nobody is inside (its leave check runs every 4 ticks, BossArena CHECK_TICKS), so the next
     * [enter] spawns him anew: entering an emptied arena while the last one still stands resets him away.
     */
    private fun GameTestScope.awaitReset(deps: Deps) {
        advanceUntil({ deps.npcs.none { it.type.internalName == HesporiScript.MAIN && it.isSlotAssigned } }, timeoutTicks = WAIT_TICKS) {
            "the arena never reset after the player left"
        }
    }

    /** [STAY_TICKS] ticks, the player kept alive: he on [home], every flower, open or closed, on one of [spots]. */
    private fun GameTestScope.stayPut(deps: Deps, boss: Npc, home: CoordGrid, spots: Set<CoordGrid>) {
        repeat(STAY_TICKS) { tick ->
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = 1)
            assertTrue(boss.coords == home) { "tick $tick: he moved to ${boss.coords} from $home" }
            for (flower in open(deps) + closed(deps)) {
                assertTrue(flower.coords in spots) { "tick $tick: ${flower.type.internalName} at ${flower.coords}, spots $spots" }
            }
        }
    }

    /** A miss (0) is enough: any hit kills a flower. */
    private fun GameTestScope.killFlower(flower: Npc) {
        flower.queueHit(player, 1, HitType.Melee, 0)
        advanceUntil({ !flower.isSlotAssigned || flower.hitpoints <= 0 }, timeoutTicks = WAIT_TICKS) { "flower at ${flower.coords} lived" }
        advance(ticks = 2)
    }

    private fun GameTestScope.hit(boss: Npc, damage: Int) {
        boss.queueHit(player, 1, HitType.Magic, damage)
        advance(ticks = 2)
    }

    private fun GameTestScope.kill(boss: Npc) {
        boss.heroPoints(player, HESPORI_HP)
        boss.queueHit(player, 1, HitType.Magic, boss.hitpoints)
        var ticks = 0
        while (boss.isSlotAssigned && ticks++ < WAIT_TICKS) {
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = 1)
        }
        check(!boss.isSlotAssigned) { "he never died: hp ${boss.hitpoints}" }
        advance(ticks = 1)
    }

    /** The killing hit lands and his death queue starts (his death animation), and no more. */
    private fun GameTestScope.dieNow(boss: Npc) {
        boss.heroPoints(player, HESPORI_HP)
        boss.queueHit(player, 1, HitType.Magic, boss.hitpoints)
        advanceUntil({ boss.hitpoints <= 0 }, timeoutTicks = WAIT_TICKS) { "the killing hit never landed: hp ${boss.hitpoints}" }
        advance(ticks = 1)
        check(boss.isSlotAssigned) { "his death animation already ended" }
    }

    private fun GameTestScope.clearPatch(clicks: Int = 1) {
        allocZoneCollision(PATCH)
        val dead = placeMapLoc(PATCH, findLocTypes { it.internalName == "hespori_plant_dead" }.first())
        player.teleport(STAND)
        repeat(clicks) { player.opLoc1(dead) }
        advance(ticks = OP_TICKS)
    }

    private fun dead(who: Player): Int = who.vars[HesporiVarps.dead]

    private fun patch(who: Player): Int = who.vars[HesporiVarbits.patch]

    private fun GameTestScope.invNames(): List<String?> = player.inv.objs.filterNotNull().map { objTypes[it].internalName }

    private fun GameTestScope.floorNear(deps: Deps, at: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -3..5) for (dz in -3..5) for (obj in deps.objRepo.findAll(at.translate(dx, dz))) objTypes[obj].internalName?.let(names::add)
        return names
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
        /** specs/hespori.toml: his spawn (the patch's south-west tile); the player south of him, inside the cave. */
        val SPAWN = CoordGrid(1246, 10086)
        val PATCH = CoordGrid(1246, 10086)
        const val GROWN_INSPECT = "This is a Hespori patch. The soil has not been treated. The patch is fully grown."
        val STAND = CoordGrid(1247, 10081)
        /** specs/hespori.toml exit land: outside the cave. */
        val OUTSIDE = CoordGrid(1231, 3727)
        /** The guild's cave entrance (the cache's map), just north of [OUTSIDE]. */
        val ENTRANCE = CoordGrid(1231, 3728)
        const val HESPORI_HP = 300
        const val PLAYER_HP = 99
        const val HIT = 20
        const val LOOSEN = 5
        const val ENTANGLE_TICKS = 10
        const val ENTANGLE_DAMAGE = 40
        const val LOOSEN_MESSAGE = "You feel the vines loosen slightly as you try to move."
        const val ENTANGLE_MESSAGE = "<col=ef1020>Hespori entangles you in some vines!</col>"
        const val ALREADY_OUT = "Hespori is already out."
        val ANIMA = setOf("attas_seed", "iasor_seed", "kronos_seed")
        const val MULTIPLIER = 3
        const val CLOCK_WARMUP = 10
        const val WAIT_TICKS = 20
        /** Long enough for a wandering npc to walk off: most step within a few dozen idle ticks. */
        const val STAY_TICKS = 100
        /**
         * Where the player stands in turn, about 6 to 7 tiles from his 3x3 (1246-1248, 10086-10088), inside his attacks'
         * range of 10: east, west, north, south. Each is only an aim: [walkableNear] takes the nearest walkable tile of
         * the real map (the first picks were rock).
         */
        val AROUND = listOf(CoordGrid(1255, 10087), CoordGrid(1239, 10087), CoordGrid(1247, 10094), CoordGrid(1247, 10080))
        /** The tiles [walkableNear] must pick for [AROUND] (a scan of the cache's map: no loc, no blocked floor). */
        val PICKED = listOf(CoordGrid(1254, 10086), CoordGrid(1240, 10087), CoordGrid(1247, 10094), CoordGrid(1247, 10080))
        /** How far from an aim of [AROUND] a walkable tile may be. */
        const val AIM_SLACK = 2
        const val MOVE_TICKS = 12
        /** His attacks come every 6 ticks: 48 ticks hold 8, a few go to the turn and to the first hit. */
        const val MIN_ATTACKS = 4
        const val OP_TICKS = 6
        /** The arena's inside check (4 ticks) and the reset, with room. */
        const val RESET_TICKS = 8
        /** The reset of a dying boss: the inside check, then at most BossArena DEATH_WAIT_TICKS (30) for his death. */
        const val DEATH_RESET_TICKS = 35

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
                BossMovesScript::class,
                HesporiScript::class,
            )
    }
}
