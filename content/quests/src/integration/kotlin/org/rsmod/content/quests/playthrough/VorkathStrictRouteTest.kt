@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import it.unimi.dsi.fastutil.shorts.ShortArrayList
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Vorkath on the real map with every live script (bosses specs/vorkath.toml, vorkath/Vorkath.kt; the way there, the
 * spec's `[[arena.travel]]` rows through the toolkit's BossTravel, until Dragon Slayer II opens). From the Rellekka
 * docks, Torfinn's Talk-to and "Take me to Ungael." sail the player to Ungael; the ice chunks' Climb-over lets them
 * into his crater, where he lies asleep. Poked, he wakes, and he is killed as a player kills him ([RealFight]: Attack
 * clicked, food below [EAT_BELOW], prayer potions, anti-venom when venomed, nothing refilled), by a player who knows
 * him (Wiki "Vorkath/Strategies"): two tiles off the bomb's tile, walking from clean tile to clean tile through the
 * acid, Crumble Undead on the zombified spawn. Each of his specials must happen in the kill. His guaranteed drop (noted,
 * as noted drops are on by default) is picked up, the chunks lead out, the boat on Ungael's shore sails back to
 * Rellekka, and after a relog Torfinn sails them again. A second fight: a player killed in his crater comes back to
 * Rellekka by their own way, and the boat and the chunks take them in again to him asleep.
 * Prints VORKATH-ROUTE-FIGHT.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class VorkathStrictRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - by boat from rellekka, a real kill, his loot, back by boat, and again after a relog`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        val floor = walkableFloor(checkNotNull(realCollision()) { "no real collision loaded" })
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                give(VENOM_CURE + "4", VENOM_CURE_POTIONS)
                give(ANTIFIRE, ANTIFIRES)
                for ((rune, count) in CRUMBLE_RUNES) give(rune, count)
                // The combat tab's Rapid (its second stance on a crossbow).
                setVarp("com_mode", RAPID)
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(RELLEKKA, teleport = true)
                toUngael()
                // Strategies: "Maintain at least a super antifire potion"; drunk before the chunks (six minutes).
                heldOp(ANTIFIRE, "Drink")
                climbIn()
                server("he is woken by a poke and killed as a player kills him") { player ->
                    val scope = checkNotNull(world)
                    val npc = asleep(scope)
                    val script = checkNotNull(VorkathScript.live) { "his script isn't running" }
                    with(scope) { player.opNpc1(npc) }
                    var t = 0
                    while (script.fightOf(npc) == null && t++ < WAKE_TICKS) scope.advance()
                    val his = checkNotNull(script.fightOf(npc)) { "the poke didn't wake him: shown ${npc.transmog?.internalName}" }
                    check(npc.transmog == null) { "awake, he still shows ${npc.transmog?.internalName}" }
                    // His crater multiway on every floor tile, as the live boot marks it (VorkathMultiwayScript): the
                    // spawn and the player both fight him, so a single tile there would lock one of them out.
                    val single = floor.filter { !VorkathMultiwayScript.multi(it) }
                    check(single.isEmpty()) { "${single.size} tiles of his floor single-combat, e.g. ${single.take(5)}" }
                    val dodge = Dodge(scope, npc, his, floor, cacheTypes.components.values.first { it.internalName == Dodge.CRUMBLE_UNDEAD })
                    val fight =
                        RealFight(
                            scope,
                            food = KIT.gear.food,
                            safe = { his.phase == VorkathScript.Phase.Zombie },
                            react = dodge::react,
                            eatBelow = EAT_BELOW,
                            eatBelowNow = { dodge.eatBelow() },
                            venomCure = VENOM_CURE,
                        ) { "VORKATH ${dodge.story()}" }
                    dodge.antifire = {
                        val dose = (1..4).map { "${it}dose4antidragon" }.firstOrNull(fight::holds)
                        if (dose != null) fight.held(dose, "Drink")
                        dose != null
                    }
                    val kills = player.collectionLog.kills[VorkathScript.KEY] ?: 0
                    BossSpecEngine.fired.clear()
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        println("VORKATH-ROUTE-SUPPLIES ${fight.result}; venom cures drunk ${fight.cures}; ${dodge.story()}")
                    }
                    // Every one of his attacks beyond the plain ones happened in the kill (the toolkit's record).
                    val seen = BossSpecEngine.fired.filter { it.startsWith("${VorkathScript.KEY}:") }.map { it.substringAfter(':') }.toSet()
                    val missing = SPECIALS - seen
                    check(missing.isEmpty()) { "his kill went without $missing (seen $seen; ${dodge.story()})" }
                    var waited = 0
                    while (player.collectionLog.kills[VorkathScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[VorkathScript.KEY] == kills + 1) { "his kill didn't count: ${player.collectionLog.kills[VorkathScript.KEY]}" }
                    check(script.fightOf(npc) == null) { "his fight wasn't ended by his kill" }
                    fought = "${fight.result}; ${dodge.story()}; $KIT"
                    println("VORKATH-ROUTE-FIGHT $fought")
                }
                // His guaranteed drop, where he lay.
                pickUp(BONES, near = SPAWN, radius = FLOOR_RADIUS, placeIfMissing = false)
                locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                locOp(BOAT, "Travel", near = BOAT_AT, radius = 2)
                expectNear(RELLEKKA, radius = 2, walkable = true)
                relog()
                toUngael()
            }
        ) {
            world = this
        }
        println("VORKATH-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * Killed in his crater: the crater frees itself (spec reset on_death), the player respawns away from Ungael, comes
     * back to the Rellekka docks, and the boat and the chunks take them in again to one Vorkath, asleep.
     */
    @Test
    fun GameTestState.`after a death in his crater the boat and the chunks take the player back to him asleep`() {
        // Strict loads the boss toolkit and its travel claim; a world spawn (Torfinn on the docks) is placed by the step that needs it.
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                standAt(RELLEKKA, teleport = true)
                toUngael()
                climbIn()
                server("woken, he kills the player") { player ->
                    val scope = checkNotNull(world)
                    val npc = asleep(scope)
                    with(scope) { player.opNpc1(npc) }
                    var t = 0
                    while (npc.transmog != null && t++ < WAKE_TICKS) scope.advance()
                    check(npc.transmog == null) { "the poke didn't wake him" }
                    player.queueHit(npc, 1, HitType.Typeless, player.hitpoints + 1)
                    var waited = 0
                    while (inCrater(player.coords) && waited++ < RESPAWN_TICKS) scope.advance()
                    check(!inCrater(player.coords)) { "still in his crater ${RESPAWN_TICKS} ticks after the killing hit, at ${player.coords} with ${player.hitpoints}" }
                    println("VORKATH-ROUTE-DEATH respawned at ${player.coords}")
                }
                // The way back to Rellekka is the player's own: here the docks, by the harness.
                standAt(RELLEKKA, teleport = true)
                toUngael()
                climbIn()
                server("one Vorkath in his crater, asleep") { _ ->
                    val scope = checkNotNull(world)
                    asleep(scope)
                    val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }.toList()
                    check(found.size == 1) { "want one Vorkath, found ${found.map { "${it.coords} ${it.transmog?.internalName}" }}" }
                    check(found[0].transmog?.internalName == VorkathScript.SLEEPING) { "he isn't asleep: shown ${found[0].transmog?.internalName}" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * A player in Dragon Slayer II between Brundt's word and the quest's own Vorkath (`ds2` at the keys, `ds2_frem`
     * TALKED until DEFEATED) climbs the chunks to the quest's Vorkath, awake, with no boss Vorkath beside him. Hurt, he
     * is left by the chunks and the boat to Rellekka (the boat stands outside the crater): he goes, and Torfinn's op3 and
     * the chunks find him again awake at full health. Once he is defeated in the quest, the chunks lead to the boss's
     * Vorkath, asleep.
     */
    @Test
    fun GameTestState.`in the quest before its own vorkath the chunks lead to it, after it to the boss asleep`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, VorkathMultiwayScript::class) {
                standAt(RELLEKKA, teleport = true)
                toUngael()
                setVarbit(QUEST, DragonSlayerII.KEYS)
                setVarbit(FREM, Ds2Ungael.TALKED)
                climbIn()
                server("the quest's Vorkath, awake, alone") { player ->
                    val scope = checkNotNull(world)
                    val npc = questVorkath(scope)
                    check(VorkathScript.live?.fightOf(npc)?.target === player) { "he isn't fighting the player" }
                    val boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }.toList()
                    check(boss.isEmpty()) { "the boss's Vorkath is out beside him: ${boss.map { it.coords }}" }
                    npc.hitpoints = npc.baseHitpointsLvl - HURT
                }
                locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                server("out of the crater, before the boat: what the world lets the quest player do") { player ->
                    val scope = checkNotNull(world)
                    val (walk, reach) = boatReach(scope.collision, player.coords)
                    println(
                        "VORKATH-BOAT-QUEST at ${player.coords}, frozen ${player.isFrozen()}, delayed ${player.isDelayed}, " +
                            "walkable ${walk.size}, boat reached from ${reach.filter { it in walk }}"
                    )
                }
                locOp(BOAT, "Travel", near = BOAT_AT, radius = 2)
                expectNear(RELLEKKA, radius = 2, walkable = true)
                server("by the boat: the quest's Vorkath gone, ds2_frem as it was") { player ->
                    val scope = checkNotNull(world)
                    val quest = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }.toList()
                    check(quest.isEmpty()) { "the quest's Vorkath stayed after the boat: ${quest.map { it.coords }}" }
                    check(player.vars[cacheTypes.varbits.values.first { it.internalName == FREM }] == Ds2Ungael.TALKED) { "ds2_frem moved" }
                }
                npcOp(TORFINN, "Ungael", at = TORFINN_AT, expectDialogue = false)
                expectNear(UNGAEL, radius = 2, walkable = true)
                climbIn()
                server("back: the quest's Vorkath awake at full health") { player ->
                    val npc = questVorkath(checkNotNull(world))
                    check(npc.hitpoints == npc.baseHitpointsLvl) { "he came back hurt: ${npc.hitpoints}" }
                    check(VorkathScript.live?.fightOf(npc)?.target === player) { "he isn't fighting the player" }
                }
                locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
                expectNear(SAFE_LOGOUT, radius = 0, walkable = true)
                setVarbit(FREM, Ds2Ungael.DEFEATED)
                climbIn()
                server("the boss's Vorkath, asleep, and the quest's gone") { _ ->
                    val scope = checkNotNull(world)
                    asleep(scope)
                    val quest = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }.toList()
                    check(quest.isEmpty()) { "the quest's Vorkath stayed: ${quest.map { it.coords }}" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * specs/vorkath.toml keeps its own copies of the quest's numbers and tiles (the boss module can't see the quest's):
     * its `refuse`, its travel rows' `unless` ranges and their `to` tiles are Ds2Ungael's and DragonSlayerII's.
     */
    @Test
    fun `the spec's quest numbers and tiles are the quest's own`() {
        val arena = BossSpecLoader.load(VorkathScript.KEY).arena
        fun range(t: Any?): String {
            val m = t as Map<*, *>
            return "${m["varbit"]} ${(m["from"] as? Number)?.toInt()}..${(m["until"] as? Number)?.toInt()}"
        }
        check(arena.refuse.isEmpty()) { "the chunks refuse no one: the quest claims them (Ds2Ungael)" }
        assertEquals(SPAWN, Ds2Ungael.VORKATH_AT, "the quest's Vorkath on the boss's spawn")
        assertEquals(ENTRY_LAND, Ds2Ungael.CRATER_LAND, "the quest's landing over the chunks")
        fun row(npc: String, op: String): Map<String, Any?> =
            arena.travel.single { (it["npcs"] as? List<*>).orEmpty().contains(npc) && it["op"] == op }
        val docks = row(TORFINN, "Talk-to")
        assertEquals(
            listOf("$QUEST ${DragonSlayerII.KEYS}..${DragonSlayerII.FORGE}", "$FREM ${Ds2Ungael.TALKED}..null"),
            (docks["unless"] as List<*>).map(::range),
            "the docks' talk yields while the quest wants him",
        )
        val island = row("torfinn_ungael", "Talk-to")
        assertEquals(listOf("$QUEST ${DragonSlayerII.KEYS}..null"), (island["unless"] as List<*>).map(::range), "Ungael's talk yields from the keys")
        fun to(t: Map<String, Any?>): CoordGrid = (t["to"] as List<*>).map { (it as Number).toInt() }.let { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }
        assertEquals(Ds2Ungael.ARRIVAL, to(docks), "Ungael's landing")
        assertEquals(Ds2Ungael.ARRIVAL, to(row(TORFINN, "Ungael")), "Ungael's landing by his option")
        assertEquals(Ds2Ungael.RELLEKKA, to(island), "the Rellekka docks")
        assertEquals(Ds2Ungael.RELLEKKA, to(row("torfinn_ungael", "Rellekka")), "the Rellekka docks by his option")
        assertEquals(Ds2Ungael.RELLEKKA, to(arena.travel.single { it["loc"] == BOAT }), "the docks by the boat")
    }

    /**
     * Torfinn's Talk-to is the boss toolkit's travel only while Dragon Slayer II doesn't want him: on the docks a player
     * at the quest's keys with the Fremennik part begun gets the quest's talk, and on Ungael anyone at the keys or later;
     * everyone else gets the offer. His op3 travels for everyone. Read as the click asks it.
     */
    @Test
    fun GameTestState.`torfinn's talk is the quest's while it wants him and the boat's otherwise`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(RELLEKKA, teleport = true)
                // The test world has only the npcs a step stages: his real world spawn, as the server has it.
                worldNpc(TORFINN, TORFINN_AT)
                val docks =
                    listOf(
                        Triple(0, 0, true),
                        Triple(DragonSlayerII.KEYS, 0, true),
                        Triple(DragonSlayerII.KEYS, Ds2Ungael.TALKED, false),
                        Triple(DragonSlayerII.FORGE - 1, Ds2Ungael.DEFEATED, false),
                        Triple(DragonSlayerII.FORGE, Ds2Ungael.DEFEATED, true),
                    )
                for ((quest, frem, boat) in docks) {
                    setVarbit(QUEST, quest)
                    setVarbit(FREM, frem)
                    server("the docks at quest $quest, frem $frem: the boat's talk $boat") { player ->
                        val torfinn = torfinn(checkNotNull(world), TORFINN_AT)
                        val claim = OpInterceptors.npc(player, torfinn, InteractionOp.Op1)
                        check((claim?.auditName == TRAVEL) == boat) { "docks, quest $quest frem $frem: claimed ${claim?.auditName}, want the travel's: $boat" }
                    }
                }
                // His "Ungael" (op3) once the Fremennik part is done: the world spawn is the base, whose form shows it.
                setVarbit(QUEST, 0)
                setVarbit(FREM, Ds2Ungael.DEFEATED)
                server("the docks at frem ${Ds2Ungael.DEFEATED}: his op3 is the travel's") { player ->
                    val torfinn = torfinn(checkNotNull(world), TORFINN_AT)
                    check(torfinn.type.internalName == TORFINN) { "the docks' spawn is ${torfinn.type.internalName}, not the base $TORFINN" }
                    val op3 = OpInterceptors.npc(player, torfinn, InteractionOp.Op3)?.auditName
                    check(op3 == TRAVEL) { "docks, frem ${Ds2Ungael.DEFEATED}: op3 is $op3, not the travel's" }
                }
                setVarbit(QUEST, 0)
                setVarbit(FREM, 0)
                toUngael()
                worldNpc("torfinn_ungael", UNGAEL)
                for ((quest, boat) in listOf(0 to true, DragonSlayerII.KEYS - 1 to true, DragonSlayerII.KEYS to false, DragonSlayerII.FORGE to false)) {
                    setVarbit(QUEST, quest)
                    server("ungael at quest $quest: the boat's talk $boat, its op3 always") { player ->
                        val torfinn = torfinn(checkNotNull(world), UNGAEL)
                        val claim = OpInterceptors.npc(player, torfinn, InteractionOp.Op1)
                        check((claim?.auditName == TRAVEL) == boat) { "ungael, quest $quest: claimed ${claim?.auditName}, want the travel's: $boat" }
                        val op3 = OpInterceptors.npc(player, torfinn, InteractionOp.Op3)?.auditName
                        check(op3 == TRAVEL) { "ungael, quest $quest: op3 is $op3, not the travel's" }
                    }
                }
            }
        ) {
            world = this
        }
    }

    private fun torfinn(scope: GameTestScope, near: CoordGrid): Npc {
        val found = scope.npcRepo.findAll(ZoneKey.from(near), 2).filter { it.type.internalName?.startsWith("torfinn") == true }.toList()
        check(found.size == 1) { "want one Torfinn near $near, found ${found.map { "${it.type.internalName} ${it.coords}" }}" }
        return found[0]
    }

    /**
     * The boat on Ungael's shore (ungael_boat, 6x2 at 2275,4032, shape 10, angle 2 in the map), as the engine reaches a loc:
     * the shore tiles beside it that reach it, and whether they walk from the crater's exit. Prints VORKATH-BOAT.
     */
    @Test
    fun GameTestState.`the boat on ungael's shore is reached on foot from the crater's exit`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val (walk, reach) = boatReach(flags, SAFE_LOGOUT)
        val walked = reach.filter { it in walk }
        println("VORKATH-BOAT walkable from $SAFE_LOGOUT: ${walk.size}, arrival ${Ds2Ungael.ARRIVAL in walk}; reach ${reach.sortedWith(compareBy({ it.z }, { it.x }))}; walked to ${walked.size}")
        assertTrue(Ds2Ungael.ARRIVAL in walk) { "the arrival isn't walkable from the crater's exit" }
        assertTrue(walked.isNotEmpty()) { "no shore tile walked to from the crater's exit reaches the boat: reach $reach" }
    }

    /** Torfinn at the docks: his Talk-to's offer, then Ungael's landing. */
    private fun PlaythroughBuilder.toUngael() {
        talk(TORFINN, at = TORFINN_AT, options = listOf("Take me to Ungael."))
        expectNear(UNGAEL, radius = 2, walkable = true)
    }

    /** The ice chunks' Climb-over, walked to from where the player stands; he spawns asleep. */
    private fun PlaythroughBuilder.climbIn() {
        locOp(CHUNKS, "Climb-over", near = CHUNKS_AT, radius = 0)
        expectNear(ENTRY_LAND, radius = 0, walkable = true)
    }

    private fun asleep(scope: GameTestScope): Npc {
        var boss: Npc? = null
        for (t in 1..SPAWN_TICKS) {
            boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }
            if (boss != null) break
            scope.advance()
        }
        val npc = checkNotNull(boss) { "he never came at $SPAWN" }
        check(npc.transmog?.internalName == VorkathScript.SLEEPING) { "he came awake: shown ${npc.transmog?.internalName}" }
        // A test world shows no npc to anyone (NoopNpcInfo): shown, as he is to the player in his crater.
        npc.infoProtocol = ShownNpcInfo
        return npc
    }

    /**
     * What a player who knows him does besides attacking (Wiki "Vorkath/Strategies"), by real clicks:
     * - The bomb "will land at the player's position when it was fired": a walk to a clean floor tile two or more off
     *   it, in the crossbow's reach of him, so the Attack click after it needs no walk.
     * - The acid: "walk during the acid special": a step each tick to a clean tile beside, so no fireball (aimed at the
     *   tile the player stood on) lands on them; no Attack click meanwhile.
     * - The zombified spawn: Crumble Undead on it, cast again until it is dead; no Attack click on him (he takes nothing).
     * His numbers are untouched; what he does is read from his fight only to see what a player sees.
     */
    internal class Dodge(
        private val scope: GameTestScope,
        private val boss: Npc,
        private val his: VorkathScript.Fight,
        private val floor: Set<CoordGrid>,
        /** Crumble Undead's spellbook component (CRUMBLE_UNDEAD). */
        private val crumble: ComponentType,
    ) {
        private var bombsSeen = his.bombsFired
        private var bombSteps = 0
        private var noTileForBomb = 0
        private var acidSteps = 0
        private var acidStuck = 0
        private var casts = 0
        private var stepTo: CoordGrid? = null
        private var stepTicks = 0
        /** Ticks he was up and the route held the Attack click on him, by why. */
        private val why = LinkedHashMap<String, Int>()

        fun story(): String =
            "antifire doses again $drunk; bombs ${his.bombsFired} (steps $bombSteps, no tile $noTileForBomb), acid steps $acidSteps (stuck $acidStuck), crumble casts $casts (landed ${landed.size}); " +
                "phase ${his.phase}; he at ${boss.coords} with ${boss.hitpoints}; player at ${scope.player.coords} with ${scope.player.hitpoints}; " +
                "no shot $why"

        /** Drinks a dose of the antifire by the inventory click; false: none left. */
        var antifire: () -> Boolean = { false }
        private var ticks = 0
        private var drunk = 0
        /** Each spawn a Crumble Undead landed on (CrumbleUndeadSpell's SpellHitEvent), and the tick it landed. */
        private val landed = java.util.IdentityHashMap<Npc, Int>()

        init {
            scope.eventBus.subscribeUnbound(SpellHitEvent::class.java) {
                val spawn = target as? Npc ?: return@subscribeUnbound
                if (spawn.type.internalName == VorkathScript.SPAWN && spell.id == objs.spell_crumble_undead.id) landed.putIfAbsent(spawn, ticks)
            }
        }

        fun react(npc: Npc): Boolean {
            val p = scope.player
            // Wiki: a landed Crumble Undead kills the spawn at once (its hit, a projectile's flight after the cast).
            for ((spawn, at) in landed) {
                check(!(spawn.isSlotAssigned && spawn.hitpoints > 0 && ticks - at > CRUMBLE_FLIGHT)) {
                    "a landed Crumble Undead left the spawn ${spawn.hitpoints} ${ticks - at} ticks on; ${story()}"
                }
            }
            // The extended super antifire lasts six minutes: a dose again before it runs out, between his attacks.
            if (++ticks % ANTIFIRE_AGAIN == 0) {
                if (antifire()) drunk++
                return hold("antifire")
            }
            when (his.phase) {
                VorkathScript.Phase.Acid -> return acid()
                VorkathScript.Phase.Zombie -> return spawn()
                VorkathScript.Phase.None -> Unit
            }
            if (his.bombsFired > bombsSeen) {
                bombsSeen = his.bombsFired
                val at = his.bombs.lastOrNull()?.second ?: p.coords
                val out = pick { it.chebyshevDistance(at) >= 2 }
                if (out != null) {
                    bombSteps++
                    if (walk(out)) return hold("bomb")
                } else {
                    noTileForBomb++
                }
            }
            if (pending()) return hold("walking")
            return false
        }

        /** A step to a clean tile beside, every tick: the most clean tiles round it first, so the walk isn't boxed in. */
        private fun acid(): Boolean {
            val p = scope.player
            stepTo = null
            val clean = { c: CoordGrid -> c in floor && c !in his.acid && !underHim(c) }
            val next =
                NEIGHBOURS.map { (dx, dz) -> p.coords.translate(dx, dz) }
                    .filter(clean)
                    .maxByOrNull { c -> NEIGHBOURS.count { (dx, dz) -> clean(c.translate(dx, dz)) } }
            if (next == null) {
                acidStuck++
                return hold("acid")
            }
            acidSteps++
            with(scope) { p.moveGameClick(next) }
            return hold("acid")
        }

        /** The tick of the last Crumble Undead cast on each spawn. */
        private val castAt = java.util.IdentityHashMap<Npc, Int>()

        /**
         * Crumble Undead on the spawn while it lives (the player is frozen meanwhile): once a spawn, whatever the player
         * was doing (the Attack on him still runs when the spawn comes), and again only if it didn't land.
         */
        private fun spawn(): Boolean {
            val p = scope.player
            val spawn = his.spawn?.takeIf { it.isSlotAssigned && it.hitpoints > 0 } ?: return hold("spawn")
            val last = castAt[spawn]
            val again = last != null && spawn !in landed && ticks - last > RECAST_TICKS
            if ((last == null || again) && !p.isDelayed) {
                spawn.infoProtocol = ShownNpcInfo
                casts++
                castAt[spawn] = ticks
                with(scope) { p.castOnNpc(spawn, crumble) }
            }
            return hold("spawn")
        }

        /** A spawn is up: eat above what its blast can take (Wiki: up to 60), and never later than [EAT_BELOW]. */
        fun eatBelow(): Int? =
            if (his.spawn?.let { it.isSlotAssigned && it.hitpoints > 0 } == true) maxOf(SPAWN_BLAST_MAX + 1, EAT_BELOW) else null

        /** The clean floor tile nearest the player that passes [also], in the crossbow's reach of him first. */
        private fun pick(also: (CoordGrid) -> Boolean): CoordGrid? {
            val p = scope.player.coords
            val free = floor.filter { it !in his.acid && !underHim(it) && also(it) }
            val order = compareBy<CoordGrid>({ it.chebyshevDistance(p) }, { gap(it) })
            return free.filter { gap(it) <= reach() }.minWithOrNull(order) ?: free.minWithOrNull(order)
        }

        private fun hold(reason: String): Boolean {
            why.merge(reason, 1, Int::plus)
            return true
        }

        private fun pending(): Boolean {
            val going = stepTo ?: return false
            if (scope.player.coords != going && ++stepTicks <= STEP_TICKS) return true
            stepTo = null
            return false
        }

        private fun walk(to: CoordGrid): Boolean {
            val p = scope.player
            if (p.coords == to) return false
            with(scope) { p.moveGameClick(to) }
            stepTo = to
            stepTicks = 0
            return true
        }

        private fun underHim(t: CoordGrid): Boolean =
            t.x in boss.coords.x until boss.coords.x + boss.size && t.z in boss.coords.z until boss.coords.z + boss.size

        /** Tiles between [t] and his body. */
        private fun gap(t: CoordGrid): Int {
            val dx = maxOf(boss.coords.x - t.x, t.x - (boss.coords.x + boss.size - 1), 0)
            val dz = maxOf(boss.coords.z - t.z, t.z - (boss.coords.z + boss.size - 1), 0)
            return maxOf(dx, dz)
        }

        /** The worn weapon's attack range (its attackrange param, as PlayerCommons reads it). */
        private fun reach(): Int {
            val weapon = scope.player.worn[Wearpos.RightHand.slot] ?: return 1
            return scope.objTypes[weapon].param(params.attackrange)
        }

        companion object {
            val NEIGHBOURS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
            const val CRUMBLE_UNDEAD = "magic_spellbook:crumble_undead"
            /** A walk across the crater, then back to attacking. */
            const val STEP_TICKS = 8
            /** Its 600 ticks, less the walk in and room (our estimate). */
            const val ANTIFIRE_AGAIN = 500
            /** Crumble Undead's flight across the crater and its hit's landing, with room. */
            const val CRUMBLE_FLIGHT = 6
            /** A cast that hasn't landed by then missed (its flight, and the cast's own delay). */
            const val RECAST_TICKS = CRUMBLE_FLIGHT + 2
            /** Wiki: the spawn's blast "can deal up to 60 damage" (VorkathScript.EXPLOSION_MAX). */
            const val SPAWN_BLAST_MAX = VorkathScript.EXPLOSION_MAX
        }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    internal companion object {
        /** Dragon Slayer II's Vorkath on his spawn, shown. */
        internal fun questVorkath(scope: GameTestScope): Npc {
            var found: Npc? = null
            for (t in 1..SPAWN_TICKS) {
                found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == VorkathScript.QUEST_MAIN && it.isSlotAssigned }
                if (found != null) break
                scope.advance()
            }
            val npc = checkNotNull(found) { "the quest's Vorkath never came at $SPAWN" }
            npc.infoProtocol = ShownNpcInfo
            return npc
        }

        /**
         * Dragon Slayer II's Vorkath, awake as the player comes in, killed as the boss is in the route test ([Dodge],
         * [RealFight], the same [KIT]): what came of it, with the specials he used.
         */
        /**
         * From [from] on [flags]: the tiles walked to (cardinal steps, within [BOAT_FILL]) and the tiles around the boat
         * that reach it as the engine reaches a loc.
         */
        internal fun boatReach(flags: CollisionFlagMap, from: CoordGrid): Pair<Set<CoordGrid>, List<CoordGrid>> {
            val steps = StepValidator(flags)
            val walk = hashSetOf(from)
            val queue = ArrayDeque(listOf(from))
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                for ((dx, dz) in listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)) {
                    val next = at.translate(dx, dz)
                    if (next in walk || next.chebyshevDistance(from) > BOAT_FILL) continue
                    if (!flags.isZoneAllocated(next.x, next.z, 0) || !steps.canTravel(0, at.x, at.z, dx, dz)) continue
                    walk += next
                    queue += next
                }
            }
            val ring =
                (BOAT_AT.x - 1..BOAT_AT.x + BOAT_W).flatMap { x -> (BOAT_AT.z - 1..BOAT_AT.z + BOAT_L).map { z -> CoordGrid(x, z, 0) } }
                    .filter { it.x !in BOAT_AT.x until BOAT_AT.x + BOAT_W || it.z !in BOAT_AT.z until BOAT_AT.z + BOAT_L }
            val reach = ring.filter { ReachStrategy.reached(flags, 0, it.x, it.z, BOAT_AT.x, BOAT_AT.z, BOAT_W, BOAT_L, srcSize = 1, locAngle = BOAT_ANGLE, locShape = BOAT_SHAPE) }
            return walk to reach
        }

        internal fun fightQuestVorkath(scope: GameTestScope, floor: Set<CoordGrid>, crumble: ComponentType): String {
            val npc = questVorkath(scope)
            val script = checkNotNull(VorkathScript.live) { "his script isn't running" }
            val his = checkNotNull(script.fightOf(npc)) { "he isn't awake: no fight of his" }
            val dodge = Dodge(scope, npc, his, floor, crumble)
            val specials = LinkedHashSet<VorkathScript.Phase>()
            val fight =
                RealFight(
                    scope,
                    food = KIT.gear.food,
                    safe = { his.phase == VorkathScript.Phase.Zombie },
                    react = { n ->
                        if (his.phase != VorkathScript.Phase.None) specials += his.phase
                        dodge.react(n)
                    },
                    eatBelow = EAT_BELOW,
                    eatBelowNow = { dodge.eatBelow() },
                    venomCure = VENOM_CURE,
                ) { "VORKATH-QUEST ${dodge.story()}" }
            dodge.antifire = {
                val dose = (1..4).map { "${it}dose4antidragon" }.firstOrNull(fight::holds)
                if (dose != null) fight.held(dose, "Drink")
                dose != null
            }
            try {
                fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
            } finally {
                println("VORKATH-QUEST-FIGHT ${fight.result}; specials $specials; venom cures drunk ${fight.cures}; ${dodge.story()}")
            }
            return "${fight.result}; specials $specials; ${dodge.story()}"
        }

        /** The crater floor: every tile of specs/vorkath.toml's area the map lets a player stand on. */
        internal fun walkableFloor(map: CollisionFlagMap): Set<CoordGrid> {
            val out = HashSet<CoordGrid>()
            for (x in CRATER_X) for (z in CRATER_Z) {
                val c = CoordGrid(x, z, 0)
                if (!map.isWalkBlocked(c)) out += c
            }
            check(out.size >= MIN_FLOOR) { "only ${out.size} tiles of his crater's floor are walkable" }
            return out
        }

        /**
         * Wiki "Vorkath/Strategies": ranged with "a crossbow with a dragonfire protection shield (such as the
         * dragonfire ward)" and Protect from Missiles; "the dragon hunter crossbow" and ruby dragon bolts (e); a super
         * antifire; Crumble Undead (the Standard spellbook, its runes) for the spawn. The end game ranged set with the
         * ward in the shield slot; food and doses fill the pack (our estimate of a trip).
         */
        val GEAR =
            CombatGear(
                "end game ranged, crossbow and ward",
                CombatStats.END_GAME,
                weapon = "dragonhunter_xbow",
                ammo = "dragon_bolts_enchanted_ruby",
                armour =
                    listOf(
                        "masori_mask_fortified", "masori_body_fortified", "masori_chaps_fortified", "zaryte_vambraces", "pegasian_boots",
                        "zenyte_necklace_enchanted", "ranger_ring", "dragonfire_ward",
                    ),
                food = "anglerfish",
            )
        val KIT =
            FightKit(
                GEAR,
                "Wiki, Vorkath/Strategies: the dragon hunter crossbow and dragonfire ward, Protect from Missiles, a super antifire, Crumble Undead (supplies an estimate)",
                // 28 slots: the set's 3 anglerfish and these 16, 3 prayer potions, 2 anti-venoms, the antifire, 3 runes.
                food = 16,
                pray = "protect_from_missiles",
                restores = 3,
            )

        /** Strategies: "Extended super antifire". */
        const val ANTIFIRE = "4dose4antidragon"
        const val ANTIFIRES = 1
        /** Venom: "Anti-venom+", two, by the inventory click when venomed. */
        const val VENOM_CURE = "antivenom+"
        const val VENOM_CURE_POTIONS = 2
        /** Crumble Undead: 2 air, 2 earth, 1 chaos a cast (runes never run out in a RealFight). */
        val CRUMBLE_RUNES = listOf("airrune" to 100, "earthrune" to 100, "chaosrune" to 50)
        /** com_mode's value for a crossbow's second stance (Rapid). */
        const val RAPID = 1
        /**
         * Our estimate: an anglerfish heals 20 or more, his largest plain hit under the prayer is 32 (melee) or 30; below 65
         * two of those in a row before the next bite still leave the player standing (50 let one kill fall to 13).
         */
        const val EAT_BELOW = 65

        const val TORFINN = "torfinn_rellekka"
        /** The boss toolkit's travel claim for his spec (BossTravel). */
        const val TRAVEL = "boss travel: vorkath"
        /** Every special of specs/vorkath.toml: each must happen in the kill. */
        val SPECIALS = setOf("dragonfire", "venom_dragonfire", "corrupting_dragonfire", "bomb", "zombie", "acid")
        /** The quest's varbits the travel rows and the quest's claim on the chunks read. */
        const val FREM = "ds2_frem"
        const val QUEST = "ds2"
        const val CHUNKS = "ungael_crater_entrance"
        const val BOAT = "ungael_boat"
        /** Noted: Feature.NotedDrops is on by default (PlayerFeatures), as for every player on the server. */
        const val BONES = "cert_dragon_bones_superior"
        /** Torfinn's world spawn on the docks; the player stands beside him. */
        val TORFINN_AT = CoordGrid(2641, 3697, 0)
        val RELLEKKA = CoordGrid(2641, 3696, 0)
        /** dragonslayer2/Ds2Ungael's landing; the boat (map loc ungael_boat). */
        val UNGAEL = CoordGrid(2278, 4034, 0)
        val BOAT_AT = CoordGrid(2275, 4032, 0)
        /** The boat in the map: 6x2, shape 10, angle 2 (cache loc 31989, square 35_63). */
        const val BOAT_W = 6
        const val BOAT_L = 2
        const val BOAT_SHAPE = 10
        const val BOAT_ANGLE = 2
        const val BOAT_FILL = 40
        /** specs/vorkath.toml [arena]: the chunks, the landing inside, the safe logout outside, his spawn. */
        val CHUNKS_AT = CoordGrid(2272, 4053, 0)
        val ENTRY_LAND = CoordGrid(2272, 4054, 0)
        /** Health taken off the quest's Vorkath before he is left, so his return at full health shows. */
        const val HURT = 100
        val SAFE_LOGOUT = CoordGrid(2272, 4052, 0)
        val SPAWN = CoordGrid(2269, 4062, 0)
        val CRATER_X = 2261..2283
        val CRATER_Z = 4054..4076
        const val FLOOR_RADIUS = 8
        /** Most of the 23x23: the crater is walled but for its floor. */
        const val MIN_FLOOR = 300

        const val SPAWN_TICKS = 10
        /** The walk from the chunks to him, and his waking. */
        const val WAKE_TICKS = 20
        /** His 750 health at a crossbow's pace through his specials, with room (the antifire lasts 600). */
        const val MAX_TICKS = 1000
        const val DEATH_TICKS = 20
        const val RESPAWN_TICKS = 20
    }

    /** In specs/vorkath.toml's area. */
    private fun inCrater(c: CoordGrid): Boolean = c.level == 0 && c.x in CRATER_X && c.z in CRATER_Z
}

/** multiway.json's area for his crater (specs/vorkath.toml [arena]). */
internal const val VORKATH_MULTI = "Vorkath"

/**
 * Marks multiway.json's area for his crater ([MultiwayJson]) tile by tile in the test world's area index, as the live
 * boot does from the cache (as ZulrahMultiwayScript: a tile that holds exactly multiway is left, anything else fails).
 */
class VorkathMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val id = listOf(areas.multiway.id.toShort())
        val found = ShortArrayList()
        for (tile in MultiwayJson.tiles(MultiwayJson.box(VORKATH_MULTI))) {
            found.clear()
            index.putAreas(tile, found)
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "tile $tile already has areas $found" }
            index.registerAll(tile, id.iterator())
        }
        indexed = index
    }

    companion object {
        @Volatile private var indexed: AreaIndex? = null

        /** [at] is multiway in the test world's area index, as the combat scripts read it. */
        fun multi(at: CoordGrid): Boolean {
            val found = ShortArrayList()
            checkNotNull(indexed) { "VorkathMultiwayScript didn't start" }.putAreas(at, found)
            return found.any { it.toInt() == areas.multiway.id }
        }
    }
}
