package org.rsmod.content.quests.playthrough

import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.npc.lastAttackingPlayerUid
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.spotanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.registry.zone.ZoneUpdateTransformer
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.map.zone.ZoneKey
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
import org.rsmod.routefinder.StepValidator
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.NpcList
import jakarta.inject.Inject
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.api.route.StepFactory
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.framework.blocks.QuestHazards
import org.rsmod.content.quests.framework.blocks.QuestTicks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's grand ship (185 to the end of 190), on the real map with every live script: Galvek's fireballs
 * (the spec's `[quest] hazards`: 115 on the tile, 57 beside it, nothing two tiles off, prayer no help, none thrown in a
 * delay and none landing on a player in one, stopping when the stage or the place no longer holds, clean after a relog),
 * the fights (`[quest] rounds`: Part III's four, then the first wave one at a time; any order, two in one tick, a
 * despawn is no kill, a relog or a death starts the fight again), and two players on one deck, neither touching the
 * other's dragons or fireballs.
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2GrandShipTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
        StrictProblems.uninstall()
        // The test's own hold on its finished world (its npc and player lists): nothing keeps it after the case.
        DeckWorld.live = null
    }

    /**
     * At 191 on the deck (put there by hand): each fireball falls on the tile the
     * player stood on as it was thrown and lands [LAND_TICKS] later: 115 on it (prayer on), 57 a tile off, nothing two
     * tiles off; one falling as the player is held lands on nothing, and none is thrown while held; past the stage, or
     * off the deck, none falls and one falling lands on nothing; a relog starts clean.
     */
    @Test
    fun GameTestState.`dragon slayer ii galvek's fireballs on the grand ship`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        // The spec's tile_spotanim and land_spotanim.
        val tileSpot = cacheTypes.spotanims.values.first { it.internalName == TILE_SPOTANIM }.id
        val landSpot = cacheTypes.spotanims.values.first { it.internalName == LAND_SPOTANIM }.id
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                // 191, the wave under way: at 190 the login on the deck (the strict relog) starts it and writes 191.
                onDeck(Ds2Battle.WAVE_ONE_FIGHTING)
                server("115 on its tile, prayer on") { player ->
                    val scope = checkNotNull(world)
                    VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
                    val hits = fireballHits(scope, player) { at -> check(at == player.coords) { "thrown at $at, the player on ${player.coords}" } }
                    check(hits == listOf(ON_TILE)) { "on the tile: $hits" }
                    VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 0)
                }
                server("tick by tick: the mark shows on ticks 1-3 and nothing lands, then 115 and the blast on tick 4") { player ->
                    val scope = checkNotNull(world)
                    val zones = zoneUpdates()
                    val at = waitThrown(scope, player)
                    val marks = ArrayList<Boolean>()
                    val blasts = ArrayList<Boolean>()
                    // The test's WorldRepository keeps its own ZoneUpdateMap, which no post-tick clears: cleared by hand
                    // before the four ticks and after each tick's reads, so each tick sees only what it drew.
                    zones.clear()
                    // A quest tick added now runs after the hazard's own in each cycle: it sees what that one drew.
                    checkNotNull(QuestTicks.live).add {
                        marks += shown(zones, tileSpot, at)
                        blasts += shown(zones, landSpot, at)
                        zones.clear()
                        marks.size < LAND_TICKS
                    }
                    val hits = ArrayList<List<Int>>()
                    val heard = ArrayList<Int>()
                    listen({ target, hit -> if (target === player && hit.type == HitType.Typeless && !hit.isFromNpc && !hit.isFromPlayer) heard += hit.damage }) {
                        repeat(LAND_TICKS) {
                            hold(scope, player)
                            hits += heard.toList()
                            heard.clear()
                        }
                    }
                    val expectMarks = List(LAND_TICKS) { it < LAND_TICKS - 1 }
                    check(marks == expectMarks) { "the mark at $at by tick: $marks, wanted $expectMarks" }
                    check(blasts == expectMarks.map { !it }) { "the blast at $at by tick: $blasts" }
                    check(hits == List(LAND_TICKS - 1) { emptyList<Int>() } + listOf(listOf(ON_TILE))) { "hits by tick: $hits" }
                }
                server("57 a tile off") { player ->
                    val scope = checkNotNull(world)
                    val hits = fireballHits(scope, player) { at -> walk(scope, player, at.translate(1, 0)) }
                    check(hits == listOf(BESIDE)) { "a tile off: $hits" }
                }
                server("nothing two tiles off") { player ->
                    val scope = checkNotNull(world)
                    val hits = fireballHits(scope, player) { at -> walk(scope, player, at.translate(-2, 0)) }
                    check(hits.isEmpty()) { "two tiles off: $hits" }
                }
                server("one falling as the player is held lands on nothing; none is thrown while held") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    val hits = fireballHits(scope, player) { _ ->
                        val before = hazards.thrown
                        player.delay(EVERY_TICKS * 2)
                        repeat(EVERY_TICKS * 2 - 1) { hold(scope, player) }
                        check(hazards.thrown == before) { "thrown ${hazards.thrown - before} while held" }
                    }
                    check(hits.isEmpty()) { "held: $hits" }
                }
                server("one falling as a chat opens lands on nothing; none is thrown during the chat") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    val hits = fireballHits(scope, player) { _ ->
                        val before = hazards.thrown
                        with(scope) { player.withProtectedAccess { mesbox("A chat on the deck.") } }
                        check(player.isAccessProtected) { "the chat didn't hold the player" }
                        repeat(EVERY_TICKS * 2) { hold(scope, player) }
                        check(hazards.thrown == before) { "thrown ${hazards.thrown - before} during the chat" }
                        with(scope) { player.clearPendingAction() }
                    }
                    check(hits.isEmpty()) { "in a chat: $hits" }
                    check(!player.isAccessProtected) { "the chat never closed" }
                }
                server("past the stage, one falling lands on nothing and none falls after") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    val hits = fireballHits(scope, player) { _ -> player.setQuestState(DRAGON_SLAYER_II, Ds2Battle.ARRIVAL_SCENE) }
                    check(hits.isEmpty()) { "past the stage: $hits" }
                    val before = hazards.thrown
                    repeat(EVERY_TICKS * 2) { hold(scope, player) }
                    check(hazards.thrown == before && hazards.fallingAt(player).isEmpty()) { "still thrown past the stage" }
                    player.setQuestState(DRAGON_SLAYER_II, Ds2Battle.WAVE_ONE_FIGHTING)
                }
                server("off the deck none falls") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    with(scope) { player.teleport(OFF_DECK) }
                    val before = hazards.thrown
                    repeat(EVERY_TICKS * 2) { hold(scope, player) }
                    check(hazards.thrown == before) { "thrown off the deck" }
                    with(scope) { player.teleport(LANDING) }
                }
                server("a fireball falling as the player logs out") { player ->
                    val scope = checkNotNull(world)
                    waitThrown(scope, player)
                }
                relog()
                server("a relog starts clean: nothing of before falling, then thrown again") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    val falling = hazards.fallingAt(player)
                    check(falling.all { it == player.coords }) { "falling after the relog away from the player: $falling" }
                    check(Ds2Battle.onGrandShip(player.coords)) { "logged in at ${player.coords}" }
                    waitThrown(scope, player)
                }
                // A death: none falls on the respawned player; Torfinn back to the deck, they come again.
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, Ds2VoyagePlaythroughTest.FATAL) }
                idle(Ds2VoyagePlaythroughTest.DEATH_TICKS)
                server("after a death none falls") { player -> noneFor(checkNotNull(world), player, "after a death") }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                server("back on the deck after a death, thrown again") { player -> waitThrown(checkNotNull(world), player) }
                // Sir Tiffy's Escape: the same.
                worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                npcOp(
                    Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES),
                    at = Ds2Battle.GRAND_SHIP_LEADER,
                )
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                server("after an escape none falls") { player -> noneFor(checkNotNull(world), player, "after an escape") }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                server("back on the deck after an escape, thrown again") { player -> waitThrown(checkNotNull(world), player) }
            }
        ) {
            world = this
        }
    }

    /**
     * The fights: Torfinn at 185 brings Part III's four, the player's own, each once; killed in any order and two in one
     * tick, the last moves the stage to 190 and sends the black dragon; a despawn is no kill. Each of the first wave
     * comes when the one before dies, one at a time, the last moving the stage to 195. A relog halfway, a death and a
     * teleport off the deck each end the fight under way (no progress, no kill kept, no job left); back on the deck
     * (Torfinn, a login) the part starts again with fresh dragons.
     */
    @Test
    fun GameTestState.`dragon slayer ii the grand ship's fights and their checkpoints`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                onDeck(Ds2Voyage.GRAND_SHIP, byTorfinn = true)
                server("Part III's four, the player's own") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    check(names(own(player)) == FOUR) { "on the deck: ${names(own(player))}" }
                    // Torfinn again, a double start: none twice.
                    battle().startFight(player)
                    hold(scope, player)
                    check(own(player).size == FOUR.size) { "after a second start: ${names(own(player))}" }
                }
                server("a despawn is no kill; two killed in one tick and a third: still 185") { player ->
                    val scope = checkNotNull(world)
                    val four = own(player)
                    // The blue ones first (any order), the two in one tick.
                    kill(scope, player, four.filter { it.type.internalName == BLUE })
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP) { "stage ${player.questState(DRAGON_SLAYER_II)} after two" }
                    kill(scope, player, four.filter { it.type.internalName == GREEN }.take(1))
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP) { "stage ${player.questState(DRAGON_SLAYER_II)} after three" }
                    // The last one taken away, not killed: the fight doesn't move on.
                    val last = own(player).single()
                    scope.npcRepo.del(last, Int.MAX_VALUE)
                    repeat(KILL_TICKS) { hold(scope, player) }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP) { "stage ${player.questState(DRAGON_SLAYER_II)} after a despawn" }
                    check(battle().grandShipDragons().none { it.type.internalName == BLACK }) { "the wave came after a despawn" }
                }
                relog()
                server("a relog halfway: the four again, the kills forgotten") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    check(Ds2Battle.onGrandShip(player.coords)) { "logged in at ${player.coords}" }
                    check(names(own(player)) == FOUR) { "after the relog: ${names(own(player))}" }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                }
                server("all four (green first this time, the last two in one tick): 190, then 191 once, the black dragon alone") { player ->
                    val scope = checkNotNull(world)
                    val four = own(player).sortedBy { if (it.type.internalName == GREEN) 0 else 1 }
                    kill(scope, player, four.take(2))
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Voyage.GRAND_SHIP) { "stage after two" }
                    kill(scope, player, four.drop(2))
                    hold(scope, player)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)} after four" }
                    check(names(own(player)) == listOf(BLACK)) { "the first wave: ${names(own(player))}" }
                    kill(scope, player, own(player))
                    hold(scope, player)
                    check(names(own(player)) == listOf(STEEL)) { "after the black: ${names(own(player))}" }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                }
                server("a death halfway through the wave: its dragons gone") { player ->
                    val scope = checkNotNull(world)
                    player.queueHit(1, HitType.Typeless, Ds2VoyagePlaythroughTest.FATAL)
                    repeat(Ds2VoyagePlaythroughTest.DEATH_TICKS) { scope.advance() }
                    check(!Ds2Battle.onGrandShip(player.coords)) { "respawned at ${player.coords}" }
                    check(own(player).isEmpty()) { "left on the deck: ${names(own(player))}" }
                }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                server("Torfinn back: the wave from its start; the black dragon killed") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                    check(names(own(player)) == listOf(BLACK)) { "the wave's start: ${names(own(player))}" }
                    kill(scope, player, own(player))
                    hold(scope, player)
                    check(names(own(player)) == listOf(STEEL)) { "after the black: ${names(own(player))}" }
                }
                relog()
                server("a relog mid-wave: no progress, the black dragon's kill forgotten, the wave from its start") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)} after the relog" }
                    check(names(own(player)) == listOf(BLACK)) { "after the relog: ${names(own(player))}" }
                }
                server("a teleport off the deck mid-wave ends the fight: its dragons gone, no tick job left") { player ->
                    val scope = checkNotNull(world)
                    val ticks = checkNotNull(QuestTicks.live)
                    check(battle().watched(player)) { "the fight isn't watched" }
                    val before = ticks.size
                    with(scope) { player.teleport(OFF_DECK) }
                    hold(scope, player)
                    hold(scope, player)
                    check(own(player).isEmpty()) { "left on the deck after a teleport: ${names(own(player))}" }
                    check(!battle().watched(player)) { "still watched off the deck" }
                    check(ticks.size == before - FIGHT_JOBS) { "quest ticks after the teleport: ${ticks.size}, before: $before" }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)} after the teleport" }
                }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                server("Torfinn back after the teleport: the wave from its start, fresh") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    check(names(own(player)) == listOf(BLACK)) { "after the teleport and Torfinn: ${names(own(player))}" }
                    check(own(player).all { it.hitpoints == it.baseHitpointsLvl }) { "not fresh: ${own(player).map { it.hitpoints }}" }
                }
                server("one at a time to 195, the second wave's first sent, the fireballs going on") { player ->
                    val scope = checkNotNull(world)
                    for (next in listOf(BLACK, STEEL, BRUTAL_RED)) {
                        check(names(own(player)) == listOf(next)) { "wanted $next alone: ${names(own(player))}" }
                        kill(scope, player, own(player))
                        hold(scope, player)
                    }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_TWO) { "stage ${player.questState(DRAGON_SLAYER_II)} after the first wave" }
                    check(names(own(player)) == listOf(MITHRIL)) { "the second wave: ${names(own(player))}" }
                    check(battle().watched(player)) { "the second wave's fight isn't watched" }
                    waitThrown(scope, player)
                }
                server("a death in the second wave: back by Torfinn, the second wave from its start") { player ->
                    val scope = checkNotNull(world)
                    kill(scope, player, own(player))
                    hold(scope, player)
                    check(names(own(player)) == listOf(ADAMANT)) { "after the mithril: ${names(own(player))}" }
                    player.queueHit(1, HitType.Typeless, Ds2VoyagePlaythroughTest.FATAL)
                    repeat(Ds2VoyagePlaythroughTest.DEATH_TICKS) { scope.advance() }
                    check(own(player).isEmpty()) { "left on the deck: ${names(own(player))}" }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_TWO) { "stage ${player.questState(DRAGON_SLAYER_II)} after the death" }
                }
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                server("one at a time to 200; a fireball in flight at the last kill lands on nothing, and none after") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    for (next in listOf(MITHRIL, ADAMANT)) {
                        check(names(own(player)) == listOf(next)) { "wanted $next alone: ${names(own(player))}" }
                        kill(scope, player, own(player))
                        hold(scope, player)
                    }
                    check(names(own(player)) == listOf(RUNE)) { "wanted $RUNE alone: ${names(own(player))}" }
                    val hazards = hazards()
                    val heard = ArrayList<Int>()
                    listen({ target, hit -> if (target === player && hit.type == HitType.Typeless && !hit.isFromNpc && !hit.isFromPlayer) heard += hit.damage }) {
                        waitThrown(scope, player)
                        // The last kill, the fireball just thrown: the stage moves on while it is still falling.
                        for (npc in own(player)) {
                            npc.heroPoints(player, KILL_DAMAGE)
                            npc.queueDeath()
                        }
                        var t = 0
                        while (player.questState(DRAGON_SLAYER_II) != Ds2Battle.ARRIVAL_SCENE && t++ < LAND_TICKS - 1) hold(scope, player)
                        check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.ARRIVAL_SCENE) { "stage ${player.questState(DRAGON_SLAYER_II)} ${LAND_TICKS - 1} ticks after the last kill" }
                        check(hazards.fallingAt(player).isNotEmpty()) { "the fireball landed before the stage moved on" }
                        noneFor(scope, player, "after the last kill")
                    }
                    check(heard.isEmpty()) { "hit after the last kill: $heard" }
                    check(own(player).isEmpty()) { "left after the wave: ${names(own(player))}" }
                    check(!battle().watched(player)) { "the fight still watched after the battle" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * From [DIAGONAL_SPOT] the player shoots the black dragon ([RANGED_KIT], worn from the trip on; real Attack clicks)
     * until he dies of those hits, and the next dragon, the steel one, comes. Nothing is held: the player lives on their
     * own health and food.
     */
    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`dragon slayer ii the black dragon shot from the diagonal spot dies and the steel dragon comes`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                onDeck(Ds2Battle.WAVE_ONE, byTorfinn = true, kit = RANGED_KIT)
                server("$BLACK shot from ${DIAGONAL_SPOT.x},${DIAGONAL_SPOT.z} until he dies, then $STEEL comes") { player ->
                    val scope = checkNotNull(world)
                    scope.advance()
                    val dragon = own(player).singleOrNull() ?: error("wanted $BLACK alone: ${names(own(player))}")
                    check(dragon.type.internalName == BLACK) { "wanted $BLACK: ${dragon.type.internalName}" }
                    with(scope) {
                        player.teleport(DIAGONAL_SPOT)
                        // 99 hitpoints as the other quest tests' players (the kit's 70 left too thin a margin); food and
                        // gear as they are, so it stays a real fight.
                        player.setBaseLevel(stats.hitpoints, SHOOTER_BASE_HP)
                        player.setCurrentLevel(stats.hitpoints, SHOOTER_BASE_HP)
                    }
                    scope.advance()
                    // Nothing held: the player's own health, food and the kit's shield against his fire. Galvek's fireballs
                    // (115 on the tile, 57 a tile off) are stepped off as a player does (Wiki: "move away from the area"):
                    // a click two tiles along the deck's edge, between this spot and the one west of it.
                    val spots = listOf(DIAGONAL_SPOT, DIAGONAL_SPOT.translate(-FIREBALL_STEP, 0))
                    val react: (Npc) -> Boolean = react@{ _ ->
                        val falling = hazards().fallingAt(player)
                        if (falling.none { it.chebyshevDistance(player.coords) <= 1 }) return@react false
                        val to = spots.firstOrNull { s -> falling.all { it.chebyshevDistance(s) > 1 } } ?: return@react false
                        if (player.coords != to) with(scope) { player.moveGameClick(to) }
                        true
                    }
                    val fight = RealFight(scope, food = RANGED_KIT.gear.food, react = react)
                    // harmless: from this spot he may have nothing that reaches the player (the reach test says).
                    fight.fight(dragon, maxTicks = SHOOT_TICKS, harmless = true)
                    check(!dragon.isSlotAssigned || dragon.hitpoints <= 0) { "$BLACK alive with ${dragon.hitpoints}: ${fight.result}" }
                    println("DS2-REACH ranged kill: $BLACK died of the player's hits from ${DIAGONAL_SPOT.x},${DIAGONAL_SPOT.z}: ${fight.result}")
                    var t = 0
                    fun next() = battle().grandShipDragons().filter { it.isSlotAssigned && it.hitpoints > 0 }
                    while (next().none { it.type.internalName == STEEL } && t++ < NEXT_TICKS) scope.advance()
                    check(next().any { it.type.internalName == STEEL }) { "no $STEEL $NEXT_TICKS ticks after $BLACK died: ${names(next())}" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Wiki "Dragon Slayer II" (:584): "the black dragon is the only dragon that will approach you due to not having
     * long-range dragonfire". Each of the waves' dragons in turn, the player [RANGE_AT] tiles off: the black one walks up
     * beside them; the others stay where they are and attack from there (their boss specs and npc_hybrid.tsv rows).
     */
    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`dragon slayer ii only the black dragon walks up, the others attack from range`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                // The six fought, 200: the relog after it lands on the deck's checkpoint (battle_checkpoint, 180-201).
                expectLoginRelocation(Ds2Battle.SQUARES_X, Ds2Battle.SQUARES_Z, Ds2Battle.GRAND_SHIP_DECK, "from 185 the grand ship's deck is the battle's checkpoint (Ds2Battle)")
                onDeck(Ds2Battle.WAVE_ONE, byTorfinn = true)
                server("$BLACK, the player diagonal from him: he comes beside them, or the step ahead is not free") { player ->
                    val scope = checkNotNull(world)
                    hold(scope, player)
                    val dragon = own(player).singleOrNull() ?: error("wanted $BLACK alone: ${names(own(player))}")
                    with(scope) { player.teleport(DIAGONAL_SPOT) }
                    val ticks = ArrayList<String>()
                    var nearest = Int.MAX_VALUE
                    repeat(RANGE_TICKS) {
                        hold(scope, player)
                        nearest = minOf(nearest, footprintDistance(dragon, player.coords))
                        val target = (dragon.interaction as? InteractionPlayer)?.target
                        val reach = dragon.spawnCoords.chebyshevDistance(player.coords)
                        ticks +=
                            "${dragon.coords.x},${dragon.coords.z} mode ${dragon.mode?.javaClass?.simpleName} " +
                                "target ${if (target === player) "player" else target?.let { "other" } ?: "none"} spawn-player $reach/$MAX_RANGE"
                    }
                    val spawn = "${dragon.spawnCoords.x},${dragon.spawnCoords.z}"
                    // One line either way, so a pass says what happened.
                    if (nearest == 1) println("DS2-REACH diagonal: $BLACK came beside the player; spawn $spawn; by tick $ticks")
                    if (nearest != 1) {
                        val steps = stepsAhead(map, dragon, player.coords).map { it.text }
                        // The engine's own answer (StepFactory on the live map, his own strategy, his footprint lifted as
                        // NpcMovementProcessor lifts it): no step is the game's own walking, a safe spot (Wiki :585: the
                        // boat has one). A step he doesn't take is a fault in his walking.
                        val engine = engineStep(dragon, player.coords)
                        println("DS2-REACH diagonal: $BLACK stopped at ${dragon.coords.x},${dragon.coords.z}, size ${dragon.size}, spawn $spawn, " +
                            "player ${player.coords.x},${player.coords.z}, moveRestrict ${dragon.moveRestrict}, engine ${engine.text}, " +
                            "static steps $steps; ${rowAhead(dragon, player.coords)}; by tick $ticks")
                        check(engine.step == null) {
                            "$BLACK stopped though the engine gives him a step: ${engine.text}, moveRestrict ${dragon.moveRestrict}, " +
                                "player ${player.coords.x},${player.coords.z}, static steps $steps, by tick $ticks"
                        }
                    }
                }
                // No auto-retaliate: a ranged hit would walk the player up to the dragon (the distance then is theirs, not his).
                setVarp("option_nodef", 1)
                // One step for the six: a relog between them is a leave, and the wave starts again at its first (Wiki
                // checkpoints; the runner's relog after a step would make it so).
                server("each in turn: the black dragon walks up beside the player, the others keep off and attack from range") { player ->
                    val scope = checkNotNull(world)
                    for (name in listOf(BLACK, STEEL, BRUTAL_RED, MITHRIL, ADAMANT, RUNE)) {
                        hold(scope, player)
                        // The one before goes and this one comes some ticks after its kill (as the diagonal case waits).
                        var waited = 0
                        while (own(player).map { it.type.internalName } != listOf(name) && waited++ < NEXT_TICKS) hold(scope, player)
                        val dragon = own(player).singleOrNull() ?: error("wanted $name alone: ${names(own(player))}")
                        check(dragon.type.internalName == name) { "wanted $name $NEXT_TICKS ticks after the kill before: ${dragon.type.internalName}" }
                        with(scope) { player.teleport(RANGE_SPOT) }
                        val start = dragon.coords
                        var nearest = Int.MAX_VALUE
                        val track = ArrayList<CoordGrid>()
                        var hits = 0
                        listen({ target, hit -> if (target === player && hit.isFromNpc) hits++ }) {
                            repeat(RANGE_TICKS) {
                                // The keeping-off five: the player stays on their spot (a hit can't move them off it).
                                if (name != BLACK && player.coords != RANGE_SPOT) with(scope) { player.teleport(RANGE_SPOT) }
                                hold(scope, player)
                                nearest = minOf(nearest, footprintDistance(dragon, player.coords))
                                if (track.lastOrNull() != dragon.coords) track += dragon.coords
                            }
                        }
                        if (name == BLACK) {
                            check(nearest == 1) {
                                "$name never came beside the player at ${player.coords}: nearest $nearest, its tiles $track; " +
                                    "engine ${engineStep(dragon, player.coords).text}; ${rowAhead(dragon, player.coords)}"
                            }
                        } else {
                            // He never leaves his tile, any tick (not only the last).
                            check(track == listOf(start)) { "$name walked from $start: $track" }
                            check(nearest >= RANGE_AT) { "$name came to $nearest" }
                        }
                        check(hits > 0) { "$name never attacked in $RANGE_TICKS ticks" }
                        kill(scope, player, listOf(dragon))
                        hold(scope, player)
                    }
                }
                server("all six fought: the battle is over") { player ->
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.ARRIVAL_SCENE) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * The rune dragon's electric bolts (his lasting_pool, hurting only the player he threw them at) end as the stage
     * moves on, he still alive: those formed are gone the next tick, and one cast just before never forms. Before,
     * they lasted their 5 ticks.
     */
    @Test
    fun GameTestState.`dragon slayer ii the rune dragon's bolts end when the stage moves on`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS, BossMovesScript::class) {
                combat = true
                onDeck(Ds2Battle.WAVE_TWO, byTorfinn = true)
                // No auto-retaliate: the player stays on the tile the bolts are thrown round.
                setVarp("option_nodef", 1)
                // One step: a relog between the kills is a leave, and the wave starts again at its first.
                server("the rune dragon's bolts on the player, then the stage moved on: they are gone") { player ->
                    val scope = checkNotNull(world)
                    val moves = checkNotNull(DeckWorld.live).moves
                    for (name in listOf(MITHRIL, ADAMANT)) kill(scope, player, listOf(next(scope, player, name)))
                    val rune = next(scope, player, RUNE)
                    val spec = BossSpecLoader.load(RUNE)
                    val bolts = spec.specials.flatMap { it.effects }.single { it.effect == "lasting_pool" }
                    moves.startMove(spec, rune, player, bolts)
                    var t = 0
                    while (player.coords !in moves.poolTiles(rune) && t++ < BOLT_TICKS) hold(scope, player)
                    check(player.coords in moves.poolTiles(rune)) { "no bolts under the player at ${player.coords}: ${moves.poolTiles(rune)}" }
                    // A second cast, not yet formed (its 2 ticks), as the stage moves on: it never forms.
                    moves.startMove(spec, rune, player, bolts)
                    player.setQuestState(DRAGON_SLAYER_II, Ds2Battle.ARRIVAL_SCENE)
                    // Two ticks: the formed ones gone, the pending one not formed. A cast of his own after the change (he
                    // still fights) is a new one and forms no sooner than the third.
                    repeat(BOLT_FORM_TICKS) {
                        hold(scope, player)
                        check(moves.poolTiles(rune).isEmpty()) { "bolts ${it + 1} ticks after the stage moved on: ${moves.poolTiles(rune)}" }
                    }
                    check(rune.isSlotAssigned && rune.hitpoints > 0) { "the test wants $RUNE alive: he died" }
                    // The test's own: the wave's stage back, and its fight ended (its dragon goes).
                    player.setQuestState(DRAGON_SLAYER_II, Ds2Battle.WAVE_TWO)
                    battle().endFight(player)
                    hold(scope, player)
                }
            }
        ) {
            world = this
        }
    }

    /** [player]'s next dragon, [name], alone (it comes some ticks after the kill before). */
    private fun next(scope: GameTestScope, player: Player, name: String): Npc {
        var waited = 0
        while (own(player).map { it.type.internalName } != listOf(name) && waited++ < NEXT_TICKS) hold(scope, player)
        val dragon = own(player).singleOrNull() ?: error("wanted $name alone: ${names(own(player))}")
        check(dragon.type.internalName == name) { "wanted $name $NEXT_TICKS ticks after the kill before: ${dragon.type.internalName}" }
        return dragon
    }

    /**
     * The quest framework's every-tick work with several at once: Part III's four dragons tended and the fireballs
     * thrown in the same cycles. Each tick ends (they once queued themselves again on the world queue from inside its
     * pass, and two such loops never let the tick end: this test hung, hence its timeout); each job runs once a cycle;
     * one that throws ends alone; one added from inside a job starts the next cycle; and the kills leave none behind.
     */
    @Test
    @Timeout(value = TIMEOUT_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun GameTestState.`dragon slayer ii the grand ship's dragons and fireballs tick together`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                onDeck(Ds2Voyage.GRAND_SHIP, byTorfinn = true)
                server("Part III's four dragons ticking: every tick ends, each job once a cycle, no fireball yet") { player ->
                    val scope = checkNotNull(world)
                    val ticks = checkNotNull(QuestTicks.live) { "no quest ticks" }
                    hold(scope, player)
                    check(own(player).size == FOUR.size) { "on the deck: ${names(own(player))}" }
                    val before = ticks.size
                    check(before >= FOUR.size + 1) { "quest ticks with four dragons and a hazard: $before" }
                    var outer = 0
                    var inner = 0
                    ticks.add { error("a quest tick that fails") }
                    ticks.add {
                        if (++outer == 1) ticks.add { ++inner < COUNTED - 1 }
                        outer < COUNTED
                    }
                    repeat(COUNTED) { hold(scope, player) }
                    check(outer == COUNTED) { "the counting job ran $outer times in $COUNTED cycles" }
                    check(inner == COUNTED - 1) { "the job added from inside one ran $inner times, not ${COUNTED - 1}" }
                    check(ticks.size == before) { "quest ticks after: ${ticks.size}, before: $before" }
                    // The failing one took nothing else with it: the dragons still stand. Galvek boards after the four
                    // (Wiki): none falls at 185.
                    check(own(player).size == FOUR.size) { "after a failing tick: ${names(own(player))}" }
                    noneFor(scope, player, "at 185, before Galvek boards")
                }
                server("Part III's kills: the four's jobs end, the black dragon's starts, and the fireballs with it") { player ->
                    val scope = checkNotNull(world)
                    val ticks = checkNotNull(QuestTicks.live)
                    val before = ticks.size
                    kill(scope, player, own(player))
                    hold(scope, player)
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_ONE_FIGHTING) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                    check(names(own(player)) == listOf(BLACK)) { "the first wave: ${names(own(player))}" }
                    check(ticks.size == before - FOUR.size + 1) { "quest ticks with the black dragon: ${ticks.size}, before: $before" }
                    waitThrown(scope, player)
                }
                server("a hazard failing for the player ends their state only: the loop lives on, the fireballs come back") { player ->
                    val scope = checkNotNull(world)
                    val hazards = hazards()
                    val ticks = checkNotNull(QuestTicks.live)
                    val before = ticks.size
                    waitThrown(scope, player)
                    var failed = 0
                    hazards.add(
                        QuestHazards.Bound("test:fails_once", EVERY_TICKS, LAND_TICKS, spotanims.smokepuff, null, listOf(0)) { p ->
                            if (p === player && failed++ == 0) error("a hazard's when that fails")
                            false
                        }
                    )
                    hold(scope, player)
                    check(failed == 1) { "the failing hazard ran $failed times" }
                    check(hazards.fallingAt(player).isEmpty()) { "still falling after the failure: ${hazards.fallingAt(player)}" }
                    waitThrown(scope, player)
                    check(ticks.size == before) { "quest ticks after the failure: ${ticks.size}, before: $before" }
                }
                server("the waves' kills leave no job behind") { player ->
                    val scope = checkNotNull(world)
                    val ticks = checkNotNull(QuestTicks.live)
                    val before = ticks.size
                    repeat(WAVE_ONE_SIZE) {
                        kill(scope, player, own(player))
                        hold(scope, player)
                    }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.WAVE_TWO) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                    // The first wave's last dragon's tend went, the second wave's first's came.
                    check(ticks.size == before) { "quest ticks at the second wave: ${ticks.size}, before: $before" }
                    repeat(WAVE_TWO_SIZE) {
                        kill(scope, player, own(player))
                        hold(scope, player)
                    }
                    check(player.questState(DRAGON_SLAYER_II) == Ds2Battle.ARRIVAL_SCENE) { "stage ${player.questState(DRAGON_SLAYER_II)}" }
                    // The last dragon's tend and the fight's leave watch.
                    check(ticks.size == before - FIGHT_JOBS) { "quest ticks after the wave: ${ticks.size}, before: $before" }
                    check(!battle().watched(player)) { "the fight still watched after the wave" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Two players on one deck, both ways: the quester at 190 with their wave (the fireballs' stages), and one who is
     * past the quest (a dream fighter: Galvek's dream is on this deck) or at the same stage with a fight of their own. Neither can hurt the
     * other's dragons, gets their fireball (no hit, nothing falling at them, standing on its tile) or a combat lock from
     * them; the other leaving (a logout) takes nothing of the quester's away.
     */
    @Test
    fun GameTestState.`dragon slayer ii two players on the grand ship's deck`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                onDeck(Ds2Battle.WAVE_ONE, byTorfinn = true)
                server("a dream fighter on the deck: none of the quester's dragons or fireballs") { player ->
                    val scope = checkNotNull(world)
                    val other = scope.registerPlayer(OTHER_AT, uuid = OTHER_UUID)
                    other.setQuestState(DRAGON_SLAYER_II, DragonSlayerII.COMPLETE)
                    // A real base: a held 250 over a base of 1 is a headbar fill past 255.
                    with(scope) { other.setBaseLevel(stats.hitpoints, OTHER_BASE_HP) }
                    with(scope) { other.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    checkApart(scope, player, other)
                    // Their leaving takes nothing of the quester's.
                    val before = names(own(player))
                    // PlayerRegistry.del's part, which the test world's relog leaves out: their block off the tile.
                    other.removeBlockWalkCollision(checkNotNull(DeckWorld.live).flags, other.coords)
                    scope.relog(other)
                    hold(scope, player)
                    check(names(own(player)) == before) { "after the other's relog: ${names(own(player))}, was $before" }
                }
                server("the other's swings at an idle dragon of the quester's: refused, it doesn't wake or turn on the quester") { player ->
                    val scope = checkNotNull(world)
                    val other = scope.players.first { it.uuid == OTHER_UUID }
                    with(scope) { other.teleport(OTHER_AT) }
                    // The quester in a chat (unseen: no aggro), the black dragon killed: the steel one comes idle.
                    with(scope) { player.withProtectedAccess { mesbox("A chat on the deck.") } }
                    kill(scope, player, own(player))
                    val idle = own(player).single()
                    check(idle.interaction == null) { "${idle.type.internalName} not idle: ${idle.interaction}" }
                    val onIdle = ArrayList<Int>()
                    listen({ target, hit -> if (target === idle && hit.isFromPlayer) onIdle += hit.damage }) {
                        repeat(HIT_TRIES) {
                            with(scope) { other.opNpc2(idle) }
                            repeat(SWING_TICKS) { hold(scope, player, other) }
                        }
                    }
                    check(onIdle.all { it == 0 }) { "the other's hits on the idle dragon: $onIdle" }
                    check(idle.interaction == null) { "the other's swings woke ${idle.type.internalName}: ${idle.interaction}" }
                    check(idle.lastAttacker == player.uid) { "${idle.type.internalName} isn't the quester's" }
                    // A swing as the combat code makes one: its retaliation queued, then its hit (as the hit is queued,
                    // the hit rule gives the dragon back to the quester): the retaliation is gone with it.
                    idle.queueCombatRetaliate(other)
                    with(scope) { idle.queueHit(other, 1, HitType.Melee, 1) }
                    check(idle.lastAttackingPlayerUid == player.uid) { "the hit didn't give ${idle.type.internalName} back" }
                    check(queues.com_retaliate_player !in idle.queueList) { "the other's retaliation is still queued" }
                    repeat(SWING_TICKS) { hold(scope, player, other) }
                    check(idle.interaction == null) { "a queued swing woke ${idle.type.internalName}: ${idle.interaction}" }
                    with(scope) { player.clearPendingAction() }
                }
                server("the other at 190 with a wave of their own: apart both ways") { player ->
                    val scope = checkNotNull(world)
                    val other = scope.players.first { it.uuid == OTHER_UUID }
                    other.setQuestState(DRAGON_SLAYER_II, Ds2Battle.WAVE_ONE)
                    with(scope) { other.teleport(OTHER_AT) }
                    battle().startFight(other)
                    hold(scope, player, other)
                    check(names(own(other)) == listOf(BLACK)) { "the other's: ${names(own(other))}" }
                    checkApart(scope, player, other)
                    checkApart(scope, other, player)
                    // The second player leaves the world with this test: their block goes with them, as del takes it.
                    other.removeBlockWalkCollision(checkNotNull(DeckWorld.live).flags, other.coords)
                }
            }
        ) {
            world = this
        }
    }

    /**
     * A logout on the grand ship's deck during its fight: the checkpoint (Ds2Battle.checkpoint) puts the player on the
     * deck's landing, and their npc block goes with them, so the tile they logged out on is free for an npc again. The
     * logout's own removal at the tile it then finds is PlayerRegistry.del's; the test world drops a player without it,
     * so the test takes the block off the landing as del does.
     */
    @Test
    fun GameTestState.`dragon slayer ii a logout on the deck leaves no npc block on the tile`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                onDeck(Ds2Battle.WAVE_ONE, byTorfinn = true)
                server("a logout off the landing: the tile left is free for an npc, the zone left has no ghost") { player ->
                    val scope = checkNotNull(world)
                    val deck = checkNotNull(DeckWorld.live)
                    val flags = deck.flags
                    with(scope) { player.teleport(OTHER_AT) }
                    hold(scope, player)
                    val left = ZoneKey.from(OTHER_AT)
                    val landing = ZoneKey.from(Ds2Battle.GRAND_SHIP_DECK)
                    check(left != landing) { "the test wants the tile and the landing in two zones" }
                    check(npcBlocked(flags, OTHER_AT)) { "no npc block under the player at $OTHER_AT before the logout" }
                    check(deck.registry.zones[left]?.contains(player) == true) { "the player isn't in their zone before the logout" }
                    val back = scope.relog(player)
                    check(back.coords == Ds2Battle.GRAND_SHIP_DECK) { "the checkpoint put them at ${back.coords}" }
                    check(!npcBlocked(flags, OTHER_AT)) { "the tile logged out on, ${OTHER_AT.x},${OTHER_AT.z}: npc block not ok" }
                    // As soon as the logout handlers have run: del may come in the same tick and take them out of the
                    // landing's zone, the zone of the coords it finds.
                    check(deck.registry.zones[left]?.contains(player) != true) { "the logged-out player is still in the zone they left" }
                    check(deck.registry.zones[landing]?.contains(player) == true) { "the logged-out player isn't in the landing's zone" }
                    // From the tile north of it, as the black dragon's south row stepped (its map is free: DS2-REACH):
                    // one tile, and a size-4 dragon's body over it (the black dragon's own step, 1633,5717 south).
                    val walk = StepValidator(flags)
                    check(walk.canTravel(OTHER_AT.level, OTHER_AT.x, OTHER_AT.z + 1, 0, -1, extraFlag = CollisionFlag.BLOCK_NPCS)) {
                        "an npc can't step onto ${OTHER_AT.x},${OTHER_AT.z}"
                    }
                    check(walk.canTravel(OTHER_AT.level, OTHER_AT.x, OTHER_AT.z + 1, 0, -1, size = DRAGON_SIZE, extraFlag = CollisionFlag.BLOCK_NPCS)) {
                        "a size-$DRAGON_SIZE dragon can't step over ${OTHER_AT.x},${OTHER_AT.z}"
                    }
                    // PlayerRegistry.del's part on a real logout, which the test world's relog leaves out: the block and
                    // the zone entry at the coords it finds, the landing's.
                    player.removeBlockWalkCollision(flags, back.coords)
                    deck.registry.zones[landing]?.remove(player)
                    battle().endFight(back)
                }
            }
        ) {
            world = this
        }
    }

    /**
     * [other] can't hurt [owner]'s dragons: their hits on one come to 0 and the dragon stays [owner]'s; [owner]'s next
     * fireball falls only at [owner] and, [other] standing on its tile, doesn't hit them (their own stage is set past
     * the fights for that fireball, so a fireball of their own can't land at the same time; it is put back after); and
     * none of [owner]'s dragons fights [other] (no combat lock).
     */
    private fun checkApart(scope: GameTestScope, owner: Player, other: Player) {
        val dragon = own(owner).first()
        val onDragon = ArrayList<Int>()
        val onOther = ArrayList<Int>()
        listen({ target, hit ->
            if (target === dragon && hit.isFromPlayer) onDragon += hit.damage
            if (target === other && hit.type == HitType.Typeless && !hit.isFromNpc && !hit.isFromPlayer) onOther += hit.damage
        }) {
            repeat(HIT_TRIES) { with(scope) { dragon.queueHit(other, 1, HitType.Melee, OTHER_HIT) } }
            hold(scope, owner, other)
            hold(scope, owner, other)
            check(onDragon.all { it == 0 }) { "the other's hits on ${dragon.type.internalName}: $onDragon" }
            check(dragon.lastAttacker == owner.uid) { "${dragon.type.internalName} is the other's" }
            val hazards = hazards()
            val stage = other.questState(DRAGON_SLAYER_II)
            other.setQuestState(DRAGON_SLAYER_II, DragonSlayerII.COMPLETE)
            hold(scope, owner, other)
            val at = waitThrown(scope, owner, other)
            with(scope) { other.teleport(at) }
            check(hazards.fallingAt(other).isEmpty()) { "falling at the other: ${hazards.fallingAt(other)}" }
            repeat(LAND_TICKS + 2) { hold(scope, owner, other) }
            check(onOther.isEmpty()) { "the owner's fireball hit the other on its tile: $onOther" }
            other.setQuestState(DRAGON_SLAYER_II, stage)
            with(scope) { other.teleport(OTHER_AT) }
            val fighting = own(owner).filter { (it.interaction as? InteractionPlayer)?.target === other }
            check(fighting.isEmpty()) { "the owner's dragons fight the other: ${names(fighting)}" }
        }
    }

    private val Npc.lastAttacker: PlayerUid? by typePlayerUidVarn(varns.aggressive_player)

    /** The typeless hits from nobody (a fireball's) on [player] from its next throw, [during] run as it is thrown. */
    private fun fireballHits(scope: GameTestScope, player: Player, during: (CoordGrid) -> Unit): List<Int> {
        val out = ArrayList<Int>()
        listen({ target, hit -> if (target === player && hit.type == HitType.Typeless && !hit.isFromNpc && !hit.isFromPlayer) out += hit.damage }) {
            val at = waitThrown(scope, player)
            during(at)
            var t = 0
            while (hazards().fallingAt(player).isNotEmpty() && t++ < LAND_TICKS + 2) hold(scope, player)
            hold(scope, player)
        }
        return out
    }

    /** Waits for the next fireball at [player] (at most two of its waits) and returns its tile. */
    private fun waitThrown(scope: GameTestScope, player: Player, vararg also: Player): CoordGrid {
        val hazards = hazards()
        var t = 0
        while (hazards.fallingAt(player).isEmpty() && t++ < EVERY_TICKS * 2) hold(scope, player, *also)
        return checkNotNull(hazards.fallingAt(player).firstOrNull()) { "no fireball at ${player.coords} in ${EVERY_TICKS * 2} ticks" }
    }

    /** One tick, [players]' health held above any one hit. */
    private fun hold(scope: GameTestScope, vararg players: Player) {
        for (p in players) with(scope) { p.setCurrentLevel(stats.hitpoints, HELD_HP) }
        scope.advance()
    }

    private fun walk(scope: GameTestScope, player: Player, to: CoordGrid) {
        with(scope) { player.moveGameClick(to) }
        var t = 0
        while (player.coords != to && t++ < WALK_TICKS) hold(scope, player)
        check(player.coords == to) { "never reached $to: at ${player.coords}" }
    }

    /** Kills [dragons] in one tick, each with [owner]'s damage on it (a kill's owner is who damaged it). */
    private fun kill(scope: GameTestScope, owner: Player, dragons: List<Npc>) {
        for (npc in dragons) {
            npc.heroPoints(owner, KILL_DAMAGE)
            npc.queueDeath()
        }
        repeat(KILL_TICKS) { hold(scope, owner) }
        for (npc in dragons) check(!npc.isSlotAssigned || npc.hitpoints <= 0) { "${npc.type.internalName} still alive" }
    }

    private fun listen(hit: (PathingEntity, Hit) -> Unit, block: () -> Unit) {
        val previous = CombatHooks.listener
        CombatHooks.listener = Heard(previous, hit)
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
    }

    private class Heard(private val next: CombatListener?, private val hit: (PathingEntity, Hit) -> Unit) : CombatListener {
        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            next?.hitQueued(target, hit, delay)
            this.hit(target, hit)
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            next?.accuracy(source, target, style, success)
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            next?.maxHit(source, target, style, max)
        }

        override fun attackDelay(player: Player, cycles: Int) {
            next?.attackDelay(player, cycles)
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            next?.special(source, name, trigger)
        }
    }

    private fun battle(): Ds2Battle = checkNotNull(Ds2Battle.live) { "the battle's script isn't running" }

    /**
     * The Spawn is a personal spawn but not owner_only: a helper who kills it is its hero and gets the kill (at their
     * own stage), its owner nothing; owner credit is for owner_only spawns (the grand ship's) alone.
     */
    @Test
    fun GameTestState.`dragon slayer ii the spawn killed by a helper is the helper's kill, not its owner's`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        check(StrictProblems.install()) { "script errors can't be noticed" }
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *SCRIPTS) {
                combat = true
                with(DragonSlayerIIPlaythroughTest) { requirements() }
                setVarbit("ds2", DragonSlayerII.LAB_FOUND)
                standAt(DragonSlayerIIPlaythroughTest.DALLAS_LAB, teleport = true)
                locOp("crandor_lab_birthing_pool_mural", "Investigate", near = DragonSlayerIIPlaythroughTest.MURAL)
                expectState(DragonSlayerII.SPAWN)
                server("a helper at the Spawn's stage kills the owner's Spawn") { player ->
                    val scope = checkNotNull(world)
                    val helper = scope.registerPlayer(player.coords, uuid = HELPER_UUID)
                    helper.setQuestState(DRAGON_SLAYER_II, DragonSlayerII.SPAWN)
                    with(scope) { helper.setBaseLevel(stats.hitpoints, OTHER_BASE_HP) }
                    val spawn =
                        checkNotNull(scope.npcRepo.findAll(ZoneKey.from(DragonSlayerII.SPAWN_AT), zoneRadius = 1).firstOrNull { it.type.internalName == SPAWN_NPC }) {
                            "no Spawn near ${DragonSlayerII.SPAWN_AT}"
                        }
                    spawn.heroPoints(helper, KILL_DAMAGE)
                    spawn.queueDeath()
                    repeat(KILL_TICKS) { hold(scope, player, helper) }
                    check(!spawn.isSlotAssigned || spawn.hitpoints <= 0) { "the Spawn still alive" }
                    check(helper.questState(DRAGON_SLAYER_II) == DragonSlayerII.SPAWN_KILLED) { "the helper at ${helper.questState(DRAGON_SLAYER_II)}" }
                    check(player.questState(DRAGON_SLAYER_II) == DragonSlayerII.SPAWN) { "the owner at ${player.questState(DRAGON_SLAYER_II)}" }
                }
            }
        ) {
            world = this
        }
    }

    private fun hazards(): QuestHazards = checkNotNull(QuestHazards.live) { "no quest hazards bound" }

    /** None thrown at [player], nothing falling at them, for two throws' time. */
    private fun noneFor(scope: GameTestScope, player: Player, why: String) {
        val hazards = hazards()
        val before = hazards.thrown
        repeat(EVERY_TICKS * 2) { hold(scope, player) }
        check(hazards.thrown == before && hazards.fallingAt(player).isEmpty()) {
            "$why: ${hazards.thrown - before} thrown, falling ${hazards.fallingAt(player)} at ${player.coords}"
        }
    }

    /** The map updates the hazards draw on, this cycle's until its end (the world's, read as RangedAmmoProjectileTest does). */
    private fun zoneUpdates(): ZoneUpdateMap {
        val repo = QuestHazards::class.java.getDeclaredField("worldRepo").apply { isAccessible = true }.get(hazards()) as WorldRepository
        return WorldRepository::class.java.getDeclaredField("zoneUpdates").apply { isAccessible = true }.get(repo) as ZoneUpdateMap
    }

    private class Step(val free: Boolean, val text: String)

    /** The engine's next step for a chase ([step], null: none) and what it was asked. */
    private class EngineStep(val step: CoordGrid?, val text: String)

    /**
     * [npc]'s next step as NpcMovementProcessor takes it: toward his route's first waypoint (else the naive destination
     * toward [to]), by StepFactory on the live map with his own collision strategy, his own footprint's block lifted for
     * the ask and put back at once.
     */
    private fun engineStep(npc: Npc, to: CoordGrid): EngineStep {
        val world = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
        val size = npc.size
        val naive = RouteFinding.naiveDestination(npc.coords.x, npc.coords.z, size, size, to.x, to.z, 1, 1)
        val routed = npc.routeDestination.peekFirst()
        val waypoint = routed ?: CoordGrid(naive.x, naive.z, npc.coords.level)
        val from = "waypoint ${waypoint.x},${waypoint.z} (${if (routed != null) "his route" else "naive"})"
        val strategy = npc.collisionStrategy ?: return EngineStep(null, "$from, no collision strategy: he never walks")
        if (waypoint == npc.coords) return EngineStep(null, "$from, already on it")
        npc.removeBlockWalkCollision(world.flags, npc.coords)
        val step =
            try {
                world.steps.validated(npc, npc.coords, waypoint, strategy)
            } finally {
                npc.addBlockWalkCollision(world.flags, npc.coords)
            }
        if (step == CoordGrid.NULL) return EngineStep(null, "$from, strategy $strategy: no step")
        return EngineStep(step, "$from, strategy $strategy: step to ${step.x},${step.z}")
    }

    /**
     * The steps [npc]'s chase tries toward [to], as the engine picks them: its naive destination (RouteFinding), then the
     * diagonal, along x and along z (StepFactory.validated). Each: whether his footprint can move so on the real map
     * ([map]), and every npc and player of the world ([DeckWorld]) on the tiles it would take.
     */
    private fun stepsAhead(map: CollisionFlagMap, npc: Npc, to: CoordGrid): List<Step> {
        val size = npc.size
        val dest = RouteFinding.naiveDestination(npc.coords.x, npc.coords.z, size, size, to.x, to.z, 1, 1)
        val sx = Integer.signum(dest.x - npc.coords.x)
        val sz = Integer.signum(dest.z - npc.coords.z)
        val walk = StepValidator(map)
        val world = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
        fun step(name: String, dx: Int, dz: Int): Step? {
            if (dx == 0 && dz == 0) return null
            val onMap = walk.canTravel(npc.coords.level, npc.coords.x, npc.coords.z, dx, dz, size)
            val at = npc.coords.translate(dx, dz)
            fun overlaps(c: CoordGrid, w: Int): Boolean =
                c.level == at.level && c.x < at.x + size && at.x < c.x + w && c.z < at.z + size && at.z < c.z + w
            val inWay =
                world.npcs.filter { it !== npc && it.isSlotAssigned && overlaps(it.coords, it.size) }
                    .map { "npc ${it.type.internalName} ${it.coords.x},${it.coords.z}" } +
                    world.players.filter { overlaps(it.coords, 1) }.map { "player ${it.coords.x},${it.coords.z}" }
            val npcsInWay = inWay.filter { it.startsWith("npc ") }
            val text = "$name $dx,$dz map ${if (onMap) "ok" else "not ok"}" + if (inWay.isEmpty()) "" else " in the way $inWay"
            return Step(onMap && npcsInWay.isEmpty(), text)
        }
        return listOfNotNull(
            Step(false, "dest ${dest.x},${dest.z}"),
            step("diagonal", sx, sz),
            if (sx != 0) step("x", sx, 0) else null,
            if (sz != 0) step("z", 0, sz) else null,
        )
    }

    /**
     * The row [npc]'s step along z toward [to] would take, tile by tile, on the live map: whether an npc block stands
     * there ("npc block ok": none), and every npc (shown or hidden) and player whose tiles cover it. Only "ok/not ok"
     * and names with coordinates: no flag values.
     */
    private fun rowAhead(npc: Npc, to: CoordGrid): String {
        val world = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
        val size = npc.size
        val dest = RouteFinding.naiveDestination(npc.coords.x, npc.coords.z, size, size, to.x, to.z, 1, 1)
        val sz = Integer.signum(dest.z - npc.coords.z)
        if (sz == 0) return "row ahead: no step along z"
        val z = if (sz < 0) npc.coords.z - 1 else npc.coords.z + size
        val level = npc.coords.level
        val tiles =
            (npc.coords.x until npc.coords.x + size).map { x ->
                val blocked = (world.flags[x, z, level] and CollisionFlag.BLOCK_NPCS) != 0
                fun covers(c: CoordGrid, w: Int): Boolean = c.level == level && x in c.x until c.x + w && z in c.z until c.z + w
                val on =
                    world.npcs.filter { it !== npc && covers(it.coords, it.size) }
                        .map { "npc ${it.type.internalName} ${it.coords.x},${it.coords.z}${if (!it.isVisible) " hidden" else ""}" } +
                        world.players.filter { covers(it.coords, 1) }.map { "player ${it.coords.x},${it.coords.z}" }
                "$x,$z npc block ${if (blocked) "not ok" else "ok"}${if (on.isEmpty()) ", nobody on it" else " $on"}"
            }
        val near =
            world.npcs.filter { it !== npc && it.coords.level == level && it.coords.chebyshevDistance(npc.coords) <= NEAR_TILES }
                .map { "${it.type.internalName} ${it.coords.x},${it.coords.z} size ${it.size}${if (!it.isVisible) " hidden" else ""}" }
        return "row ahead $tiles; npcs near $near"
    }

    /**
     * Takes off the npc blocks on the grand ship's deck that nobody stands on. The test world's map is the JVM's one,
     * and it drops a player without PlayerRegistry.del's removal: an earlier test's player leaves theirs behind (the
     * second player's at [OTHER_AT] stopped the black dragon, 12-26).
     */
    private fun clearDeckLeftovers() {
        val world = checkNotNull(DeckWorld.live) { "DeckWorld isn't running" }
        clearDeckLeftovers(world.flags, world.npcs.toList(), world.players.map { it.coords })
    }

    /** Whether an npc block stands on [at]. */
    private fun npcBlocked(flags: CollisionFlagMap, at: CoordGrid): Boolean = (flags[at.x, at.z, at.level] and CollisionFlag.BLOCK_NPCS) != 0

    /** Tiles from [npc]'s footprint to [at] (1: beside it). */
    private fun footprintDistance(npc: Npc, at: CoordGrid): Int {
        val size = npc.size
        val dx = maxOf(npc.coords.x - at.x, 0, at.x - (npc.coords.x + size - 1))
        val dz = maxOf(npc.coords.z - at.z, 0, at.z - (npc.coords.z + size - 1))
        return maxOf(dx, dz)
    }

    /** Whether [spot] is drawn on [at] in this cycle's updates. */
    private fun shown(zones: ZoneUpdateMap, spot: Int, at: CoordGrid): Boolean {
        val drawn = ZoneUpdateTransformer.toMapAnimProt(spot, at, 0, 0)
        return zones[ZoneKey.from(at).packed]?.any { it == drawn || it.toString() == drawn.toString() } == true
    }

    /** [player]'s own grand ship dragons. */
    private fun own(player: Player): List<Npc> = battle().grandShipDragons().filter { it.lastAttacker == player.uid }

    private fun names(npcs: List<Npc>): List<String> = npcs.map { it.type.internalName.orEmpty() }.sorted()

    /**
     * The quest's start to the wreck, then [stage] on the grand ship's deck: by Torfinn (its fight starts) or by hand.
     * [kit]: packed and worn before the trip, as a player comes to the fight.
     */
    private fun PlaythroughBuilder.onDeck(stage: Int, byTorfinn: Boolean = false, kit: FightKit? = null) {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        if (kit != null) with(kit) { pack() }
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        setVarbit("ds2", stage)
        // After the setup steps (a server step ends them, PlaythroughRunner.isSetupStep: before them it made the stage's
        // own relog a diffed one), before anyone comes on the deck.
        server("no npc block left over on the grand ship's deck") { clearDeckLeftovers() }
        if (byTorfinn) {
            toTorfinn()
            expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
        } else {
            standAt(LANDING, teleport = true)
        }
        // Torfinn starts the fight at the checkpoint after the four (190): the first wave under way, 191 (Ds2Battle.startFight).
        expectState(if (byTorfinn && stage == Ds2Battle.WAVE_ONE) Ds2Battle.WAVE_ONE_FIGHTING else stage)
    }

    private fun PlaythroughBuilder.toTorfinn() {
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
    }

    companion object {
        val SCRIPTS = Ds2WreckPlaythroughTest.BATTLE_SCRIPTS + arrayOf(SelfStartingBosses::class, DeckWorld::class)
        /** The spec's galvek_fireball: every 10 ticks, landing 4 later; Wiki 115 on the tile, 57 within one. */
        const val TIMEOUT_SECONDS = 600L
        const val COUNTED = 5
        const val WAVE_ONE_SIZE = 3
        const val WAVE_TWO_SIZE = 3
        /**
         * Where the player stands to be attacked from range: straight south of a dragon on its spot (its south-west tile
         * [1629, 5718]), 5 tiles from its footprint, inside its aggro range 6; the black dragon walks straight down to them.
         */
        val RANGE_SPOT = CoordGrid(1630, 5713, 2)
        /** Diagonal from the dragons' spot, south-east, 5 tiles from the footprint. */
        val DIAGONAL_SPOT = CoordGrid(1636, 5713, 2)
        /** An npc type's default maxrange (NpcTypeBuilder.DEFAULT_MAX_RANGE): how far from its spawn it may engage. */
        const val MAX_RANGE = 7
        const val RANGE_AT = 5
        const val RANGE_TICKS = 16
        /** How far the ranged kill steps off a fireball: two tiles, past its 57 a tile off. */
        const val FIREBALL_STEP = 2
        /** The black dragon's size (a size-4 npc's body over a tile left behind). */
        const val DRAGON_SIZE = 4
        /** How far round a stopped dragon [rowAhead] lists the npcs. */
        const val NEAR_TILES = 8
        /** The ranged kill's player: the medium ranged set (the Wiki's recommended gear isn't one; ours). */
        internal val RANGED_KIT =
            FightKit(
                CombatGear(
                    "the quest's level, ranged, crossbow and anti-dragon shield",
                    CombatStats.MEDIUM,
                    weapon = "xbows_crossbow_runite",
                    ammo = "xbows_crossbow_bolts_runite",
                    armour = listOf("coif", "black_dragonhide_body", "black_dragonhide_chaps", "black_dragon_vambraces", "leather_boots", "amulet_of_glory", "antidragonbreathshield"),
                    food = "shark",
                ),
                "Wiki, Dragon Slayer II's quick guide: an anti-dragon shield; the quest's levels, ranged (GalvekFightTest's set), sharks an estimate of a trip",
                food = 18,
            )
        const val SHOOT_TICKS = 900
        const val SHOOTER_BASE_HP = 99
        /** The rune dragon's bolts: 2 ticks to form, their 5, and a tick over (specs/ds2_rune_dragon.toml). */
        const val BOLT_TICKS = 8
        /** Their delay_ticks: a cast forms this many ticks on. */
        const val BOLT_FORM_TICKS = 2
        /** Ticks after a death for the next dragon (the wave's own spawn delay is inside it). */
        const val NEXT_TICKS = 60
        const val TILE_SPOTANIM = "galvek_area_travel"
        const val LAND_SPOTANIM = "galvek_boom"
        const val EVERY_TICKS = 10
        const val LAND_TICKS = 4
        const val ON_TILE = 115
        const val BESIDE = 57
        /** Above any one hit here, so no death ends a test meant for something else. */
        const val HELD_HP = 250
        const val OTHER_BASE_HP = 99
        const val WALK_TICKS = 6
        const val KILL_DAMAGE = 10
        const val KILL_TICKS = 6
        const val HIT_TRIES = 3
        const val OTHER_HIT = 10
        const val OTHER_UUID = 790L
        const val HELPER_UUID = 791L
        /** A fight's jobs that end with it: its dragon's tend and its leave watch. */
        const val FIGHT_JOBS = 2
        /** Ticks for one swing to be tried and its retaliation to have come (a melee hit lands the next tick). */
        const val SWING_TICKS = 4
        const val SPAWN_NPC = "strange_spawn"
        /** The landing (Ds2Battle.GRAND_SHIP_DECK), and the deck's middle a few tiles off where the other stands. */
        val LANDING: CoordGrid = Ds2Battle.GRAND_SHIP_DECK
        val OTHER_AT = CoordGrid(1633, 5716, 2)
        /** Torfinn's dock: off the deck. */
        val OFF_DECK = Ds2VoyageHooks.WRECK
        const val GREEN = "ds2_green_dragon"
        const val BLUE = "ds2_blue_dragon"
        const val BLACK = "ds2_black_dragon"
        const val STEEL = "ds2_steel_dragon"
        const val BRUTAL_RED = "ds2_brut_red_dragon"
        const val MITHRIL = "ds2_mithril_dragon"
        const val ADAMANT = "ds2_adamant_dragon"
        const val RUNE = "ds2_rune_dragon"
        val FOUR = listOf(BLUE, BLUE, GREEN, GREEN)
    }
}

