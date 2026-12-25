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
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.araxxor.AraxxorBrood
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Araxxor on the real map with every live script (bosses specs/araxxor.toml, araxxor/Araxxor.kt): from the surface by
 * the Morytania Spider Cave's entrance, on foot through the cave to the boss tunnel, whose Squeeze-through lands in his
 * chamber, where the arena spawns him (on_entry) at his spawn with his nine eggs. He is killed as a player kills him
 * ([RealFight]: Attack clicked, Protect from Melee kept on with potions, food below half health, nothing refilled), his
 * kill counts and nothing he summoned is left. Out by the chamber's tunnel and the cave's exit to the surface.
 * His chamber is multi-combat ([ARAXXOR_MULTI], multiway.json, marked by [AraxxorMultiwayScript]); the tile past the chamber's
 * tunnel, in the cave, is not. Prints ARAXXOR-ROUTE-FIGHT with the kill's ticks, food, doses and lowest health.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class AraxxorStrictRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the surface into his chamber, a real kill, and back out`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, AraxxorMultiwayScript::class, ChildInjectorProbe::class) {
                // specs/araxxor.toml requires: Priest in Peril (Morytania); his npc's Slayer 92.
                completeOtherQuest(PRIEST_IN_PERIL)
                setVarp("option_nodef", 1)
                // The kit before the first server step: the strict warm-up relog then logs its untradeable items in the
                // collection log, so the later relogs find the counts already up (CollectionLogScript at login).
                // The kit's one collection-log item (the infernal cape, untradeable) comes before its first Wear, whose check
                // is the first server step: the warm-up relog counts it there. The kit then gives it again (worn; this one
                // stays in the pack: 28 slots with the food and doses).
                give("infernal_cape")
                with(KIT) { pack() }
                server("the boss as the Wiki has him, no prayer flicked for the player, Slayer 92") { player ->
                    with(checkNotNull(world)) {
                        player.setBossDifficulty(BossDifficulty.Normal)
                        player.setBossAutoPrayer(false)
                        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
                        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
                    }
                }
                standAt(SURFACE_LAND, teleport = true)
                locOp(CAVE_ENTRY, "Enter", near = CAVE_ENTRY_AT, radius = 2)
                expectNear(CAVE_LAND, radius = 1, walkable = true)
                // The boss tunnel's Enter form is a stand-in (specs/araxxor.toml), placed where its zone is loaded.
                preloadZone(BOSS_TUNNEL, radius = 2)
                relog()
                locOp(BOSS_TUNNEL_OP, "Squeeze-through", near = BOSS_TUNNEL, radius = 0)
                expectNear(ENTRY_LAND, radius = 0, walkable = true)
                // Live a player sees him (and he hunts) only within 15 tiles; the landing is 17 off, so two steps in first.
                standAt(APPROACH)
                server("he is killed as a player kills him, and nothing he summoned is left") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == ARAXXOR }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "he never came at $SPAWN" }
                    // A test world shows no npc to anyone (NoopNpcInfo), and an unseen npc never hunts: shown, as the
                    // player within 15 tiles sees him live.
                    check(npc.coords.chebyshevDistance(player.coords) <= VIEW_TILES) { "player at ${player.coords} is out of view of ${npc.coords}" }
                    npc.infoProtocol = ShownNpcInfo
                    assertEquals(SPAWN, npc.coords, "his spawn")
                    assertEquals(npc.type.hitpoints, npc.hitpoints, "his hitpoints before the fight")
                    for (tile in listOf(SPAWN, ENTRY_LAND, APPROACH, player.coords)) {
                        assertTrue(AraxxorMultiwayScript.multi(tile)) { "$tile in his chamber is not multi-combat" }
                    }
                    assertTrue(!AraxxorMultiwayScript.multi(EXIT_LAND)) { "$EXIT_LAND in the cave is multi-combat" }
                    // A stretch from afar first (Strategies: "Magic or ranged attacks will be used if the player is more than
                    // two tiles away from him"): he is aggressive (infobox), so the player waits by the tunnel until his
                    // ranged drains Defence or his magic drains Prayer (9% each).
                    val defence = player.stat(stats.defence)
                    val prayer = player.stat(stats.prayer)
                    var far = 0
                    while (player.stat(stats.defence) == defence && player.stat(stats.prayer) == prayer && far < FAR_TICKS) {
                        scope.advance()
                        far++
                    }
                    check(far < FAR_TICKS) {
                        "no drain from afar in $FAR_TICKS ticks: player at ${player.coords}, he at ${npc.coords}; " +
                            "huntMode=${npc.huntMode} huntRange=${npc.huntRange} seen=${npc.isAnyoneNear()} " +
                            "interaction=${npc.interaction} huntPlayer=${npc.huntPlayer}"
                    }
                    println("ARAXXOR-ROUTE-AFAR $far ticks: defence $defence -> ${player.stat(stats.defence)}, prayer $prayer -> ${player.stat(stats.prayer)}")
                    val fight = RealFight(scope, food = KIT.gear.food)
                    fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    var waited = 0
                    while (AraxxorBrood.summoned(npc).isNotEmpty() && waited++ < DEATH_TICKS) scope.advance()
                    val left = AraxxorBrood.summoned(npc)
                    check(left.isEmpty()) { "left after his death: ${left.map { "${it.type.internalName}@${it.coords}" }}" }
                    fought = "${fight.result}; $KIT"
                    println("ARAXXOR-ROUTE-FIGHT ${fight.result}; $KIT")
                }
                locOp(CHAMBER_TUNNEL_OP, "Squeeze-through", near = CHAMBER_TUNNEL, radius = 0)
                expectNear(EXIT_LAND, radius = 0, walkable = true)
                locOp(CAVE_EXIT, "Exit", near = CAVE_EXIT_AT, radius = 2)
                expectNear(SURFACE_LAND, radius = 1, walkable = true)
            }
        ) {
            world = this
        }
        println("ARAXXOR-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** Seen by a player, as live within 15 tiles: the hunt runs only for an npc someone sees. */
    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /** His npc (araxxor/Araxxor.kt MAIN). */
        const val ARAXXOR = "araxxor"

        /**
         * Wiki "Araxxor/Strategies": "Melee is the recommended combat style"; the end game set (99s, Protect from Melee
         * "significantly" cuts his melee). Food and doses: an estimate of a normal trip.
         */
        val KIT =
            FightKit(
                CombatGear.END_GAME_MELEE,
                "Wiki, Araxxor/Strategies: melee with Protect from Melee; the end game set is 99 (supplies an estimate)",
                food = 18,
                pray = "protect_from_melee",
                restores = 6,
            )

        const val SLAYER_LEVEL = 92

        /** loc_transports.tsv: the cave's entrance (araxyte_cave_entry, 3657,3407) and exit, and their landings. */
        const val CAVE_ENTRY = "araxyte_cave_entry"
        const val CAVE_EXIT = "araxyte_cave_exit"
        val CAVE_ENTRY_AT = CoordGrid(3657, 3407, 0)
        val CAVE_LAND = CoordGrid(3679, 9797, 0)
        val CAVE_EXIT_AT = CoordGrid(3678, 9795, 0)
        val SURFACE_LAND = CoordGrid(3658, 3407, 0)

        /** specs/araxxor.toml [arena]: the boss tunnel and the chamber's tunnel (stand-ins), their lands, his spawn. */
        const val BOSS_TUNNEL_OP = "araxxor_boss_tunnel_op"
        const val CHAMBER_TUNNEL_OP = "araxxor_cave_outer_tunnel_op_4"
        val BOSS_TUNNEL = CoordGrid(3655, 9814, 0)
        val CHAMBER_TUNNEL = CoordGrid(3648, 9814, 0)
        val ENTRY_LAND = CoordGrid(3647, 9814, 0)
        /** Two steps in from the landing: 14 tiles from his south-west tile, inside a player's 15-tile view of npcs. */
        val APPROACH = CoordGrid(3644, 9814, 0)
        const val VIEW_TILES = 15
        val EXIT_LAND = CoordGrid(3658, 9814, 0)
        val SPAWN = CoordGrid(3630, 9813, 0)

        const val SPAWN_TICKS = 10
        /** His walk into range and a few of his far attacks (6 ticks each), with room. */
        const val FAR_TICKS = 60
        /** His 1020 health at a rapier's pace, with room to spare. */
        const val MAX_TICKS = 3000
        /** His death sequence, then the fight's end clears what he summoned. */
        const val DEATH_TICKS = 20
    }
}

