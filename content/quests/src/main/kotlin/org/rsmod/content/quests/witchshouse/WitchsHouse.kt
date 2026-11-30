package org.rsmod.content.quests.witchshouse

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.sameSideOfWall
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Witch's House (OSRS Wiki). `ballquest` varp (cache db end state 7); our steps: 1 the boy's ball,
 * 3 the magnet on the mouse unlocked the garden door (QH 1-2: get the magnet, use it on the mouse;
 * 3-5 the shed and the experiment), 6 the witch's experiment beaten in her shed (four forms: glob,
 * spider, bear, wolf; each death brings the next), 7 complete (6,325 Hitpoints xp, 4 QP). 2 is
 * never written (QH 2 is the same step as 1).
 *
 * The door key is under the potted plant; the basement gate shocks bare hands (worn leather
 * gloves let you through) and its cupboard holds the magnet; cheese at the mouse hole brings the
 * mouse out. The shed key is in the garden fountain. The ball is the world's ground spawn in the
 * shed.
 *
 * Not done: Nora T. Hagg's garden patrol catching you (she just wanders); the basement boxes'
 * random leather gloves (bring your own).
 */
class WitchsHouse
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(WitchsHouse::class.java, "witchs_house") }

    override fun ScriptContext.startup() {
        JournalStages.register(WITCHS_HOUSE) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(WITCHS_HOUSE) {
            statAdvance(stats.hitpoints, REWARD_XP * xpMods.get(player, stats.hitpoints))
        }
        onNpcOpLabel(npcTypes, WhNpcs.boy, "Talk-to") { talkBoy(it) }
        // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
        onOpNpcU(WhNpcs.boy, WhObjs.ball) { talkBoy(it.npc) }
        onLocOpLabel(locTypes, WhLocs.pot, "Look-under") { lookUnderPot() }
        onLocOpLabel(locTypes, WhLocs.front_door, "Open") { frontDoor(it) }
        onLocOpLabel(locTypes, WhLocs.ladder_down, "Climb-down") { telejump(BASEMENT) }
        onLocOpLabel(locTypes, WhLocs.ladder_up, "Climb-up") { telejump(HOUSE) }
        for (gate in WhLocs.shock_gates) {
            onLocOpLabel(locTypes, gate, "Open") { shockGate(it) }
        }
        onLocOpLabel(locTypes, WhLocs.cupboard_shut, "Open") {
            locRepo.change(it, WhLocs.cupboard_open, CUPBOARD_TICKS)
        }
        onLocOpLabel(locTypes, WhLocs.cupboard_open, "Shut") {
            locRepo.change(it, WhLocs.cupboard_shut, CUPBOARD_TICKS)
        }
        onLocOpLabel(locTypes, WhLocs.cupboard_open, "Search") { searchCupboard() }
        onOpLocU(WhLocs.mouse_hole, WhObjs.cheese) { cheeseAtHole() }
        onOpNpcU(WhNpcs.mouse, WhObjs.magnet) { magnetOnMouse(it.npc) }
        onLocOpLabel(locTypes, WhLocs.garden_door, "Open") { gardenDoor(it) }
        onLocOpLabel(locTypes, WhLocs.fountain, "Check") { checkFountain() }
        onLocOpLabel(locTypes, WhLocs.shed_door, "Open") { shedDoor(it) }
        // The Wiki route also uses the key on the door.
        onOpLocU(WhLocs.shed_door, WhObjs.shed_key) { shedDoor(it.loc) }
        onOpObj3(WhObjs.ball) { takeBall(it.obj) }
        onEvent<NpcKilledEvent> { experimentKilled(this) }
    }

    /**
     * Quick guide steps that share a state. At [STARTED]: the magnet in hand (step 8), inside the
     * house or its basement (step 4; the diary, gate and gloves set nothing) and the door key
     * (step 3). At [DOOR_UNLOCKED] the shed key (step 13), at [DEFEATED] the ball (step 16). The
     * garden, shed and walk out are not told apart. `null`: the pinned step.
     */
    private fun journalStep(player: Player): Int? {
        val c = player.coords
        val inHouse = c.level == 0 && c.x in HOUSE_X && c.z in HOUSE_Z
        val inBasement = c.level == 0 && c.chebyshevDistance(BASEMENT) <= 10
        return when (player.questState(WITCHS_HOUSE)) {
            STARTED ->
                when {
                    WhObjs.magnet in player.inv -> 8
                    inHouse || inBasement -> 4
                    WhObjs.door_key in player.inv -> 3
                    else -> 2
                }
            DOOR_UNLOCKED -> if (WhObjs.shed_key in player.inv) 13 else 11
            DEFEATED -> if (WhObjs.ball in player.inv) 16 else 15
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(WITCHS_HOUSE)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(WITCHS_HOUSE, value)
    }

    private suspend fun ProtectedAccess.talkBoy(npc: Npc) {
        when {
            state == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player is below level 10 combat:" to {
                                    player.appearance.combatLevel < RECOMMENDED_COMBAT
                                }
                            ),
                        options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
                    )
                runQuestSection(npc, dialogue, "Getting started", hooks)
            }
            state == COMPLETE ->
                // authored: fallback line, the Wiki transcript has none
                startDialogue(npc) { chatNpc(happy, "Thanks again for getting my ball back!") }
            state == DEFEATED && carries(WhObjs.ball) -> {
                var given = false
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "You give the ball back." to {
                                    invDel(inv, WhObjs.ball)
                                    given = true
                                    false
                                }
                            )
                    )
                // The ball is handed over at the box: a closed chat still completes the quest.
                commitOnClose({
                    if (given && state == DEFEATED) {
                        completeQuest(WITCHS_HOUSE) // Rewards come from the reward hook.
                    }
                }) {
                    runQuestSection(npc, dialogue, "Finishing up", hooks)
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to him again")
        }
    }

    /* The house */

    private suspend fun ProtectedAccess.lookUnderPot() {
        if (carries(WhObjs.door_key)) {
            mes("You find nothing else under the flower pot.")
            return
        }
        runQuestSection(null, dialogue, "Searching the plant pot for the key")
        invAddOrDrop(objRepo, WhObjs.door_key)
    }

    private suspend fun ProtectedAccess.frontDoor(door: BoundLocInfo) {
        if (!carries(WhObjs.door_key) && !insideHouse()) {
            mes("The door is locked.")
            return
        }
        passThroughWall(door)
    }

    private fun ProtectedAccess.insideHouse(): Boolean {
        val c = player.coords
        return c.level == 0 && c.x in HOUSE_X && c.z in HOUSE_Z
    }

    private suspend fun ProtectedAccess.shockGate(gate: BoundLocInfo) {
        // Back out the way you came needs no gloves (a player inside without them was trapped).
        val landed = gateSide[player.uid.packed]
        // After a relog (new uid) or a restart the landing is forgotten: the cupboard's side of
        // the gate is the inside, so a player there still walks out without gloves.
        val inside =
            if (landed != null) player.coords.chebyshevDistance(landed) <= 1
            else sameSideOfWall(gate, player.coords, MAGNET_CUPBOARD)
        if (inside) {
            passThroughWall(gate)
            gateSide.remove(player.uid.packed)
            return
        }
        if (invTotal(worn, WhObjs.leather_gloves) == 0) {
            runQuestSection(null, dialogue, "Attempting to open the gate without correct gloves")
            return
        }
        passThroughWall(gate)
        gateSide[player.uid.packed] = player.coords
    }

    /** Where each player landed through the shock gate (the side they may leave from freely). */
    // transient: a forgotten landing falls back to the gate side of MAGNET_CUPBOARD (the inside).
    private val gateSide = HashMap<Int, CoordGrid>()

    private suspend fun ProtectedAccess.searchCupboard() {
        if (carries(WhObjs.magnet)) {
            mes("The cupboard is empty.")
            return
        }
        runQuestSection(null, dialogue, "Searching the cupboard for the magnet")
        invAddOrDrop(objRepo, WhObjs.magnet)
    }

    private suspend fun ProtectedAccess.cheeseAtHole() {
        if (state != STARTED) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, WhObjs.cheese)
        // The cheese is used: a closed chat still brings the mouse out.
        commitOnClose({
            // One mouse at a time (each cheese used to bring another).
            if (npcsNear(MOUSE_SPOT, 3).none { it.type.id == WhNpcs.mouse.id }) {
                npcRepo.add(Npc(npcTypes[WhNpcs.mouse], MOUSE_SPOT), MOUSE_TICKS)
            }
        }) {
            runQuestSection(null, dialogue, "After dropping cheese in front of the mouse hole")
        }
    }

    private suspend fun ProtectedAccess.magnetOnMouse(mouse: Npc) {
        if (state != STARTED) {
            mes(if (state == 0) "Nothing interesting happens." else "The garden door is already unlocked.")
            return
        }
        invDel(inv, WhObjs.magnet)
        // The magnet is used: a closed chat still unlocks the door.
        commitOnClose({
            if (mouse.isSlotAssigned) npcRepo.del(mouse, Int.MAX_VALUE)
            setState(DOOR_UNLOCKED)
        }) {
            runQuestSection(null, dialogue, "Using a magnet on the mouse")
        }
    }

    private suspend fun ProtectedAccess.gardenDoor(door: BoundLocInfo) {
        if (state < DOOR_UNLOCKED) {
            runQuestSection(null, dialogue, GARDEN_LOCKED)
            return
        }
        passThroughWall(door)
    }

    /* The garden and the shed */

    private suspend fun ProtectedAccess.checkFountain() {
        if (carries(WhObjs.shed_key)) {
            runQuestSection(null, dialogue, "Searching the fountain again whilst holding the key")
            return
        }
        runQuestSection(null, dialogue, "Searching the fountain in the garden")
        invAddOrDrop(objRepo, WhObjs.shed_key)
    }

    private suspend fun ProtectedAccess.shedDoor(door: BoundLocInfo) {
        if (!carries(WhObjs.shed_key)) {
            mes("The shed door is locked.")
            return
        }
        passThroughWall(door)
        // Any form still alive in the shed counts (it moves off the spawn tile while fighting).
        if (state == DOOR_UNLOCKED && npcsNear(EXPERIMENT_SPOT, 8).none { isExperiment(it) }) {
            spawn(0, EXPERIMENT_SPOT)
        }
    }

    private fun npcsNear(at: CoordGrid, radius: Int): Sequence<Npc> =
        npcRepo.findAll(ZoneKey.from(at), zoneRadius = 2).filter {
            it.coords.level == at.level && it.coords.chebyshevDistance(at) <= radius
        }

    private fun isExperiment(npc: Npc): Boolean = WhNpcs.forms.any { it.id == npc.type.id }

    private fun spawn(form: Int, at: CoordGrid) {
        npcRepo.add(Npc(npcTypes[WhNpcs.forms[form]], at), FORM_TICKS)
    }

    private fun experimentKilled(event: NpcKilledEvent) {
        val form = WhNpcs.forms.indexOfFirst { it.id == event.npc.type.id }
        if (form < 0) return
        val player = event.hero
        // Only a fight that belongs to this quest step chains (leftover forms just die).
        if (player.questState(WITCHS_HOUSE) != DOOR_UNLOCKED) return
        if (form < WhNpcs.forms.lastIndex) {
            spawn(form + 1, event.npc.coords)
            player.mes("The experiment shifts into a new form!")
            return
        }
        if (player.questState(WITCHS_HOUSE) == DOOR_UNLOCKED) {
            player.setQuestState(WITCHS_HOUSE, DEFEATED)
            player.mes("You have defeated the witch's experiment. You can take the ball now.")
        }
    }

    private suspend fun ProtectedAccess.takeBall(obj: Obj) {
        if (state < DEFEATED || state == COMPLETE) {
            mes("As you reach for the ball, you feel a strange weakness wash over you.")
            mes("Something is guarding it.")
            return
        }
        if (carries(WhObjs.ball)) {
            mes("You already have the ball.")
            return
        }
        if (inv.isFull() || !objRepo.del(obj)) return
        invAdd(inv, WhObjs.ball)
    }

    companion object {
        /* Quest Helper sync: 5 is never written: Quest Helper's 5 is the same step as 3 (the key, the diary, the
         * experiment's four forms) and nothing in it, the Wiki or the cache says what writes it. */
        const val STARTED = 1
        /** QH 3: the magnet on the mouse (QH 2's last step) unlocked the garden door. */
        const val DOOR_UNLOCKED = 3
        // Quest Helper (QH sync; Ryan completed it, 7 unchanged): 3-5 the experiment fight, 6 the ball back
        // to the boy (our DEFEATED, written when the last form dies).
        const val DEFEATED = 6
        const val COMPLETE = 7

        private const val RECOMMENDED_COMBAT = 10
        private const val REWARD_XP = 6325.0
        private const val CUPBOARD_TICKS = 200
        private const val MOUSE_TICKS = 50
        private const val FORM_TICKS = 300

        private val HOUSE_X = 2901..2907
        /** The basement's magnet cupboard (Wiki map), on the inside of the shock gate (2902,9874). */
        private val MAGNET_CUPBOARD = CoordGrid(2898, 9873, 0)
        private val HOUSE_Z = 3466..3476
        private val BASEMENT = CoordGrid(2906, 9876, 0)
        private val HOUSE = CoordGrid(2906, 3476, 0)
        private val MOUSE_SPOT = CoordGrid(2903, 3467, 0)
        private val EXPERIMENT_SPOT = CoordGrid(2936, 3464, 0)

        private const val GARDEN_LOCKED = "Attempting to open the garden door without unlocking it"

        val WITCHS_HOUSE =
            QuestDef(
                name = "Witch's House",
                varp = { WhVarps.ballquest },
                complete = COMPLETE,
                questPoints = 4,
                rewards = listOf("6,325 Hitpoints XP"),
                scrollObj = { WhObjs.ball },
            )
    }
}

