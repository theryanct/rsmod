package org.rsmod.content.quests.olafsquest

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.interfaces.IfSetAngle
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Olaf's Quest (OSRS Wiki). Main state in the cache varbit `olaf_quest_var` (end state 80, the
 * quest dbrow's); the steps in between are ours: 10 started (fetch windswept logs), 20 carvings
 * handed out, 30 both presents delivered (Olaf's fire goes out), 40 damp planks given, 50 fire lit,
 * 60 Sven's map (Brine Rat Cavern), 80 complete.
 *
 * Sub-state in the other cache varbits: `olaf_ingrid_quest` / `olaf_volf_quest` (present
 * delivered), `olaf_fire_multi` (1 = embers), `olaf2_gate_disk_1..4` (picture wall disks: top,
 * left, right, bottom), `olaf2_gate_completed` (picture wall solved), `olaf2_walkway_1/2` (barrel
 * placed in gap 1 / 2), `olaf2_walkway_var` (walkway falls), `olaf2_killed_ulfric`,
 * `olaf2_treasure`, `olaf2_read_note`.
 *
 * The Brine Rat Cavern: dig beside the windswept tree; skeleton fremenniks always drop a gate key
 * of a random shape; the picture wall's lever puzzle (olaf2_skull_puzzle); the rotten walkway (a
 * barrel and three ropes per gap, then an Agility roll per tile walked); the rusty gate's lock
 * (olaf2_lock_gate: pick the lock matching the key); Sven's chest raises Ulfric (level 100); after
 * killing him the chest holds the treasure.
 *
 * Approximations (no Wiki/cache detail; see the `// authored` comments):
 * - The picture wall disks are rotated server-side (if_setangle on the four skull models, 90
 *   degrees per pull); the solution's start offsets come from the Wiki lever order (right, up,
 *   left, down). The cache has no clientscript for this interface.
 * - The lock buttons have no lock models in the cache interface, so each shows the key that fits it
 *   (if_setobj); the player's key is shown in the key slot.
 * - The walkway is walked by script: placing a barrel walks you over that gap, opening the gate
 *   walks you to the far end; each of those tiles rolls the Wiki chance (Agility x 0.86 + 32.47 +
 *   2.4 per earlier fall, in percent). Tiles walked freely don't roll.
 * - The cave exit: rolling the boulder or using the cave exit both put you outside by Olaf.
 */
