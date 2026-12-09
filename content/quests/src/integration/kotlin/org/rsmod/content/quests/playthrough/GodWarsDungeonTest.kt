package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deathplateau.DeathPlateau
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.godwars.GodWarsDungeon
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.BANDOS_INSIDE
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.BANDOS_OUTSIDE
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.BOULDER
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.BOULDER_NORTH
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.BOULDER_SOUTH
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.CRACK_NORTH_LAND
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.CRACK_SOUTH
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.CRACK_SOUTH_LAND
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.EYRIE_INSIDE
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.EYRIE_OUTSIDE
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.HOLE
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.KNIGHT
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.MAIN_BANK
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.PILLAR
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ROCK1_BOTTOM
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ROCK1_TOP
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ROCK2_BOTTOM
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ROCK2_TOP
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ROPE_BOTTOM
import org.rsmod.content.quests.godwars.GodWarsDungeon.Companion.ZAMORAK_BANK
import org.rsmod.content.quests.godwars.GodWarsTolerance
import org.rsmod.content.quests.trollstronghold.TrollStronghold
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.map.CoordGrid

/**
 * The God Wars Dungeon's way in and its wings (GodWarsDungeon): the walk from Burthorpe past
 * Trollheim to the hole on the real map (strict mode), Sir Gerry and the rope, each wing's gate,
 * the generals' doors (no kill count) and the god-item tolerance.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GodWarsDungeonTest {
    /** Manager 12-08: "the whole route from Burthorpe ... to the hole must actually be traversable". */
    @Test
    fun GameTestState.`burthorpe to the god wars dungeon on foot`() {
        PlaythroughMode.reset()
        PlaythroughMode.strict = true
        try {
            runPlaythrough(
                playthrough(TROLL_STRONGHOLD, TrollStronghold::class, DeathPlateau::class, GodWarsDungeon::class) {
                    forceState(TROLL_STRONGHOLD.complete)
                    completeOtherQuest(DEATH_PLATEAU)
                    setLevel("strength", 60)
                    // Troll Stronghold's own requirement for the climbing rocks (Wiki: Agility 15, with
                    // climbing boots). The walk used to skip them via Trollheim Teleport, which now
                    // needs Eadgar's Ruse (unlock gates; diag/skilling-gates-gwd).
                    setLevel("agility", 15)
                    give("death_climbingboots")
                    wear("death_climbingboots")
                    give("rope")
                    standAt(BURTHORPE, teleport = true)
                    locOp("godwars_entrance_boulder_moverock01", "Move", near = BOULDER, radius = 1)
                    expectNear(BOULDER_NORTH, radius = 1)
                    talk("godwars_paladin_multi", at = KNIGHT)
                    expectCarrying("godwars_knights_scroll_closed")
                    expectVarbit("godwars_palladin2", 1)
                    locOp("godwars_entrance_multi", "Tie-rope", near = HOLE, radius = 1)
                    expectVarbit("godwars_entrance_rope", 1)
                    expectNotCarrying("rope")
                    locOp("godwars_entrance_multi", "Climb-down", near = HOLE, radius = 1)
                    expectNear(ROPE_BOTTOM, radius = 2, walkable = true)
                }
            )
        } finally {
            PlaythroughMode.reset()
        }
    }

    /** Unlock gate (Wiki; Ryan 12-08): the boulder and the crack both open once Dad is beaten. */
    @Test
    fun GameTestState.`the boulder stays put until dad is beaten`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, TrollStronghold::class, GodWarsDungeon::class) {
                setLevel("strength", 60)
                forceState(TrollStronghold.STARTED)
                standAt(BOULDER_SOUTH, teleport = true)
                locOp("godwars_entrance_boulder_moverock01", "Move", near = BOULDER, radius = 1)
                expectMessage("You need to beat Dad in Troll Stronghold to get past here.")
                expectNear(BOULDER_SOUTH, radius = 1)
                forceState(TrollStronghold.DAD)
                locOp("godwars_entrance_boulder_moverock01", "Move", near = BOULDER, radius = 1)
                expectNear(BOULDER_NORTH, radius = 1)
            }
        )

    @Test
    fun GameTestState.`the crack is shut until dad is beaten`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, TrollStronghold::class, GodWarsDungeon::class) {
                setLevel("agility", 60)
                forceState(TrollStronghold.STARTED)
                standAt(CRACK_SOUTH_LAND, teleport = true)
                locOp("godwars_little_hole", "Crawl-through", near = CRACK_SOUTH, radius = 1)
                expectMessage("You need to beat Dad in Troll Stronghold to get past here.")
                expectNear(CRACK_SOUTH_LAND, radius = 1)
                forceState(TrollStronghold.DAD)
                locOp("godwars_little_hole", "Crawl-through", near = CRACK_SOUTH, radius = 1)
                expectNear(CRACK_NORTH_LAND, radius = 1)
            }
        )

    @Test
    fun GameTestState.`the hole needs sir gerry first`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, GodWarsDungeon::class) {
                forceState(TROLL_STRONGHOLD.complete)
                give("rope")
                standAt(HOLE.translate(-1, 0), teleport = true)
                locOp("godwars_entrance_multi", "Tie-rope", near = HOLE, radius = 1, expectDialogue = true)
                expectVarbit("godwars_entrance_rope", 0)
                expectCarrying("rope")
            }
        )

    @Test
    fun GameTestState.`the four wings and the generals' doors`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, GodWarsDungeon::class) {
                forceState(TROLL_STRONGHOLD.complete)
                for (stat in listOf("strength", "agility", "ranged", "hitpoints", "prayer")) setLevel(stat, 70)
                give("hammer")
                give("rope", 2)
                give("xbows_crossbow_bronze")
                give("xbows_grapple_tip_bolt_mithril_rope")
                wear("xbows_crossbow_bronze")
                wear("xbows_grapple_tip_bolt_mithril_rope")
                // Bandos: the gong door (70 Strength + hammer), then Graardor's door, no kill count.
                standAt(BANDOS_OUTSIDE, teleport = true)
                locOp("godwars_icecave_bandos_door", "Open", near = BANDOS_DOOR, radius = 1, from = BANDOS_OUTSIDE)
                expectNear(BANDOS_INSIDE, radius = 0)
                standAt(BANDOS_CHAMBER_OUT, teleport = true)
                locOp("godwars_dungeon_door_bandos", "Open", near = BANDOS_CHAMBER_DOOR, radius = 1, from = BANDOS_CHAMBER_OUT)
                expectNear(BANDOS_CHAMBER_IN, radius = 0)
                locOp("godwars_dungeon_bandos_altar01", "Teleport", near = BANDOS_ALTAR, radius = 2)
                expectNear(BANDOS_CHAMBER_OUT, radius = 0)
                // Armadyl: grapple across and back.
                // Clicked from the north ledge itself (the River Lum / Catherby grapple tests' from=):
                // the pillar is across the chasm, 9 tiles off, so only the ap reach fires it.
                standAt(EYRIE_OUTSIDE, teleport = true)
                locOp("godwars_grapple_pillar", "Grapple", near = PILLAR, radius = 10, from = EYRIE_OUTSIDE)
                idle(3) // the grapple fires, then 2 ticks to the far side
                server("grappled across to the eyrie") { player ->
                    check(player.coords == EYRIE_INSIDE) { "grapple didn't fire from the ledge: at ${player.coords}" }
                }
                // Saradomin: tie both ropes, climb down both rocks.
                standAt(ROCK1_TOP, teleport = true)
                locOp("godwars_rock_rope_multi1", "Tie-rope", near = ROCK1, radius = 1, from = ROCK1_TOP)
                expectVarbit("godwars_saradomin_rope1", 1)
                locOp("godwars_rock_rope_multi1", "Climb-down", near = ROCK1, radius = 1, from = ROCK1_TOP)
                expectNear(ROCK1_BOTTOM, radius = 0)
                standAt(ROCK2_TOP, teleport = true)
                locOp("godwars_rock_rope_multi2", "Tie-rope", near = ROCK2, radius = 1, from = ROCK2_TOP)
                locOp("godwars_rock_rope_multi2", "Climb-down", near = ROCK2, radius = 1, from = ROCK2_TOP)
                expectNear(ROCK2_BOTTOM, radius = 0)
                expectNotCarrying("rope")
                // Zamorak: the ice bridge drains prayer.
                standAt(MAIN_BANK, teleport = true)
                locOp("godwars_bridge_clickzone", "Climb-off", near = BRIDGE_SOUTH, radius = 1, from = MAIN_BANK)
                expectNear(ZAMORAK_BANK, radius = 0)
                expectMessage("Dripping, you climb out of the water.")
            }
        )

    @Test
    fun GameTestState.`the pillar refuses a grapple without the crossbow`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, GodWarsDungeon::class) {
                forceState(TROLL_STRONGHOLD.complete)
                setLevel("ranged", 70)
                give("xbows_grapple_tip_bolt_mithril_rope")
                wear("xbows_grapple_tip_bolt_mithril_rope")
                standAt(EYRIE_OUTSIDE, teleport = true)
                locOp("godwars_grapple_pillar", "Grapple", near = PILLAR, radius = 10, from = EYRIE_OUTSIDE)
                idle(3)
                expectMessage("You need a crossbow and a mith grapple equipped to grapple across.")
                server("still on the ledge") { player ->
                    check(player.coords.z > PILLAR.z) { "crossed without a crossbow: at ${player.coords}" }
                }
            }
        )

    @Test
    fun GameTestState.`the gong door refuses 69 strength`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, GodWarsDungeon::class) {
                forceState(TROLL_STRONGHOLD.complete)
                setLevel("strength", 69)
                give("hammer")
                standAt(BANDOS_OUTSIDE, teleport = true)
                locOp("godwars_icecave_bandos_door", "Open", near = BANDOS_DOOR, radius = 1, from = BANDOS_OUTSIDE)
                // Refused: still outside; the door's own tile is outside its wall (CI 48157777568).
                expectNear(BANDOS_OUTSIDE, radius = 1)
                server("not through the door") { player ->
                    check(player.coords.x > BANDOS_INSIDE.x) { "went through at 69 Strength: ${player.coords}" }
                }
            }
        )

    @Test
    fun GameTestState.`a god item stops that god's followers hunting`() =
        runPlaythrough(
            playthrough(TROLL_STRONGHOLD, GodWarsDungeon::class) {
                forceState(TROLL_STRONGHOLD.complete)
                standAt(ROPE_BOTTOM, teleport = true)
                server("no bandos item: hunted") { player ->
                    check(!NpcHuntRules.vetoed(npcId("godwars_spiritual_bandos_warrior"), player))
                }
                setLevel("defence", 65) // Wiki: the chestplate needs 65 Defence (worn=0 without, CI 48157777568)
                give("bandos_chestplate")
                wear("bandos_chestplate")
                server("bandos item: bandos followers leave the player alone, zamorak's don't") { player ->
                    val warrior = npcId("godwars_spiritual_bandos_warrior")
                    val why = "worn=${GodWarsTolerance.wornCount(player, "bandos")} god(warrior $warrior)=${GodWarsTolerance.godOf(warrior)}"
                    check(GodWarsTolerance.wornCount(player, "bandos") == 1) { "chestplate not counted: $why" }
                    check(NpcHuntRules.vetoed(warrior, player)) { "bandos spiritual warrior still hunts: $why" }
                    check(NpcHuntRules.vetoed(npcId("godwars_ancient_ork1"), player)) { "ork still hunts: $why" }
                    check(!NpcHuntRules.vetoed(npcId("godwars_spiritual_zamorak_warrior"), player)) { "zamorak's vetoed too: $why" }
                    check(!NpcHuntRules.vetoed(npcId("godwars_bandos_avatar"), player)) { "the general stays aggressive" }
                }
            }
        )

    private fun npcId(name: String): Int =
        checkNotNull(TestNpcIds.byName[name]) { "npc $name not in npc.sym" }

    private object TestNpcIds {
        val byName: Map<String, Int> by lazy {
            val sym = java.io.File(".data/symbols/npc.sym")
            sym.readLines().mapNotNull { line ->
                val p = line.trimEnd('\r').split('\t')
                if (p.size == 2 && p[0].all(Char::isDigit)) p[1] to p[0].toInt() else null
            }.toMap()
        }
    }

    private companion object {
        /** Burthorpe, by the castle's south-west corner (Wiki map). */
        val BURTHORPE = CoordGrid(2899, 3544, 0)
        val BANDOS_DOOR = CoordGrid(2851, 5333, 2)
        val BANDOS_CHAMBER_DOOR = CoordGrid(2863, 5354, 2)
        val BANDOS_CHAMBER_OUT = CoordGrid(2862, 5354, 2)
        val BANDOS_CHAMBER_IN = CoordGrid(2864, 5354, 2)
        val BANDOS_ALTAR = CoordGrid(2869, 5370, 2)
        val ROCK1 = CoordGrid(2913, 5300, 2)
        val ROCK2 = CoordGrid(2920, 5274, 1)
        val BRIDGE_SOUTH = CoordGrid(2885, 5333, 2)
    }
}