// Every cache ref Witch's House uses (re-check after cache updates).

internal object WhNpcs : NpcReferences() {
    val boy = find("ballboy")
    val mouse = find("witchrat")
    val forms =
        listOf(
            find("shapeshifterglob"),
            find("shapeshifterspider"),
            find("shapeshifterbear"),
            find("shapeshifterwolf"),
        )
}

internal object WhLocs : LocReferences() {
    val pot = find("witchpot")
    val front_door = find("witchhousedoor")
    val garden_door = find("witchbackdoor")
    val shed_door = find("witchsheddoor")
    val fountain = find("witchfountain")
    val shock_gates = listOf(find("shockgatel"), find("shockgater"))
    val cupboard_shut = find("magnetcbshut")
    val cupboard_open = find("magnetcbopen")
    val mouse_hole = find("witchmousehole")
    val ladder_down = find("grim_witch_ladder_down")
    val ladder_up = find("grim_witch_ladder_up")
}

internal object WhObjs : ObjReferences() {
    val ball = find("ball")
    val door_key = find("witches_doorkey")
    val shed_key = find("witches_shedkey")
    val magnet = find("magnet")
    val cheese = find("cheese")
    val leather_gloves = find("leather_gloves")
}

internal object WhVarps : VarpReferences() {
    val ballquest = find("ballquest")
}
