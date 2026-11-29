package org.rsmod.content.quests.forsakentower

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid

/**
 * The Forsaken Tower stages, in the cache quest varbit `lovaquest` (varp `lovaquest_main` bits 0-3;
 * cache db end state 11). The cache multis pin most of them: Undor (`wint_master_smith`) holds
 * Dinh's hammer from 11, the display case shows Search at 8 (the hammer) and 9 (empty).
 */
internal object TftStage {
    const val STARTED = 1
    /** Undor asked for Dinh's hammer: the tower's four puzzles. */
    const val HAMMER_HUNT = 2
    /** All four display case locks are green: the case can be searched. */
    const val CASE_OPEN = 8
    const val HAMMER_TAKEN = 9
    const val HAMMER_GIVEN = 10
    const val COMPLETE = 11
}

/**
 * Puzzle sub-states (cache varbits on `lovaquest_main`; the values are the cache multilocs' and
 * `lovaquest_locks_init`'s, which lights a lock at electricity/furnace/refinery >= 4, altar >= 2).
 */
internal object TftSub {
    /** `lovaquest_electricity`: generator inspected (Start), started, grid inspected (Align), aligned. */
    const val GEN_INSPECTED = 1
    const val GEN_STARTED = 2
    const val GRID_INSPECTED = 3
    const val GRID_ALIGNED = 4

    /** `lovaquest_furnace`: furnace inspected (Light), coolant inspected (Fill), coolant filled, lit. */
    const val FURNACE_INSPECTED = 1
    const val COOLANT_INSPECTED = 2
    const val COOLANT_FILLED = 3
    const val FURNACE_LIT = 4

    /** `lovaquest_refinery`: inspected (Activate), must be cleansed (Cleanse), cleansed (Activate), active. */
    const val REFINERY_INSPECTED = 1
    const val REFINERY_DIRTY = 2
    const val REFINERY_CLEANSED = 3
    const val REFINERY_ACTIVE = 4

    /** `lovaquest_altar`: inspected, rebalanced (the pylons' noop children from here). */
    const val ALTAR_INSPECTED = 1
    const val ALTAR_BALANCED = 2

    /** `lovaquest_pylon_1..3`: a bitmask of the disks on the pylon (bit k-1 = level k); 16 = solved. */
    const val ALL_DISKS = 15
    const val PYLON_SOLVED = 16
}

public val THE_FORSAKEN_TOWER: QuestDef =
    QuestDef(
        name = "The Forsaken Tower",
        varbit = { TftVarBits.quest },
        complete = TftStage.COMPLETE,
        questPoints = 1,
        rewards =
            listOf(
                "500 Mining XP",
                "500 Smithing XP",
                "6,000 Coins",
                "Free use of the Lovakengj Minecart Network",
                "A page for Kharedst's memoirs",
            ),
        scrollObj = { TftObjs.hammer },
        listRow = "quest_forsakentower",
    )

internal val Player.tftStage: Int
    get() = questState(THE_FORSAKEN_TOWER)

internal fun Player.setTftStage(value: Int) {
    setQuestState(THE_FORSAKEN_TOWER, value)
}

internal fun Player.setSub(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(this, varbit, value)
}

/**
 * Server varp `tft_progress` (65040, skilling range 65000-65099, Perm): what the cache has no
 * varbits for. Bits 0-2 the 5-gallon jug's coolant, 3-6 the 8-gallon jug's, 7-9 the cleansing
 * fluid's table position (1-5, 0 = not rolled), 10-14 the order of the other four fluids in the
 * old notes (0-23), 15 Ignisia has been met (her first-time talk).
 */
internal object TftProgress {
    private fun get(player: Player, shift: Int, bits: Int): Int =
        (player.vars[TftVarps.progress] ushr shift) and ((1 shl bits) - 1)

    private fun set(player: Player, shift: Int, bits: Int, value: Int) {
        val mask = ((1 shl bits) - 1) shl shift
        val old = player.vars[TftVarps.progress]
        VarPlayerIntMapSetter.set(player, TftVarps.progress, (old and mask.inv()) or ((value shl shift) and mask))
    }

    fun smallJug(player: Player): Int = get(player, 0, 3)

    fun setSmallJug(player: Player, gallons: Int) = set(player, 0, 3, gallons)

    fun largeJug(player: Player): Int = get(player, 3, 4)

    fun setLargeJug(player: Player, gallons: Int) = set(player, 3, 4, gallons)

    fun cleansing(player: Player): Int = get(player, 7, 3)

    fun order(player: Player): Int = get(player, 10, 5)

    fun setFluids(player: Player, cleansing: Int, order: Int) {
        set(player, 7, 3, cleansing)
        set(player, 10, 5, order)
    }

    fun metIgnisia(player: Player): Boolean = get(player, 15, 1) != 0

    fun setMetIgnisia(player: Player) = set(player, 15, 1, 1)
}

internal object TftNpcs : NpcReferences() {
    /** The Lovakengj Assembly (multinpc bases on `akd`; their `_vis` children carry Talk-to). */
    val vulcana = find("vulcana_lovakengj")
    val vulcana_vis = find("vulcana_lovakengj_vis")
    val unkar = find("councillor_unkar")
    val unkar_vis = find("councillor_unkar_vis")
    val jorra = find("lovakengj_assistant")
    val jorra_vis = find("lovakengj_assistant_vis")