/** The world's npc and player lists, for [Ds2GrandShipTest]'s look at what stands in a dragon's way. */
class DeckWorld @Inject constructor(
    val npcs: NpcList,
    val players: PlayerList,
    val steps: StepFactory,
    val flags: CollisionFlagMap,
    val registry: PlayerRegistry,
    val moves: BossMovesScript,
) : PluginScript() {
    override fun ScriptContext.startup() {
        live = this@DeckWorld
    }

    companion object {
        @Volatile var live: DeckWorld? = null
    }
}

/**
 * Takes off the npc blocks on the grand ship's deck that no visible npc in [npcs] and no player on [players] stands on,
 * and returns their tiles (coordinates only). The test world drops a player without PlayerRegistry.del's removal: an
 * earlier test's player in the same JVM leaves an npc block behind on the deck (Ds2GrandShipTest.clearDeckLeftovers).
 */
internal fun clearDeckLeftovers(flags: CollisionFlagMap, npcs: List<Npc>, players: List<CoordGrid>): List<String> {
    val level = Ds2Battle.GRAND_SHIP_DECK.level
    fun covered(x: Int, z: Int): Boolean =
        npcs.any { it.isVisible && it.coords.level == level && x in it.coords.x until it.coords.x + it.size && z in it.coords.z until it.coords.z + it.size } ||
            players.any { it.level == level && it.x == x && it.z == z }
    val cleared = ArrayList<String>()
    for (x in Ds2Battle.GRAND_SHIP_X) for (z in Ds2Battle.GRAND_SHIP_Z) {
        if (!flags.isZoneValid(CoordGrid(x, z, level)) || covered(x, z)) continue
        if (flags[x, z, level] and CollisionFlag.BLOCK_NPCS == 0) continue
        flags.remove(x, z, level, CollisionFlag.BLOCK_NPCS)
        cleared += "$x,$z"
    }
    return cleared
}
