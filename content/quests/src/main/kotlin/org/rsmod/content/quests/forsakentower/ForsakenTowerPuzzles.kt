package org.rsmod.content.quests.forsakentower

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Forsaken Tower's display case and its four locks (OSRS Wiki quest guide):
 * - the Powerless Grid (basement): a crank from the north-east crate starts the steam generator,
 *   then the power grid's 6x6 pipe tiles (`lovaquest_electricity`, the cache client scripts draw
 *   and turn them) are rotated until every pipe joins up;
 * - the Forsaken Furnace (back room): two jugs from the cupboard, the coolant dispenser and exactly
 *   4 gallons in the furnace coolant, then the furnace is lit (lit too early it burns the player);
 * - the Pernicious Potions (1st floor): the cleansing fluid among the five on the table (its place
 *   is rolled per player and given away by the old notes' riddle) cleanses the refinery, which is
 *   then activated (a wrong fluid hurts and poisons);
 * - the Pylons (2nd floor): a four-disk Tower of Hanoi from the west pylon to the centre one.
 * With all four locks green the display case gives Dinh's hammer. The lit furnace's Smelt op is the
 * smithing module's (it binds every "Furnace" with a Smelt op).
 */
class ForsakenTowerPuzzles
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    override fun ScriptContext.startup() {
        // The display case and the ancient letter (ground floor).
        onLocOpLabel(locTypes, TftLocs.case_inspect, "Inspect") { inspectCase() }
        onLocOpLabel(locTypes, TftLocs.case_search, "Search") { takeHammer() }
        onLocOpLabel(locTypes, TftLocs.case_empty, "Search") { searchEmptyCase() }
        onLocOpLabel(locTypes, TftLocs.crate_note, "Search") { searchLetterCrate() }
        onHeldOpLabel(objTypes, TftObjs.ancient_letter, "Read") { readLetter() }

        // The Powerless Grid (basement).
        onLocOpLabel(locTypes, TftLocs.crate_crank, "Search") { searchCrankCrate() }
        onLocOpLabel(locTypes, TftLocs.generator_inspect, "Inspect") { inspectGenerator() }
        onLocOpLabel(locTypes, TftLocs.generator_start, "Start") { startGenerator() }
        for (generator in listOf(TftLocs.generator_inspect, TftLocs.generator_start)) {
            onOpLocU(generator, TftObjs.crank) { startGenerator() }
        }
        onLocOpLabel(locTypes, TftLocs.grid_inspect, "Inspect") { inspectGrid() }
        onLocOpLabel(locTypes, TftLocs.grid_align, "Align") { openGrid() }
        onIfModalButton(TftComponents.grid) { rotateTile(it.comsub, it.op) }

        // The Forsaken Furnace (ground floor, back room).
        onLocOpLabel(locTypes, TftLocs.shelves_jugs, "Search") { searchJugs() }
        onLocOpLabel(locTypes, TftLocs.shelves_tinderbox, "Search") { searchTinderbox() }
        onLocOpLabel(locTypes, TftLocs.coolant, "Fill-jug") { fillJugOp() }
        onOpLocU(TftLocs.coolant, TftObjs.jug_small) { fillJug(small = true) }
        onOpLocU(TftLocs.coolant, TftObjs.jug_large) { fillJug(small = false) }
        onOpHeldU(TftObjs.jug_small, TftObjs.jug_large) { pourBetweenJugs() }
        onHeldOpLabel(objTypes, TftObjs.jug_small, "Check") { checkJug(small = true) }
        onHeldOpLabel(objTypes, TftObjs.jug_large, "Check") { checkJug(small = false) }
        onLocOpLabel(locTypes, TftLocs.coolant_furnace_inspect, "Inspect") { inspectCoolant() }
        onLocOpLabel(locTypes, TftLocs.coolant_furnace_fill, "Fill") { fillCoolantOp() }
        for (coolant in listOf(TftLocs.coolant_furnace_inspect, TftLocs.coolant_furnace_fill)) {
            onOpLocU(coolant, TftObjs.jug_small) { fillCoolant(small = true) }
            onOpLocU(coolant, TftObjs.jug_large) { fillCoolant(small = false) }
        }
        onLocOpLabel(locTypes, TftLocs.furnace_unlit, "Inspect") { inspectFurnace() }
        onLocOpLabel(locTypes, TftLocs.furnace_light, "Light") { lightFurnace() }
        for (furnace in listOf(TftLocs.furnace_unlit, TftLocs.furnace_light)) {
            onOpLocU(furnace, TftObjs.tinderbox) { lightFurnace() }
        }

        // The Pernicious Potions (1st floor).
        onLocOpLabel(locTypes, TftLocs.shelves_notes, "Search") { searchNotes() }
        onHeldOpLabel(objTypes, TftObjs.old_notes, "Read") { readNotes() }
        onLocOpLabel(locTypes, TftLocs.fluid_table, "Take-from") { takeFluid() }
        onLocOpLabel(locTypes, TftLocs.refinery_inspect, "Inspect") { refinery(fluid = null) }
        onLocOpLabel(locTypes, TftLocs.refinery_activate, "Activate") { refinery(fluid = null) }
        onLocOpLabel(locTypes, TftLocs.refinery_cleanse, "Cleanse") { refinery(fluid = null) }
        for (refinery in listOf(TftLocs.refinery_inspect, TftLocs.refinery_activate, TftLocs.refinery_cleanse)) {
            for ((index, fluid) in TftObjs.fluids.withIndex()) {
                onOpLocU(refinery, fluid) { refinery(fluid = index + 1) }
            }
        }

        // The Pylons (2nd floor).
        onLocOpLabel(locTypes, TftLocs.altar, "Inspect") { inspectAltar() }
        for (pylon in TftLocs.pylons) {
            onLocOpLabel(locTypes, pylon, "Rebalance") { rebalance(it) }
            onLocOpLabel(locTypes, pylon, "Reset") { resetPylons() }
            for ((index, disk) in TftObjs.disks.withIndex()) {
                onOpLocU(pylon, disk) { placeDisk(pylonIndex(it.vis), index + 1) }
            }
        }
    }

    private val ProtectedAccess.stage: Int
        get() = player.tftStage

    private fun ProtectedAccess.sub(varbit: org.rsmod.game.type.varbit.VarBitType): Int = player.vars[varbit]

    private fun ProtectedAccess.give(obj: ObjType) {
        invAddOrDrop(objRepo, obj)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) > 0 || player.invMap[invs.bank]?.let { obj in it } == true

    private fun section(title: String): List<Node> = TftDialogue.quest.section(title)

    /** The [index]th box of [title], depth-first (nested option branches included). */
    private fun boxText(title: String, index: Int = 0): String {
        val boxes = ArrayList<String>()
        fun walk(nodes: List<Node>) {
            for (node in nodes) {
                if (node is Node.Box) boxes += node.text
                walk(node.children)
            }
        }
        walk(section(title))
        return boxes[index]
    }

    /* The display case */

    private suspend fun ProtectedAccess.inspectCase() {
        if (stage == TftStage.HAMMER_HUNT) player.setTftStage(TftStage.IN_TOWER)
        TftPuzzleState.checkSolved(player)
        if (stage == TftStage.CASE_OPEN) {
            takeHammer()
            return
        }
        mesbox(boxText("Inspecting the display case"))
        ifOpenMainModal(TftInterfaces.locks)
    }

    private suspend fun ProtectedAccess.takeHammer() {
        if (stage != TftStage.CASE_OPEN) {
            mes("Nothing interesting happens.") // wrong state: the default reply
            return
        }
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        boxText("Taking Dinh's hammer") to {
                            if (stage == TftStage.CASE_OPEN) {
                                give(TftObjs.hammer)
                                player.setSub(TftVarBits.found_hammer, 1)
                                player.setTftStage(TftStage.HAMMER_TAKEN)
                            }
                            false
                        }
                    )
            )
        startDialogue { play(hooks, section("Taking Dinh's hammer")) }
    }

    private suspend fun ProtectedAccess.searchEmptyCase() {
        if (stage == TftStage.HAMMER_TAKEN && !owns(TftObjs.hammer)) {
            // Lost hammer: the case gives it back (it shows empty, but Undor still needs it).
            give(TftObjs.hammer)
            mesbox(boxText("Taking Dinh's hammer"))
            return
        }
        mesbox("The display case is empty.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.searchLetterCrate() {
        if (owns(TftObjs.ancient_letter)) {
            mesbox("You search the crate but find nothing else of interest.") // Authored (not Wiki).
            return
        }
        give(TftObjs.ancient_letter)
        player.setSub(TftVarBits.found_letter, 1)
        mesbox("You find an ancient letter in the crate.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.readLetter() {
        // wiki: Transcript:Ancient letter
        mesbox(
            "High Priest Nistirio<br><br>Cautious of prying eyes, our lord has instructed me to investigate " +
                "possible new locations for our experiments. One of the locations I have looked at is " +
                "Dinh's Redoubt. While it has potential, the tower is too small for our needs. However, " +
                "Dinh has left behind many useful pieces of equipment. I will have them transported to " +
                "you at Quidamortem at once. Make sure they are kept safe.<br><br>Xamphur" // wiki: Transcript:Ancient letter
        )
    }

    /* The Powerless Grid */

    private suspend fun ProtectedAccess.searchCrankCrate() {
        if (sub(TftVarBits.electricity) < TftSub.GEN_STARTED && !carries(TftObjs.crank)) {
            give(TftObjs.crank)
            player.setSub(TftVarBits.found_crank, 1)
            mesbox(boxText("Finding the generator crank"))
            return
        }
        mesbox("You search the crate but find nothing of interest.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.inspectGenerator() {
        val nodes = section("Inspecting the steam generator")
        if (!carries(TftObjs.crank)) {
            startDialogue { play(SimpleQuestHooks(), nodes.subList(0, 1)) }
            // Seen (not closed part-way): the generator now offers Start.
            if (sub(TftVarBits.electricity) < TftSub.GEN_INSPECTED) {
                player.setSub(TftVarBits.electricity, TftSub.GEN_INSPECTED)
            }
            return
        }
        startDialogue { play(generatorHooks(), nodes) }
    }

    private suspend fun ProtectedAccess.startGenerator() {
        if (sub(TftVarBits.electricity) >= TftSub.GEN_STARTED) return
        val nodes = section("Inspecting the steam generator")
        if (!carries(TftObjs.crank)) {
            startDialogue { play(SimpleQuestHooks(), nodes.subList(0, 1)) }
            return
        }
        startDialogue { play(generatorHooks(), nodes.subList(1, nodes.size)) }
    }

    private fun ProtectedAccess.generatorHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            options =
                mapOf(
                    "Start the generator." to {
                        if (carries(TftObjs.crank) && sub(TftVarBits.electricity) < TftSub.GEN_STARTED) {
                            invDel(inv, TftObjs.crank)
                            player.setSub(TftVarBits.electricity, TftSub.GEN_STARTED)
                        }
                    }
                )
        )

    private suspend fun ProtectedAccess.inspectGrid() {
        if (sub(TftVarBits.electricity) < TftSub.GEN_STARTED) {
            mesbox("It's an old power grid. It isn't receiving any power.") // Authored (not Wiki).
            return
        }
        var align = false
        startDialogue {
            mesbox(boxText("Inspecting the power grid"))
            align = choice2("Yes.", true, "No.", false, title = "Align the power grid?")
        }
        if (!align) return
        if (sub(TftVarBits.electricity) < TftSub.GRID_INSPECTED) {
            player.setSub(TftVarBits.electricity, TftSub.GRID_INSPECTED)
        }
        openGrid()
    }

    private fun ProtectedAccess.openGrid() {
        if (sub(TftVarBits.electricity) != TftSub.GRID_INSPECTED) return
        if (sub(TftVarBits.grid_shuffle) == 0) shuffleGrid()
        ifOpenMainModal(TftInterfaces.electricity)
        // The tiles are the grid's dynamic children (lovaquest_power_grid_init): Rotate-right is
        // op1, Rotate-left op2; without server events the clicks never arrive.
        ifSetEvents(TftComponents.grid, 0 until TftGrid.SIZE, IfEvent.Op1, IfEvent.Op2)
    }

    private fun ProtectedAccess.shuffleGrid() {
        val varbits = TftVarBits.grid
        do {
            for (varbit in varbits) player.setSub(varbit, random.of(0, 3))
        } while (TftGrid.solved(IntArray(TftGrid.SIZE) { player.vars[varbits[it]] }))
        player.setSub(TftVarBits.grid_shuffle, 1)
    }

    private suspend fun ProtectedAccess.rotateTile(slot: Int, op: IfButtonOp) {
        if (sub(TftVarBits.electricity) != TftSub.GRID_INSPECTED || slot !in 0 until TftGrid.SIZE) return
        val varbit = TftVarBits.grid[slot]
        // As lovaquest_power_grid_rotate does client-side: right +1, left +3 (mod 4).
        val turn = if (op == IfButtonOp.Op2) 3 else 1
        player.setSub(varbit, (player.vars[varbit] + turn) % 4)
        val rotations = IntArray(TftGrid.SIZE) { player.vars[TftVarBits.grid[it]] }
        if (!TftGrid.solved(rotations)) return
        ifClose()
        player.setSub(TftVarBits.electricity, TftSub.GRID_ALIGNED)
        TftPuzzleState.checkSolved(player)
        mesbox(boxText("Inspecting the power grid", 1))
    }

    /* The Forsaken Furnace */

    private suspend fun ProtectedAccess.searchJugs() {
        val hooks =
            TftHooks(
                boxes =
                    mapOf(
                        "You take a 5-gallon jug from the cupboard." to { takeJugs(small = true, large = false) },
                        "You take an 8-gallon jug from the cupboard." to { takeJugs(small = false, large = true) },
                        "You take a 5-gallon jug and an 8-gallon jug from the cupboard." to {
                            takeJugs(small = true, large = true)
                        },
                    )
            )
        startDialogue { play(hooks, section("Searching the cupboard")) }
    }

    /** Gives the jugs not already carried; `true` (box replaced) when there was nothing to give. */
    private fun ProtectedAccess.takeJugs(small: Boolean, large: Boolean): Boolean {
        val giveSmall = small && !carries(TftObjs.jug_small)
        val giveLarge = large && !carries(TftObjs.jug_large)
        if (!giveSmall && !giveLarge) {
            mes("You already have that.") // Authored (not Wiki).
            return true
        }
        if (giveSmall) {
            give(TftObjs.jug_small)
            TftProgress.setSmallJug(player, 0)
        }
        if (giveLarge) {
            give(TftObjs.jug_large)
            TftProgress.setLargeJug(player, 0)
        }
        player.setSub(TftVarBits.found_jugs, 1)
        return false
    }

    private suspend fun ProtectedAccess.searchTinderbox() {
        if (carries(TftObjs.tinderbox)) {
            mesbox("You search the cupboard but find nothing of interest.") // Authored (not Wiki).
            return
        }
        give(TftObjs.tinderbox)
        mesbox("You find a tinderbox in the cupboard.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.jug(small: Boolean): Int =
        if (small) TftProgress.smallJug(player) else TftProgress.largeJug(player)

    private fun ProtectedAccess.setJug(small: Boolean, gallons: Int) {
        if (small) TftProgress.setSmallJug(player, gallons) else TftProgress.setLargeJug(player, gallons)
    }

    private fun capacity(small: Boolean): Int = if (small) SMALL_JUG else LARGE_JUG

    private fun name(small: Boolean): String = if (small) "5-gallon jug" else "8-gallon jug"

    private suspend fun ProtectedAccess.fillJugOp() {
        val hasSmall = carries(TftObjs.jug_small)
        val hasLarge = carries(TftObjs.jug_large)
        when {
            hasSmall && hasLarge -> {
                var small = true
                startDialogue {
                    small = choice2("Fill the 5-gallon jug.", true, "Fill the 8-gallon jug.", false) // Authored (not Wiki).
                }
                fillJug(small)
            }
            hasSmall -> fillJug(small = true)
            hasLarge -> fillJug(small = false)
            else -> mes("You need a jug to fill.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.fillJug(small: Boolean) {
        if (!carries(if (small) TftObjs.jug_small else TftObjs.jug_large)) return
        setJug(small, capacity(small))
        mes("You fill the ${name(small)} with coolant.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.pourBetweenJugs() {
        val smallToLarge = jug(true) > 0 && jug(false) < LARGE_JUG
        val largeToSmall = jug(false) > 0 && jug(true) < SMALL_JUG
        val fromSmall =
            when {
                smallToLarge && largeToSmall -> {
                    var pick = true
                    startDialogue {
                        pick =
                            choice2(
                                "Pour the 5-gallon jug into the 8-gallon jug.", // Authored (not Wiki).
                                true,
                                "Pour the 8-gallon jug into the 5-gallon jug.", // Authored (not Wiki).
                                false,
                            )
                    }
                    pick
                }
                smallToLarge -> true
                largeToSmall -> false
                else -> {
                    mes("Nothing interesting happens.")
                    return
                }
            }
        val from = jug(fromSmall)
        val room = capacity(!fromSmall) - jug(!fromSmall)
        val moved = minOf(from, room)
        setJug(fromSmall, from - moved)
        setJug(!fromSmall, jug(!fromSmall) + moved)
        mes("You pour the ${name(fromSmall)} into the ${name(!fromSmall)}.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.checkJug(small: Boolean) {
        val gallons = jug(small)
        val text =
            if (gallons == 0) {
                "The ${name(small)} is empty." // Authored (not Wiki).
            } else {
                "The ${name(small)} contains $gallons gallon${if (gallons == 1) "" else "s"} of coolant." // Authored (not Wiki).
            }
        if (gallons == 0) {
            mesbox(text)
            return
        }
        var empty = false
        startDialogue {
            mesbox(text)
            empty = choice2("Empty the jug.", true, "Leave it.", false) // Authored (not Wiki).
        }
        if (empty) {
            setJug(small, 0)
            mes("You empty the ${name(small)}.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.inspectCoolant() {
        if (sub(TftVarBits.furnace) < TftSub.COOLANT_INSPECTED) {
            player.setSub(TftVarBits.furnace, TftSub.COOLANT_INSPECTED)
        }
        mesbox("It's the furnace's coolant mechanism. It needs exactly 4 gallons of coolant.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.fillCoolantOp() {
        val small = carries(TftObjs.jug_small) && jug(true) == COOLANT_GALLONS
        val large = carries(TftObjs.jug_large) && jug(false) == COOLANT_GALLONS
        when {
            small -> fillCoolant(small = true)
            large -> fillCoolant(small = false)
            else -> mesbox("You need a jug holding exactly 4 gallons of coolant.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.fillCoolant(small: Boolean) {
        if (sub(TftVarBits.furnace) >= TftSub.COOLANT_FILLED) return
        if (jug(small) != COOLANT_GALLONS) {
            mesbox("The coolant mechanism needs exactly 4 gallons of coolant.") // Authored (not Wiki).
            return
        }
        setJug(small, 0)
        player.setSub(TftVarBits.furnace, TftSub.COOLANT_FILLED)
        mes("You pour the coolant into the furnace coolant mechanism.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.inspectFurnace() {
        if (sub(TftVarBits.furnace) < TftSub.FURNACE_INSPECTED) {
            player.setSub(TftVarBits.furnace, TftSub.FURNACE_INSPECTED)
        }
        mesbox("It's an old furnace. It needs lighting.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.lightFurnace() {
        val furnace = sub(TftVarBits.furnace)
        if (furnace >= TftSub.FURNACE_LIT) return
        if (!carries(TftObjs.tinderbox)) {
            mes("You need a tinderbox to light the furnace.") // Authored (not Wiki).
            return
        }
        if (furnace < TftSub.COOLANT_FILLED) {
            // Wiki: lit before the coolant is filled, it deals 40% of the player's hitpoints.
            val damage = maxOf(1, player.baseHitpointsLvl * OVERHEAT_PERCENT / 100)
            player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
            mes("The furnace overheats and burns you!") // Authored (not Wiki).
            return
        }
        player.setSub(TftVarBits.furnace, TftSub.FURNACE_LIT)
        TftPuzzleState.checkSolved(player)
        mes("You light the furnace.") // Authored (not Wiki).
    }

    /* The Pernicious Potions */

    private suspend fun ProtectedAccess.searchNotes() {
        if (sub(TftVarBits.refinery) >= TftSub.REFINERY_CLEANSED || owns(TftObjs.old_notes)) {
            mesbox("You search the cupboard but find nothing of interest.") // Authored (not Wiki).
            return
        }
        TftPuzzleState.rollFluids(player, random)
        give(TftObjs.old_notes)
        player.setSub(TftVarBits.found_notes, 1)
        mesbox("You find some old notes in the cupboard.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.readNotes() {
        TftPuzzleState.rollFluids(player, random)
        mesbox(TftPuzzleState.riddle(player))
    }

    private suspend fun ProtectedAccess.takeFluid() {
        TftPuzzleState.rollFluids(player, random)
        var picked = -1
        startDialogue {
            picked =
                choice5(
                    "Unknown fluid 1", 0, // Authored (not Wiki).
                    "Unknown fluid 2", 1, // Authored (not Wiki).
                    "Unknown fluid 3", 2, // Authored (not Wiki).
                    "Unknown fluid 4", 3, // Authored (not Wiki).
                    "Unknown fluid 5", 4, // Authored (not Wiki).
                    title = "Take which fluid?", // Authored (not Wiki).
                )
        }
        val fluid = TftObjs.fluids.getOrNull(picked) ?: return
        if (carries(fluid)) {
            mes("You already have that fluid.") // Authored (not Wiki).
            return
        }
        give(fluid)
        mes("You take a vial of unknown fluid ${picked + 1} from the table.") // Authored (not Wiki).
    }

    /**
     * The refinery, from any of its ops or a fluid used on it: "Inspecting the refinery" (its first
     * box only on Inspect), the activate attempt that reveals it must be cleansed, the cleanse with
     * the used (or first carried) fluid, and the final activation once cleansed.
     */
    private suspend fun ProtectedAccess.refinery(fluid: Int?) {
        val state = sub(TftVarBits.refinery)
        if (state >= TftSub.REFINERY_ACTIVE) return
        if (state == TftSub.REFINERY_CLEANSED) {
            player.setSub(TftVarBits.refinery, TftSub.REFINERY_ACTIVE)
            TftPuzzleState.checkSolved(player)
            mesbox("You activate the refinery. It whirs into life.") // Authored (not Wiki).
            return
        }
        val nodes = section("Inspecting the refinery")
        var warned = state >= TftSub.REFINERY_DIRTY
        val hooks =
            TftHooks(
                boxes =
                    mapOf(
                        boxText("Inspecting the refinery", 1) to {
                            warned = true
                            false
                        },
                        boxText("Inspecting the refinery", 2) to { pour(this, fluid) },
                    )
            )
        val start =
            when {
                state == TftSub.REFINERY_DIRTY -> {
                    // Already warned: straight to "Cleanse the refinery?".
                    val yes = nodes.filterIsInstance<Node.Option>().first()
                    yes.children.subList(1, yes.children.size)
                }
                fluid != null || state >= TftSub.REFINERY_INSPECTED -> nodes.subList(1, nodes.size)
                else -> nodes
            }
        startDialogue { play(hooks, start) }
        // Only a dialogue that ran to its end moves the refinery on (a close part-way repeats it).
        val now = sub(TftVarBits.refinery)
        val next = if (warned) TftSub.REFINERY_DIRTY else TftSub.REFINERY_INSPECTED
        if (now < next) player.setSub(TftVarBits.refinery, next)
    }

    /** Pours [fluid] (or the first carried one); `true` when the Wiki box was replaced. */
    private suspend fun ProtectedAccess.pour(dialogue: Dialogue, fluid: Int?): Boolean {
        val number = fluid ?: (1..TftObjs.fluids.size).firstOrNull { carries(TftObjs.fluids[it - 1]) }
        if (number == null || !carries(TftObjs.fluids[number - 1])) {
            dialogue.mesbox("You need some cleansing fluid to cleanse the refinery.") // Authored (not Wiki).
            return true
        }
        TftPuzzleState.rollFluids(player, random)
        invDel(inv, TftObjs.fluids[number - 1])
        if (number != TftProgress.cleansing(player)) {
            // Wiki: the wrong fluid deals up to 40 damage and poisons.
            player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(WRONG_FLUID_MIN, WRONG_FLUID_MAX))
            player.applyPoison(WRONG_FLUID_POISON)
            dialogue.mesbox("The fluid reacts violently inside the refinery, spraying you with burning chemicals!") // Authored (not Wiki).
            return true
        }
        player.setSub(TftVarBits.refinery, TftSub.REFINERY_CLEANSED)
        if (invTotal(inv, TftObjs.old_notes) > 0) invDel(inv, TftObjs.old_notes)
        return false
    }

    /* The Pylons */

    private fun pylonIndex(loc: BoundLocInfo): Int =
        PYLON_X.indexOf(loc.coords.x).takeIf { it >= 0 } ?: 0

    private suspend fun ProtectedAccess.inspectAltar() {
        TftPuzzleState.setupPylons(player)
        if (sub(TftVarBits.altar) < TftSub.ALTAR_INSPECTED) player.setSub(TftVarBits.altar, TftSub.ALTAR_INSPECTED)
        mesbox(
            "It's an old runic altar. Its energy is out of balance. Perhaps moving the energy disks " + // Authored (not Wiki).
                "from the western pylon to the centre one will rebalance it." // Authored (not Wiki).
        )
    }

    private fun ProtectedAccess.heldDisk(): Int? =
        (1..TftObjs.disks.size).firstOrNull { carries(TftObjs.disks[it - 1]) }

    private fun ProtectedAccess.rebalance(loc: BoundLocInfo) {
        TftPuzzleState.setupPylons(player)
        if (sub(TftVarBits.altar) >= TftSub.ALTAR_BALANCED) return
        val pylon = pylonIndex(loc)
        val held = heldDisk()
        if (held != null) {
            placeDisk(pylon, held)
            return
        }
        val disks = sub(TftVarBits.pylons[pylon])
        if (disks == 0) {
            mes("There are no energy disks on this pylon.") // Authored (not Wiki).
            return
        }
        val top = Integer.numberOfTrailingZeros(disks) + 1
        player.setSub(TftVarBits.pylons[pylon], disks and (1 shl (top - 1)).inv())
        give(TftObjs.disks[top - 1])
        mes("You take the level $top energy disk from the pylon.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.placeDisk(pylon: Int, level: Int) {
        TftPuzzleState.setupPylons(player)
        if (sub(TftVarBits.altar) >= TftSub.ALTAR_BALANCED) return
        val disk = TftObjs.disks[level - 1]
        if (!carries(disk)) return
        val disks = sub(TftVarBits.pylons[pylon])
        if (disks != 0 && Integer.numberOfTrailingZeros(disks) + 1 < level) {
            mes("The disk won't balance on top of a smaller one.") // Authored (not Wiki).
            return
        }
        invDel(inv, disk)
        player.setSub(TftVarBits.pylons[pylon], disks or (1 shl (level - 1)))
        mes("You place the level $level energy disk on the pylon.") // Authored (not Wiki).
        if (sub(TftVarBits.pylons[CENTRE]) == TftSub.ALL_DISKS) {
            for (varbit in TftVarBits.pylons) player.setSub(varbit, TftSub.PYLON_SOLVED)
            player.setSub(TftVarBits.altar, TftSub.ALTAR_BALANCED)
            TftPuzzleState.checkSolved(player)
            mes("The runic altar hums as its energy is rebalanced.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.resetPylons() {
        if (sub(TftVarBits.altar) >= TftSub.ALTAR_BALANCED) return
        for (disk in TftObjs.disks) {
            val count = invTotal(inv, disk)
            if (count > 0) invDel(inv, disk, count)
        }
        player.setSub(TftVarBits.pylons[0], TftSub.ALL_DISKS)
        player.setSub(TftVarBits.pylons[CENTRE], 0)
        player.setSub(TftVarBits.pylons[2], 0)
        player.setSub(TftVarBits.pylon_setup, 1)
        mes("The energy disks return to the western pylon.") // Authored (not Wiki).
    }

    private companion object {
        const val SMALL_JUG = 5
        const val LARGE_JUG = 8
        const val COOLANT_GALLONS = 4
        const val OVERHEAT_PERCENT = 40
        const val WRONG_FLUID_MIN = 25
        const val WRONG_FLUID_MAX = 40
        const val WRONG_FLUID_POISON = 6
        const val CENTRE = 1
        /** The pylons' x (west, centre, east), 2nd floor of the tower. */
        val PYLON_X = intArrayOf(1380, 1382, 1384)
    }
}

/** Puzzle state shared with the quest script (and the tests). */
internal object TftPuzzleState {
    /** The four locks (lovaquest_locks_init's thresholds). */
    fun allSolved(player: Player): Boolean =
        player.vars[TftVarBits.electricity] >= TftSub.GRID_ALIGNED &&
            player.vars[TftVarBits.furnace] >= TftSub.FURNACE_LIT &&
            player.vars[TftVarBits.refinery] >= TftSub.REFINERY_ACTIVE &&
            player.vars[TftVarBits.altar] >= TftSub.ALTAR_BALANCED

    /** Puzzles solved so far (the display case's four locks). */
    fun solvedCount(player: Player): Int =
        listOf(
            player.vars[TftVarBits.electricity] >= TftSub.GRID_ALIGNED,
            player.vars[TftVarBits.furnace] >= TftSub.FURNACE_LIT,
            player.vars[TftVarBits.refinery] >= TftSub.REFINERY_ACTIVE,
            player.vars[TftVarBits.altar] >= TftSub.ALTAR_BALANCED,
        ).count { it }

    /**
     * The hammer hunt's stored value (QH): 4 + puzzles solved once in the tower, 8 (the case opens)
     * when all four locks are green.
     */
    fun checkSolved(player: Player) {
        val stage = player.tftStage
        if (stage !in TftStage.HAMMER_HUNT..TftStage.LAST_PUZZLE) return
        if (allSolved(player)) {
            player.setTftStage(TftStage.CASE_OPEN)
            return
        }
        if (stage >= TftStage.IN_TOWER) player.setTftStage(TftStage.IN_TOWER + solvedCount(player))
    }

    /** The four disks start on the west pylon (once). */
    fun setupPylons(player: Player) {
        if (player.vars[TftVarBits.pylon_setup] != 0) return
        player.setSub(TftVarBits.pylons[0], TftSub.ALL_DISKS)
        player.setSub(TftVarBits.pylon_setup, 1)
    }

    /** Rolls the cleansing fluid's table position (1-5) and the other fluids' order, once. */
    fun rollFluids(player: Player, random: org.rsmod.api.random.GameRandom) {
        if (TftProgress.cleansing(player) != 0) return
        TftProgress.setFluids(player, random.of(1, FLUID_COUNT), random.of(0, ORDERS - 1))
        player.setSub(TftVarBits.fluid_setup, 1)
    }

    /**
     * The old notes (Wiki image "The Forsaken Tower - old notes explanation"): fluid A is table
     * position 1, B 2, C 3, E 4, D 5; the cleansing fluid is the one at the rolled position.
     */
    fun riddle(player: Player): String {
        val names = fluidNames(player)
        val a = names[0]
        val b = names[1]
        val c = names[2]
        val e = names[3]
        val d = names[4]
        // wiki: The Forsaken Tower (old notes riddle)
        return "$a is directly left of $b.<br>$b is next to $c.<br>$d is directly right of $e.<br>$a is opposite $d."
    }

    /** The fluid name at each table position 1-5 (index 0-4). */
    fun fluidNames(player: Player): List<String> {
        val cleansing = TftProgress.cleansing(player).coerceIn(1, FLUID_COUNT)
        val others = OTHER_FLUIDS.toMutableList()
        // The order index picks one of the 24 permutations of the other four (factorial base).
        var order = TftProgress.order(player) % ORDERS
        val picked = ArrayList<String>()
        for (n in others.size downTo 1) {
            val f = factorial(n - 1)
            picked += others.removeAt(order / f)
            order %= f
        }
        picked.add(cleansing - 1, CLEANSING)
        return picked
    }

    private fun factorial(n: Int): Int = (1..n).fold(1) { acc, k -> acc * k }

    const val FLUID_COUNT = 5
    private const val ORDERS = 24
    private const val CLEANSING = "Cleansing fluid"
    private val OTHER_FLUIDS = listOf("Sodium hydroxide", "Toadflax blend", "Hydrogen peroxide", "Sulphuric acid")
}

/**
 * The power grid (enum 2177 gives each tile's model; Wiki image "The Forsaken Tower - Powergrid
 * solution" is the only way all 36 pipes join up). Pipe ends are bits N=1, E=2, S=4, W=8; a
 * model's rotation-0 ends come from its vertices (+z north, +x east).
 */
public object TftGrid {
    public const val SIZE: Int = 36
    private const val N = 1
    private const val E = 2
    private const val S = 4
    private const val W = 8

    private const val END = 0
    private const val CORNER = 1
    private const val STRAIGHT = 2
    private const val TEE = 3

    /** Rotation-0 ends of model 36246 (end cap), 36250 (corner), 36235 (straight), 36225 (tee). */
    private val BASE = intArrayOf(S, S or E, E or W, N or E or W)

    /** enum 2177: each slot's model, as a tile kind. */
    private val KIND =
        intArrayOf(
            END, CORNER, END, CORNER, STRAIGHT, END,
            CORNER, TEE, STRAIGHT, TEE, CORNER, END,
            END, END, STRAIGHT, TEE, CORNER, CORNER,
            TEE, STRAIGHT, TEE, TEE, TEE, CORNER,
            END, END, CORNER, CORNER, TEE, CORNER,
            END, STRAIGHT, STRAIGHT, TEE, END, END,
        )

    /** The Wiki solution's ends per slot. */
    private val SOLUTION =
        intArrayOf(
            S, S or E, W, S or E, E or W, W,
            N or E, N or E or W, E or W, N or S or W, S or E, W,
            S, E, E or W, N or S or W, N or E, W or S,
            N or S or E, E or W, W or E or S, N or W or E, W or E or S, N or W,
            N, E, N or W, S or E, N or W or E, W or S,
            E, E or W, E or W, N or W or E, W, N,
        )

    /**
     * Every pipe joins up. The client's turn direction and axes can't be checked offline, so any
     * of the 8 orientations of the model space is accepted (only the true one matches the picture).
     */
    public fun solved(rotations: IntArray): Boolean =
        (0 until CONVENTIONS).any { convention ->
            (0 until SIZE).all { slot -> ends(slot, rotations[slot], convention) == SOLUTION[slot] }
        }

    /** The rotation-right clicks (0-3) slot [slot] needs from rotation 0 (+1 = 90 degrees clockwise). */
    public fun target(slot: Int): Int = (0..3).first { ends(slot, it, 0) == SOLUTION[slot] }

    private fun ends(slot: Int, rotation: Int, convention: Int): Int {
        var mask = BASE[KIND[slot]]
        if (convention and FLIP_Z != 0) mask = swap(mask, N, S)
        if (convention and FLIP_X != 0) mask = swap(mask, E, W)
        val steps = if (convention and ANTICLOCKWISE != 0) (4 - rotation % 4) % 4 else rotation % 4
        repeat(steps) { mask = ((mask shl 1) or (mask ushr 3)) and 0xF }
        return mask
    }

    private fun swap(mask: Int, a: Int, b: Int): Int {
        val hasA = mask and a != 0
        val hasB = mask and b != 0
        var out = mask and (a or b).inv()
        if (hasA) out = out or b
        if (hasB) out = out or a
        return out
    }

    private const val FLIP_Z = 1
    private const val FLIP_X = 2
    private const val ANTICLOCKWISE = 4
    private const val CONVENTIONS = 8
}