class OlafsQuest
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val collision: CollisionFlagMap,
    private val gameRandom: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(OlafsQuest::class.java, "olafs_quest") }

    /** The Ulfric each player raised, so opening the chest again doesn't raise a second one. */
    // transient: Ulfric (temp npc); the kill is the killed_ulfric varbit, and opening the chest
    // again raises him for the (new) uid.
    private val ulfrics = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, OlafNpcs.olaf_camp, OlafNpcs.olaf)
            register(npcTypes, OlafNpcs.olaf, OLAFS_QUEST, wants = { true }) { talkOlaf(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(OlafNpcs.olaf, OlafObjs.logs) { questTalk(it.npc, OlafNpcs.olaf) }
            register(npcTypes, OlafNpcs.ingrid, OLAFS_QUEST, wants = { wantsIngrid() }) {
                talkIngrid(it)
            }
            onOpNpcU(OlafNpcs.ingrid, OlafObjs.carving_ingrid) {
                questTalk(it.npc, OlafNpcs.ingrid)
            }
            register(npcTypes, OlafNpcs.volf_multi, OLAFS_QUEST, wants = { wantsVolf() }) {
                talkVolf(it)
            }
            onOpNpcU(OlafNpcs.volf_multi, OlafObjs.carving_volf) {
                questTalk(it.npc, OlafNpcs.volf_multi)
            }
        }

        // Olaf's camp
        onLocOpLabel(locTypes, OlafLocs.windswept_tree, "Chop down") { chopTree() }
        onLocOpLabel(locTypes, OlafLocs.embers, "Use-Driftwood") { lightFire() }
        for (fire in OlafLocs.fires) {
            onOpLocU(fire, OlafObjs.planks) { lightFire() }
            onOpLocU(fire, OlafObjs.tinderbox) { lightFire() }
        }
        onHeldOpLabel(objTypes, OlafObjs.map, "Read") { ifOpenMainModal(OlafInterfaces.map) }
        onHeldOpLabel(objTypes, OlafObjs.parchment, "Read") { readParchment() }
        QuestDigSpots.register { dig() }

        // Brine Rat Cavern
        onLocOpLabel(locTypes, OlafLocs.picture_wall, "Search") { searchPictureWall(it) }
        for ((lever, disks) in LEVERS) {
            onIfModalButton(lever) { pullLever(lever, disks) }
        }
        onIfModalButton(OlafComponents.lever_confirm) { confirmPuzzle() }
        for (hotspot in OlafLocs.walkway_hotspots) {
            onOpLocU(hotspot, OlafObjs.barrel) { placeBarrel(it.loc) }
        }
        onLocOpLabel(locTypes, OlafLocs.gate, "Open") { openGate() }
        for ((button, key) in LOCK_BUTTONS) {
            onIfModalButton(button) { pickLock(key) }
        }
        onLocOpLabel(locTypes, OlafLocs.chest, "Open") { openChest() }
        onNpcOpLabel(npcTypes, OlafNpcs.boulder, "Roll") { rollBoulder() }
        for (exit in OlafLocs.exits) {
            onLocOpLabel(locTypes, exit, "Exit") { leaveCavern() }
        }
        onEvent<NpcKilledEvent> { npcKilled(this) }

        QuestRewards.register(OLAFS_QUEST) {
            statAdvance(stats.defence, REWARD_XP * xpMods.get(player, stats.defence))
            invAddOrDrop(objRepo, OlafObjs.coins, REWARD_COINS)
            invAddOrDrop(objRepo, OlafObjs.ruby, REWARD_RUBIES)
            invAddOrDrop(objRepo, OlafObjs.parchment)
            VarPlayerIntMapSetter.set(player, OlafVarBits.treasure, 1)
        }
        JournalStages.register(OLAFS_QUEST) { journalStep(it) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(OLAFS_QUEST)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(OLAFS_QUEST, value)
    }

    private fun ProtectedAccess.setVar(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun Player.flag(varbit: VarBitType): Boolean = vars[varbit] != 0

    /* Olaf, Ingrid and Volf */

    private suspend fun ProtectedAccess.talkOlaf(npc: Npc) {
        when {
            state == 0 -> {
                val trials = player.isQuestComplete(FREMENNIK_TRIALS)
                val section = if (trials) TRIALS_DONE else TRIALS_NOT_DONE
                val hooks = SimpleQuestHooks(options = mapOf("Yes." to { setState(STARTED) }))
                runQuestSection(npc, dialogue, section, hooks)
            }
            state == STARTED && carries(OlafObjs.logs) -> {
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "Olaf carves furiously." to
                                    {
                                        handOutCarvings()
                                        false
                                    }
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Olaf with the windswept logs", hooks)
            }
            state == STARTED ->
                runQuestSection(npc, dialogue, "Talking to Olaf again without the windswept logs")
            state == CARVINGS -> talkOlafPresents(npc)
            state == PRESENTS -> {
                val hooks = SimpleQuestHooks(actions = mapOf("" to { givePlanks() }))
                runQuestSection(npc, dialogue, PRESENTS_DELIVERED, hooks)
            }
            state == PLANKS -> {
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Olaf again if the fire has not lighten up",
                )
                if (!carries(OlafObjs.planks)) {
                    invAddOrDrop(objRepo, OlafObjs.planks)
                    // authored: no Wiki line for re-giving lost damp planks.
                    mes("Olaf hands you some more damp planks.")
                }
            }
            state == FIRE_LIT -> talkOlafMap(npc)
            state < COMPLETE && !carries(OlafObjs.map) -> {
                val hooks =
                    SimpleQuestHooks(actions = mapOf("" to { invAddOrDrop(objRepo, OlafObjs.map) }))
                runQuestSection(npc, dialogue, "Reclaiming back the map if lost", hooks)
            }
            else ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to Olaf again after getting Sven's last map",
                )
        }
    }

    private fun ProtectedAccess.handOutCarvings() {
        if (state != STARTED || !carries(OlafObjs.logs)) return
        invDel(inv, OlafObjs.logs)
        invAddOrDrop(objRepo, OlafObjs.carving_ingrid)
        invAddOrDrop(objRepo, OlafObjs.carving_volf)
        setState(CARVINGS)
    }

    /**
     * "Talking to Olaf again": the Wiki's two checks (Ingrid's present, then Volf's) are separate
     * condition groups, so they run one after the other.
     */
    private suspend fun ProtectedAccess.talkOlafPresents(npc: Npc) {
        val ingrid = player.flag(OlafVarBits.ingrid)
        val volf = player.flag(OlafVarBits.volf)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If Ingrid's present has not been delivered yet:" to { !ingrid },
                        "If Ingrid's present has been delivered:" to { ingrid },
                        "If Volf's present has not been delivered yet:" to { !volf },
                        "If Volf's present has been delivered:" to { volf },
                    )
            )
        val nodes = dialogue.section("Talking to Olaf again")
        val firstVolf = nodes.indexOfFirst { it is Node.Cond && it.text.startsWith("If Volf's") }
        startDialogue(npc) {
            QuestDialogueRunner(hooks).run(this, nodes.subList(0, firstVolf))
            QuestDialogueRunner(hooks).run(this, nodes.subList(firstVolf, nodes.size))
        }
        // authored: the Wiki has no line for a lost carving; Olaf carves another.
        if (!ingrid && !carries(OlafObjs.carving_ingrid)) {
            invAddOrDrop(objRepo, OlafObjs.carving_ingrid)
            mes("Olaf hands you another crude carving.")
        }
        if (!volf && !carries(OlafObjs.carving_volf)) {
            invAddOrDrop(objRepo, OlafObjs.carving_volf)
            mes("Olaf hands you another cruder carving.")
        }
    }

    private fun ProtectedAccess.givePlanks() {
        if (state != PRESENTS) return
        invAddOrDrop(objRepo, OlafObjs.planks)
        setState(PLANKS)
    }

    private fun ProtectedAccess.hasFood(): Boolean = firstFood() != null

    private fun ProtectedAccess.firstFood(): ObjType? {
        for (obj in inv.objs) {
            if (obj == null) continue
            val type = objTypes[obj]
            if (type.iop.any { it.equals("Eat", ignoreCase = true) }) return type
        }
        return null
    }

    /** "Talking to Olaf afterwards": the food (or not), then Sven's map. */
    private suspend fun ProtectedAccess.talkOlafMap(npc: Npc) {
        val section = "Talking to Olaf afterwards"
        // The food branch ends in `below`: it carries on with the "Not a chance." branch after its
        // first three rows (the shared "Well, regardless..." line onwards).
        val rest = dialogue.branch(section, NO_FOOD).drop(SHARED_ROWS)
        runQuestSection(npc, dialogue, section, MapHooks(this, rest))
    }

    /** Olaf's map chat: food only offered when carried; `below` runs the shared ending. */
    private inner class MapHooks(
        private val access: ProtectedAccess,
        private val rest: List<Node>,
    ) : QuestDialogueHooks {
        override fun visible(label: String): Boolean = label != FOOD || access.hasFood()

        override suspend fun Dialogue.onOption(label: String) {
            if (label != FOOD) return
            val food = access.firstFood() ?: return
            access.invDel(access.inv, food)
        }

        override suspend fun Dialogue.onAction(tag: String) {
            if (tag == "below") QuestDialogueRunner(this@MapHooks).run(this, rest)
        }

        override fun takesOver(tag: String): Boolean = tag == "below"

        override suspend fun Dialogue.onBox(text: String): Boolean {
            if (text == "Olaf hands you the map." && access.state == FIRE_LIT) {
                access.invAddOrDrop(objRepo, OlafObjs.map)
                access.setState(MAP)
            }
            return false
        }
    }

    private fun ProtectedAccess.wantsIngrid(): Boolean =
        player.flag(OlafVarBits.ingrid) || (state == CARVINGS && carries(OlafObjs.carving_ingrid))

    private fun ProtectedAccess.wantsVolf(): Boolean =
        player.flag(OlafVarBits.volf) || (state == CARVINGS && carries(OlafObjs.carving_volf))

    private suspend fun ProtectedAccess.talkIngrid(npc: Npc) {
        if (player.flag(OlafVarBits.ingrid)) {
            runQuestSection(npc, dialogue, "Talking to Ingrid again")
            return
        }
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "" to
                            {
                                deliver(OlafObjs.carving_ingrid, OlafObjs.bread, OlafVarBits.ingrid)
                            }
                    )
            )
        runQuestSection(npc, dialogue, "Ingrid's present", hooks)
    }

    private suspend fun ProtectedAccess.talkVolf(npc: Npc) {
        if (player.flag(OlafVarBits.volf)) {
            runQuestSection(npc, dialogue, "Talking to Volf again")
            return
        }
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "" to { deliver(OlafObjs.carving_volf, OlafObjs.shark, OlafVarBits.volf) }
                    )
            )
        runQuestSection(npc, dialogue, "Volf's present", hooks)
    }

    /** Hands [carving] over for [gift]; both delivered: Olaf's fire goes out (state 30). */
    private fun ProtectedAccess.deliver(carving: ObjType, gift: ObjType, delivered: VarBitType) {
        if (state != CARVINGS || player.flag(delivered) || !carries(carving)) return
        invDel(inv, carving)
        invAddOrDrop(objRepo, gift)
        setVar(delivered, 1)
        if (player.flag(OlafVarBits.ingrid) && player.flag(OlafVarBits.volf)) {
            setState(PRESENTS)
            setVar(OlafVarBits.fire, EMBERS)
        }
    }

    /* The windswept tree, the fire and the map */

    private suspend fun ProtectedAccess.chopTree() {
        when {
            // authored: the Wiki only gives the after-the-logs message.
            state < STARTED -> mes("You have no reason to chop this tree down.")
            state > STARTED -> mes("Olaf Hradson has all the logs he needs for now.")
            // authored (not Wiki).
            !player.hasToolOf(objTypes, content.woodcutting_axe) ->
                mes("You need an axe to chop down this tree.")
            stat(stats.woodcutting) < WOODCUTTING_LEVEL ->
                // authored (not Wiki).
                mes("You need a Woodcutting level of $WOODCUTTING_LEVEL to chop down this tree.")
            carries(OlafObjs.logs) -> mes("Olaf Hradson has all the logs he needs for now.")
            inv.isFull() -> mes("Your inventory is too full to hold any more logs.") // authored
            else -> {
                mes("You swing your axe at the tree.") // authored
                delay(CHOP_TICKS)
                invAdd(inv, OlafObjs.logs)
                mes("You get some windswept logs.") // authored
            }
        }
    }

    /** Damp planks on the embers, lit with a tinderbox. */
    private suspend fun ProtectedAccess.lightFire() {
        if (state != PLANKS) {
            mes("Nothing interesting happens.")
            return
        }
        when {
            !carries(OlafObjs.planks) ->
                mes("You need some damp planks to rebuild the fire.") // authored
            !player.hasTool(OlafObjs.tinderbox) ->
                mes("You need a tinderbox to light the fire.") // authored
            stat(stats.firemaking) < FIREMAKING_LEVEL ->
                // authored (not Wiki).
                mes("You need a Firemaking level of $FIREMAKING_LEVEL to light this fire.")
            else -> {
                invDel(inv, OlafObjs.planks)
                setVar(OlafVarBits.fire, 0)
                setState(FIRE_LIT)
                runQuestSection(null, dialogue, "Lighting up the fire")
            }
        }
    }

    private suspend fun ProtectedAccess.dig(): Boolean {
        val here = player.coords
        if (here.level != 0 || here.x !in DIG_X || here.z !in DIG_Z) return false
        if (state < MAP) {
            mes("You shovel some snow. Congratulations!")
            return true
        }
        mes("You dig a hole...")
        delay(1)
        mes("...and fall into a dark and slimy pit!")
        telejump(CAVERN_LANDING)
        delay(2)
        return true
    }

    private fun ProtectedAccess.readParchment() {
        ifOpenMainModal(OlafInterfaces.parchment)
        ifSetText(OlafComponents.parchment_text, PARCHMENT_TEXT)
        if (!player.flag(OlafVarBits.read_note)) {
            mes("The scroll tells you that there were more ships washed up, further out to sea.")
            mes("Better yet, they were apparently carrying the better part of the treasure!")
            setVar(OlafVarBits.read_note, 1)
        }
    }

    /* The picture wall */

    private suspend fun ProtectedAccess.searchPictureWall(wall: BoundLocInfo) {
        if (player.flag(OlafVarBits.puzzle_done)) {
            passThroughWall(wall)
            return
        }
        runQuestSection(null, dialogue, "Attempting to open the picture wall")
        ifOpenMainModal(OlafInterfaces.skull_puzzle)
        for (lever in OlafComponents.levers) ifSetEvents(lever, -1..-1, IfEvent.Op1)
        for (disk in OlafVarBits.disks.indices) showDisk(disk)
    }

    private fun ProtectedAccess.showDisk(disk: Int) {
        val value = player.vars[OlafVarBits.disks[disk]]
        val turns = Math.floorMod(PUZZLE_SOLUTION[disk] - value, DISK_POSITIONS)
        val component = OlafComponents.disks[disk]
        player.client.write(
            IfSetAngle(
                component.interfaceId,
                component.component,
                DISK_ANGLE_X,
                turns * QUARTER_TURN,
                DISK_ZOOM,
            )
        )
    }

    private fun ProtectedAccess.pullLever(lever: ComponentType, disks: List<Int>) {
        if (player.flag(OlafVarBits.puzzle_done)) return
        ifSetAnim(lever, OlafSeqs.skull_lever)
        for (disk in disks) {
            val varbit = OlafVarBits.disks[disk]
            setVar(varbit, (player.vars[varbit] + 1) % DISK_POSITIONS)
            showDisk(disk)
        }
    }

    private fun ProtectedAccess.puzzleSolved(): Boolean =
        OlafVarBits.disks.withIndex().all { (disk, varbit) ->
            player.vars[varbit] % DISK_POSITIONS == PUZZLE_SOLUTION[disk]
        }

    private fun ProtectedAccess.confirmPuzzle() {
        ifSetAnim(OlafComponents.lever_confirm, OlafSeqs.skull_lever)
        if (!puzzleSolved()) {
            mes("Nothing happens.") // authored: the Wiki has no message for a wrong picture.
            return
        }
        ifClose()
        setVar(OlafVarBits.puzzle_done, 1)
        mes("Something in the wall goes 'clink'.")
    }

    /* The rotten walkway and the rusty gate */

    /** A barrel and three ropes fix the gap at [hotspot]; then the player walks over it. */
    private suspend fun ProtectedAccess.placeBarrel(hotspot: BoundLocInfo) {
        val gapX = hotspot.coords.x
        val varbit = if (gapX == GAP_1_X) OlafVarBits.walkway_1 else OlafVarBits.walkway_2
        if (!player.flag(varbit)) {
            if (!carries(OlafObjs.rope, ROPES_PER_BARREL)) {
                // authored: the Wiki gives 2 barrels and 6 ropes, so 3 ropes a barrel.
                mes("You need $ROPES_PER_BARREL ropes to tie the barrel in place.")
                return
            }
            invDel(inv, OlafObjs.barrel)
            invDel(inv, OlafObjs.rope, ROPES_PER_BARREL)
            setVar(varbit, 1)
            mes("You tie the barrel into the gap in the walkway.") // authored
        }
        val dir = if (player.coords.x < gapX) 1 else -1
        walkBridge(listOf(bridgeTile(gapX), bridgeTile(gapX + dir)))
    }

    private suspend fun ProtectedAccess.openGate() {
        if (player.coords.x > GATE_X) {
            // East to west needs no key (OSRS Wiki).
            walkBridge((GATE_X downTo BRIDGE_WEST_X).map(::bridgeTile) + WEST_LANDING)
            return
        }
        if (!player.flag(OlafVarBits.walkway_1) || !player.flag(OlafVarBits.walkway_2)) {
            mes("You need to repair the walkway before you can reach the gate.") // authored
            return
        }
        val key = OlafObjs.keys.firstOrNull { carries(it) }
        if (key == null) {
            mes("The gate is locked.") // authored
            return
        }
        ifOpenMainModal(OlafInterfaces.lock_gate)
        ifSetObj(OlafComponents.key_slot, key, KEY_ZOOM)
        for ((button, fits) in LOCK_BUTTONS) {
            ifSetObj(button, fits, KEY_ZOOM)
            ifSetEvents(button, -1..-1, IfEvent.Op1)
        }
    }

    private suspend fun ProtectedAccess.pickLock(fits: ObjType) {
        ifClose()
        if (!carries(fits)) {
            mes("That lock doesn't match your key.") // authored
            return
        }
        invDel(inv, fits)
        mes("The key turns in the lock and the gate swings open.") // authored
        if (player.coords.x < GATE_X || player.coords.z != BRIDGE_Z) telejump(bridgeTile(GATE_X))
        walkBridge((GATE_X + 1..BRIDGE_EAST_X).map(::bridgeTile) + EAST_LANDING)
    }

    private fun bridgeTile(x: Int): CoordGrid = CoordGrid(x, BRIDGE_Z, 0)

    /**
     * Walks the player tile by tile (ignoring collision: the gate and the repaired gaps). Every
     * walkway tile rolls the Wiki chance first; a slip washes the player out by Olaf. Returns
     * `false` on a fall.
     */
    private suspend fun ProtectedAccess.walkBridge(tiles: List<CoordGrid>): Boolean {
        for (tile in tiles) {
            if (tile.z == BRIDGE_Z && !rollWalkway()) {
                fallOffWalkway()
                return false
            }
            forceStep(player.coords, tile)
            delay(1)
        }
        return true
    }

    private fun ProtectedAccess.rollWalkway(): Boolean {
        val falls = player.vars[OlafVarBits.falls]
        val chance = stat(stats.agility) * 0.86 + 32.47 + falls * 2.4
        return gameRandom.randomDouble() * 100.0 < chance
    }

    private suspend fun ProtectedAccess.fallOffWalkway() {
        anim(OlafSeqs.fall_off_barrel)
        mes("You slip on the rotten walkway and fall into the sea!") // authored
        val falls = player.vars[OlafVarBits.falls]
        if (falls < MAX_FALLS) setVar(OlafVarBits.falls, falls + 1)
        delay(2)
        telejump(WASHED_UP)
        mes("You are washed up on the shore.") // authored
    }

    /** One server-side walk step (as the agility crossings do): the client sees a walk step. */
    private fun ProtectedAccess.forceStep(from: CoordGrid, to: CoordGrid) {
        if (player.isVisible) player.removeBlockWalkCollision(collision, from)
        player.lastProcessedCoord = from
        player.coords = to
        if (player.isVisible) player.addBlockWalkCollision(collision, to)
        player.lastMovement = player.currentMapClock
        player.pendingStepCount = 1
    }

    /* Sven's chest and Ulfric */

    private suspend fun ProtectedAccess.openChest() {
        when {
            state >= COMPLETE -> {
                if (carries(OlafObjs.parchment)) {
                    mes("The chest is empty.") // authored
                } else {
                    invAddOrDrop(objRepo, OlafObjs.parchment)
                    mes("You find another piece of parchment in the chest.") // authored
                }
            }
            state < MAP -> mes("The chest is locked.") // authored
            player.flag(OlafVarBits.killed_ulfric) -> {
                mes("You find a note in the chest...")
                delay(1)
                mes("...and a huge heap of treasure!")
                completeQuest(OLAFS_QUEST)
            }
            else -> raiseUlfric()
        }
    }

    private suspend fun ProtectedAccess.raiseUlfric() {
        val key = player.uid.packed
        val current = ulfrics[key]
        if (current != null && current.isSlotAssigned) {
            current.opPlayer2(player, aiInteractions)
            return
        }
        mes("You open the chest and the vengeful spirit of a fremennik captain appears!")
        val rise = Npc(npcTypes[OlafNpcs.ulfric_rise], ULFRIC_SPAWN)
        npcRepo.add(rise, RISE_TICKS)
        rise.anim(OlafSeqs.ulfric_rise)
        delay(RISE_TICKS)
        val ulfric = Npc(npcTypes[OlafNpcs.ulfric], ULFRIC_SPAWN)
        npcRepo.add(ulfric, ULFRIC_TICKS)
        ulfrics[key] = ulfric
        ulfric.say("Slay... Outlander... Intruder!")
        ulfric.opPlayer2(player, aiInteractions)
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        val type = event.npc.type
        val state = player.questState(OLAFS_QUEST)
        when {
            type.id == OlafNpcs.ulfric.id -> {
                ulfrics.remove(player.uid.packed)
                if (state in MAP until COMPLETE) {
                    VarPlayerIntMapSetter.set(player, OlafVarBits.killed_ulfric, 1)
                }
            }
            OlafNpcs.skeletons.any { it.id == type.id } -> {
                // Skeleton fremenniks always drop a gate key (OSRS Wiki), of a random shape.
                if (state < MAP) return
                if (OlafObjs.keys.any { player.inv.count(objTypes[it]) > 0 }) return
                val key = OlafObjs.keys[gameRandom.of(OlafObjs.keys.size)]
                objRepo.add(key, event.npc.coords, KEY_DROP_TICKS, player)
            }
        }
    }

    /* Leaving the cavern */

    private suspend fun ProtectedAccess.rollBoulder() {
        anim(OlafSeqs.boulder_push)
        delay(2)
        leaveCavern()
    }

    private fun ProtectedAccess.leaveCavern() {
        telejump(CAVE_EXIT)
    }

    /* Journal */

    /**
     * The journal snapshot (1-based Quick guide step) for the cavern part, where state stays 60.
     */
    private fun journalStep(player: Player): Int? {
        val state = player.questState(OLAFS_QUEST)
        fun carries(obj: ObjType): Boolean = player.inv.count(objTypes[obj]) > 0
        return when {
            state == STARTED -> if (carries(OlafObjs.logs)) 3 else 2
            state == CARVINGS -> if (player.flag(OlafVarBits.ingrid)) 5 else 4
            state != MAP -> null
            player.flag(OlafVarBits.killed_ulfric) -> 19
            player.coords.x > GATE_X && inCavern(player.coords) -> 18
            player.flag(OlafVarBits.walkway_1) && player.flag(OlafVarBits.walkway_2) -> 17
            player.flag(OlafVarBits.puzzle_done) ->
                if (player.inv.count(objTypes[OlafObjs.barrel]) > 0) 16 else 15
            !inCavern(player.coords) -> 9
            OlafObjs.keys.any { carries(it) } -> 13
            else -> 12
        }
    }

    private fun inCavern(at: CoordGrid): Boolean = at.x in CAVERN_X && at.z in CAVERN_Z

    companion object {
        /* Quest Helper's values. 70 is never written: QH puts the same solvePuzzleSteps at 60 and
         * 70 (the dig, the caverns, Ulfric, the chest), with Ulfric's kill on its own varbit
         * (olaf2_killed_ulfric), and nothing in it, the Wiki or the cache (no multinpc/multiloc on
         * olaf_quest_var) says what writes 70. */
        const val STARTED = 10
        const val CARVINGS = 20
        const val PRESENTS = 30
        const val PLANKS = 40
        const val FIRE_LIT = 50
        const val MAP = 60
        const val COMPLETE = 80

        private const val EMBERS = 1
        private const val WOODCUTTING_LEVEL = 50
        private const val FIREMAKING_LEVEL = 40
        private const val CHOP_TICKS = 3
        private const val REWARD_XP = 12000.0
        private const val REWARD_COINS = 20000
        private const val REWARD_RUBIES = 4

        /* The picture wall: disks top, left, right, bottom (olaf2_gate_disk_1..4). */
        private const val DISK_POSITIONS = 4
        private const val QUARTER_TURN = 512
        private const val DISK_ANGLE_X = 512
        private const val DISK_ZOOM = 420
        /**
         * Pulls each disk needs, from the Wiki's lever order right, up, left, down: right turns
         * left + right, up (top) turns top + left, left turns left + bottom, down (bottom) turns
         * top + bottom.
         */
        private val PUZZLE_SOLUTION = intArrayOf(2, 3, 1, 2)
        private const val TOP = 0
        private const val LEFT = 1
        private const val RIGHT = 2
        private const val BOTTOM = 3

        private val LEVERS by lazy {
            listOf(
                OlafComponents.lever_top to listOf(TOP, LEFT),
                OlafComponents.lever_left to listOf(LEFT, BOTTOM),
                OlafComponents.lever_bottom to listOf(TOP, BOTTOM),
                OlafComponents.lever_right to listOf(LEFT, RIGHT),
            )
        }

        /* The lock gate: square, cross, triangle, circle (the hexagon key), star. */
        private const val KEY_ZOOM = 400
        private val LOCK_BUTTONS by lazy {
            listOf(
                OlafComponents.square_lock to OlafObjs.keys[1],
                OlafComponents.cross_lock to OlafObjs.keys[0],
                OlafComponents.triangle_lock to OlafObjs.keys[2],
                OlafComponents.circle_lock to OlafObjs.keys[3],
                OlafComponents.star_lock to OlafObjs.keys[4],
            )
        }

        /* The walkway: z 10168, x 2720-2731; gaps at 2722 and 2724, the gate on 2725 east edge. */
        private const val BRIDGE_Z = 10168
        private const val BRIDGE_WEST_X = 2720
        private const val BRIDGE_EAST_X = 2731
        private const val GAP_1_X = 2722
        private const val GATE_X = 2725
        private const val ROPES_PER_BARREL = 3
        private const val MAX_FALLS = 127
        private val WEST_LANDING = CoordGrid(2719, 10167, 0)
        private val EAST_LANDING = CoordGrid(2732, 10167, 0)

        private const val RISE_TICKS = 3
        private const val ULFRIC_TICKS = 500
        private const val KEY_DROP_TICKS = 200

        /** Dig "next to" the windswept tree (2748,3734, 2x2; the Wiki map's dig spot 2748,3732). */
        private val DIG_X = 2746..2751
        private val DIG_Z = 3731..3737
        private val CAVERN_X = 2680..2760
        private val CAVERN_Z = 10100..10180
        // authored: the landing tile isn't documented; the cave floor's south-west end, from where
        // the Quick guide goes "all the way east in the tunnel and then north".
        private val CAVERN_LANDING = CoordGrid(2697, 10120, 0)
        /** Outside the cave mouth by Olaf (olaf2_dungeon_entrance at 2729,3734). */
        private val CAVE_EXIT = CoordGrid(2729, 3733, 0)
        /** "You will appear just north of Olaf" (Olaf 2724,3729). */
        private val WASHED_UP = CoordGrid(2724, 3731, 0)
        /** Ulfric's spawn (OSRS Wiki map), by his grave. */
        private val ULFRIC_SPAWN = CoordGrid(2740, 10159, 0)

        private const val TRIALS_DONE = "If The Fremennik Trials has been completed"
        private const val TRIALS_NOT_DONE = "If The Fremennik Trials has not been completed"
        private const val PRESENTS_DELIVERED =
            "Talking to Olaf after the presents have been delivered"
        private const val FOOD = "Alright, here, have some food. Now give me the map."
        private const val NO_FOOD = "Not a chance."
        /** "Not a chance." rows before the line both branches share ("Well, regardless..."). */
        private const val SHARED_ROWS = 3

        /** Transcript:Parchment (Olaf's Quest). */
        private const val PARCHMENT_TEXT =
            "Alas, we are lost. Our ship has been smashed against the rocks and we are floundering. Sven has ordered us to make for the hidden caves, but I do not think we will make it alive. The other ships have already gone down, along with the greater share of that cursed treasure. I commend my soul to the gods. -Ulfric Longbeard"

        val OLAFS_QUEST =
            QuestDef(
                name = "Olaf's Quest",
                varbit = { OlafVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf("12,000 Defence XP", "20,000 Coins", "4 Rubies", "Sven's parchment"),
                scrollObj = { OlafObjs.parchment },
                listRow = "quest_olafs",
            )
    }
}