/** multiway.json's area for his chamber's floor (specs/araxxor.toml [arena]). */
internal const val ARAXXOR_MULTI = "Araxxor (estimate: Araxxor/Strategies)"

/**
 * Marks multiway.json's area for his chamber ([MultiwayJson]) tile by tile in the test world's area index, as the live
 * boot does from the cache (test worlds from GameTestScope get an empty index; a tile that holds exactly multiway is
 * left, anything else fails); [multi] reads it back as the combat scripts do (AreaIndex, no zone-wide marks).
 */
class AraxxorMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val id = listOf(areas.multiway.id.toShort())
        val found = ShortArrayList()
        for (tile in MultiwayJson.tiles(MultiwayJson.box(ARAXXOR_MULTI))) {
            found.clear()
            index.putAreas(tile, found)
            // Exactly multiway already (the base test world, from the installed cache): the index takes each key once.
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "tile $tile already has areas $found" }
            index.registerAll(tile, id.iterator())
        }
        indexed = index
    }

    companion object {
        @Volatile private var indexed: AreaIndex? = null

        fun multi(at: CoordGrid): Boolean {
            val found = ShortArrayList()
            checkNotNull(indexed) { "AraxxorMultiwayScript didn't start" }.putAreas(at, found)
            return found.any { it.toInt() == areas.multiway.id }
        }
    }
}