    /** Undor (multinpc on `lovaquest`: 0-10 normal, 11 holding Dinh's hammer). */
    val undor = find("wint_master_smith")
    val undor_normal = find("wint_master_smith_normal")
    val undor_dinh = find("wint_master_smith_dinh")
    val ignisia = find("wint_master_pyromancer")
}

internal object TftObjs : ObjReferences() {
    val hammer = find("lovaquest_hammer")
    val crank = find("lovaquest_crank")
    val jug_large = find("lovaquest_jug_large")
    val jug_small = find("lovaquest_jug_small")
    val disks = listOf(find("lovaquest_disk_1"), find("lovaquest_disk_2"), find("lovaquest_disk_3"), find("lovaquest_disk_4"))
    val fluids =
        listOf(
            find("lovaquest_cleansing_fluid_1"),
            find("lovaquest_cleansing_fluid_2"),
            find("lovaquest_cleansing_fluid_3"),
            find("lovaquest_cleansing_fluid_4"),
            find("lovaquest_cleansing_fluid_5"),
        )
    val old_notes = find("lovaquest_fluid_note")
    val ancient_letter = find("lovaquest_hidden_note")
    val tinderbox = find("tinderbox")
    val coins = find("coins")
    val memoirs = find("veos_kharedsts_memoirs")
    val memoir_page = find("veos_memoirs_lova_page")
}

internal object TftLocs : LocReferences() {
    val case_inspect = find("lovaquest_tower_display_case_hammer_inspect")
    val case_search = find("lovaquest_tower_display_case_hammer_search")
    val case_empty = find("lovaquest_tower_display_case_nohammer")
    val crate_crank = find("lovaquest_tower_crate_crank")
    val crate_note = find("lovaquest_tower_crate_note")
    val generator_inspect = find("lovaquest_tower_generator_inspect")
    val generator_start = find("lovaquest_tower_generator_start")
    val grid_inspect = find("lovaquest_power_grid_inspect")
    val grid_align = find("lovaquest_power_grid_align")
    val shelves_jugs = find("lovaquest_tower_shelves_jugs")
    val shelves_tinderbox = find("lovaquest_tower_shelves_tinderbox")
    val shelves_notes = find("lovaquest_tower_shelves_notes")
    val coolant = find("lovaquest_tower_coolant_op")
    val coolant_furnace_inspect = find("lovaquest_tower_coolant_furnace_op")
    val coolant_furnace_fill = find("lovaquest_tower_coolant_furnace_fill_op")
    val furnace_unlit = find("lovaquest_tower_furnace_unlit")
    val furnace_light = find("lovaquest_tower_furnace_unlit_light")
    val refinery_inspect = find("lovaquest_tower_refinery_inspect")
    val refinery_cleanse = find("lovaquest_tower_refinery_cleanse")
    val refinery_activate = find("lovaquest_tower_refinery_activate")
    val fluid_table = find("lovaquest_tower_fluid_table_op")
    val altar = find("lovaquest_tower_altar_op")

    /** Every child of `lovaquest_pylon_1..3` with ops (Rebalance, Reset): one per disk set. */
    val pylons =
        listOf(
            "0000", "1000", "2000", "2100", "3000", "3100", "3200", "3210",
            "4000", "4100", "4200", "4210", "4300", "4310", "4320", "4321",
        ).map { find("lovaquest_pylon_$it") }
}

internal object TftVarBits : VarBitReferences() {
    val quest = find("lovaquest")
    val electricity = find("lovaquest_electricity")
    val furnace = find("lovaquest_furnace")
    val refinery = find("lovaquest_refinery")
    val altar = find("lovaquest_altar")
    /** The memoir page was added to Kharedst's memoirs. */
    val reward = find("lovaquest_reward")
    val grid_shuffle = find("lovaquest_power_grid_shuffle")
    val found_hammer = find("lovaquest_foundhammer")
    val found_crank = find("lovaquest_foundcrank")
    val found_jugs = find("lovaquest_foundjugs")
    val pylon_setup = find("lovaquest_pylon_setup")
    val found_notes = find("lovaquest_foundnotes")
    val fluid_setup = find("lovaquest_fluid_setup")
    val found_letter = find("lovaquest_hidden_note")

    /** The power grid's 36 tiles, row by row (a1-a6 is the top row): each tile's rotation 0-3. */
    val grid = ('a'..'f').flatMap { row -> (1..6).map { col -> find("lovaquest_power_grid_$row$col") } }

    /** West, centre and east pylons. */
    val pylons = listOf(find("lovaquest_pylon_1"), find("lovaquest_pylon_2"), find("lovaquest_pylon_3"))
}

internal object TftVarps : VarpReferences() {
    val progress = find("tft_progress")
}

internal object TftVarpBuilds : VarpBuilder() {
    init {
        build("tft_progress")
    }
}

internal object TftInterfaces : InterfaceReferences() {
    val locks = find("lovaquest_locks")
    val electricity = find("lovaquest_electricity")
}

internal object TftComponents : ComponentReferences() {
    val grid = find("lovaquest_electricity:grid")
}

internal object TftCoords {
    /** The Lovakengj Assembly (Wiki pins; Vulcana and Unkar share 1483,3748, so Unkar steps east). */
    val VULCANA = CoordGrid(1483, 3748, 0)
    val UNKAR = CoordGrid(1484, 3748, 0)
    val JORRA = CoordGrid(1486, 3749, 0)
    /** Wintertodt Camp. Undor's pin is on his anvil (1624,3942), so he stands beside it. */
    val UNDOR = CoordGrid(1625, 3942, 0)
    val IGNISIA = CoordGrid(1634, 3949, 0)
}
