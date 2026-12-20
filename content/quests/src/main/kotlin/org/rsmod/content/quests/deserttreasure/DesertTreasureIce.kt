package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.COMPLETE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Desert Treasure I, the Diamond of Ice (OSRS Wiki "Desert Treasure I", "Kamil";
 * `desert_treasure.dialogue` "Ice diamond"). `fd_icewarrior_subquest` follows Quest Helper: 1 sweet
 * food given to the troll child, 2 the deal, 3 Kamil dead, 4 both parents freed, 5 the diamond.
 * - The ice gate north of Trollheim stays frozen until the deal (`fd_trollchild_intro`: the
 *   child's first-time lines).
 * - Five ice trolls killed (`fd_icewarrior_trollskilled`, the cave entrance's ice multiloc) open
 *   the cave to Kamil's valley. Kamil killed -> 3.
 * - The ice ledge needs spiked boots worn; the small ice gate leads to the frozen parents
 *   (`troll_block_1/2`, "Smash-ice" -> `fd_icewarrior_dadfree/mumfree`); both free -> 4. The
 *   parents back at the gate (`troll_frozen_1/2`) and the child hand over the diamond -> 5.
 *
 * Simplified: the ledge, the small gate and the step-off land on the nearest free tile of the
 * level the Quest Helper steps use (no Shortest Path rows exist for them); smashing the ice takes
 * a fixed few ticks. Kamil's fight is spec `kamil`.
 */
class DesertTreasureIce
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val launcher: ProtectedAccessLauncher,
    private val fight: QuestBossFight,
    private val collision: CollisionFlagMap,
    private val lines: RayCastValidator,
) : PluginScript() {
    /** How many spells in a row Kamil has cast from afar. */
    // transient: only counts within his fight.
    private val castsFromAfar = WeakHashMap<Npc, Int>()

    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DesertTreasure::class.java, "desert_treasure") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Troll child" to DtIceNpcs.child_okay,
            "Troll father" to DtIceNpcs.dad,
            "Troll mother" to DtIceNpcs.mum,
            "Ice troll" to DtIceNpcs.ice_trolls.first(),
            "Kamil" to DtIceNpcs.kamil,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // The spawned base forwards to one child's conversations (crying or okay alike).
            register(npcTypes, DtIceNpcs.child_crying, DESERT_TREASURE, wants = { wantsIce() }) { talkChild(it) }
            forwardBase(npcTypes, DtIceNpcs.child_base, DtIceNpcs.child_crying)
            // Off the quest: the crying child before it, the thankful one after the diamond.
            default(npcTypes, DtIceNpcs.child_crying) {
                if (ice >= DIAMOND) play(it, "Talking to the troll child after receiving the ice diamond")
                else play(it, "Talking to the troll child")
            }
            default(npcTypes, DtIceNpcs.dad) { play(it, "Talking to the troll father at the ice gate") }
            default(npcTypes, DtIceNpcs.mum) { play(it, "Talking to the troll mother at the ice gate") }
            // B2-17: "Talking to the ice troll past the gate" is not bound: its npc (cache
            // i_troll_guard, Talk-to) has no Wiki spawn source (bound_npc_spawns). Backlog.
            register(npcTypes, DtIceNpcs.dad, DESERT_TREASURE, wants = { state in FIND_DIAMONDS until COMPLETE }) {
                talkParent(it, father = true)
            }
            register(npcTypes, DtIceNpcs.mum, DESERT_TREASURE, wants = { state in FIND_DIAMONDS until COMPLETE }) {
                talkParent(it, father = false)
            }
            forwardBase(npcTypes, DtIceNpcs.block_dad_base, DtIceNpcs.block_dad)
            forwardBase(npcTypes, DtIceNpcs.block_mum_base, DtIceNpcs.block_mum)
            forwardBase(npcTypes, DtIceNpcs.frozen_dad_base, DtIceNpcs.dad)
            forwardBase(npcTypes, DtIceNpcs.frozen_mum_base, DtIceNpcs.mum)
            // The ledge's blocks forward here too: once freed, the parent's own lines.
            default(npcTypes, DtIceNpcs.block_dad) {
                if (player.vars[DtIceVarBits.dad_free] == 1) talkParent(it, father = true) else startDialogue { mesbox(FROZEN) }
            }
            default(npcTypes, DtIceNpcs.block_mum) {
                if (player.vars[DtIceVarBits.mum_free] == 1) talkParent(it, father = false) else startDialogue { mesbox(FROZEN) }
            }
        }
        // Op events key on the spawned base npc (the multinpc), not the shown child.
        onOpNpc2(DtIceNpcs.block_dad_base) { smash(father = true) }
        onOpNpc2(DtIceNpcs.block_mum_base) { smash(father = false) }
        for (food in DtIceObjs.sweet) {
            onOpNpcU(DtIceNpcs.child_base, food()) { feed(it.npc, food()) }
        }
        fight.start(this, "kamil", hooks = mapOf("step_beside" to ::stepBeside))
        onOpLoc1(DtIceLocs.gate_left) { iceGate() }
        onOpLoc1(DtIceLocs.gate_right) { iceGate() }
        for (blocked in DtIceLocs.cave_blocked) onOpLoc1(blocked) { startDialogue { mesbox(CAVE_ICED) } }
        onOpLoc1(DtIceLocs.ledge) { ledge(it.loc.coords.level) }
        onOpLoc1(DtIceLocs.gate_small_left) { smallGate() }
        onOpLoc1(DtIceLocs.gate_small_right) { smallGate() }
        onOpLoc1(DtIceLocs.ledge_top) { telejumpNear(STEP_OFF, radius = 3) }
        onEvent<NpcKilledEvent> {
            val id = npc.type.id
            when {
                id == DtIceNpcs.kamil.id -> kamilKilled(hero)
                DtIceNpcs.ice_trolls.any { it.id == id } -> trollKilled(hero)
            }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    private val ProtectedAccess.ice: Int
        get() = player.vars[DtIceVarBits.ice]

    private fun ProtectedAccess.setIce(value: Int) {
        VarPlayerIntMapSetter.set(player, DtIceVarBits.ice, value)
    }

    private fun ProtectedAccess.wantsIce(): Boolean =
        state in FIND_DIAMONDS until COMPLETE &&
            (ice < DIAMOND || !owns(DtIceObjs.diamond) && player.vars[DtIceVarBits.column_ice] == 0)

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) + invTotal(bank, obj) > 0

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(section)
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(hooks, speakers).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    /* The troll child */

    private suspend fun ProtectedAccess.talkChild(npc: Npc) {
        when (ice) {
            0 -> play(npc, "Talking to the troll child")
            FED -> {
                var yes = false
                play(npc, "Talking to the troll child after giving them sweet food", SimpleQuestHooks(options = mapOf("Yes" to { yes = true })))
                if (yes && ice == FED) setIce(DEAL)
            }
            DEAL,
            KAMIL_DEAD -> play(npc, "Talking to the troll child after agreeing to help")
            PARENTS_FREE -> handOver(npc)
            else ->
                if (owns(DtIceObjs.diamond) || player.vars[DtIceVarBits.column_ice] == 1) {
                    play(npc, "Talking to the troll child after receiving the ice diamond")
                } else {
                    play(npc, "Talking to the troll child after losing the ice diamond")
                    invAddOrDrop(objRepo, DtIceObjs.diamond)
                }
        }
    }

    private suspend fun ProtectedAccess.feed(npc: Npc, food: ObjType) {
        if (ice != 0 || state !in FIND_DIAMONDS until COMPLETE) {
            play(npc, "Giving the troll child an item other than sweet food")
            return
        }
        if (!invDel(inv, food, 1).success) return
        play(npc, "Giving the troll child sweet food")
        setIce(FED)
    }

    /** The family reunion (Wiki: the parents and the child at the gate), then the diamond. */
    private suspend fun ProtectedAccess.handOver(npc: Npc) {
        play(npc, "Talking to the troll parents after freeing them")
        invAddOrDrop(objRepo, DtIceObjs.diamond)
        setIce(DIAMOND)
    }

    /* The parents */

    private suspend fun ProtectedAccess.talkParent(npc: Npc, father: Boolean) {
        val dad = player.vars[DtIceVarBits.dad_free] == 1
        val mum = player.vars[DtIceVarBits.mum_free] == 1
        when {
            ice == PARENTS_FREE -> handOver(npc)
            ice >= DIAMOND ->
                play(npc, if (father) "Talking to the troll father at the ice gate" else "Talking to the troll mother at the ice gate")
            father && !mum -> play(npc, "Talking to the troll father before freeing the troll mother")
            !father && !dad -> play(npc, "Talking to the troll mother before freeing the troll father")
            else -> play(npc, "Talking to the troll parents after freeing them").also { setIceIfBothFree() }
        }
    }

    private fun ProtectedAccess.setIceIfBothFree() {
        val both = player.vars[DtIceVarBits.dad_free] == 1 && player.vars[DtIceVarBits.mum_free] == 1
        if (both && ice == KAMIL_DEAD) setIce(PARENTS_FREE)
    }

    private suspend fun ProtectedAccess.smash(father: Boolean) {
        if (ice < KAMIL_DEAD || state !in FIND_DIAMONDS until COMPLETE) {
            startDialogue { mesbox(FROZEN) }
            return
        }
        delay(SMASH_TICKS)
        VarPlayerIntMapSetter.set(player, if (father) DtIceVarBits.dad_free else DtIceVarBits.mum_free, 1)
        setIceIfBothFree()
        if (ice == PARENTS_FREE) {
            mes("You shatter the ice. The trolls head back to their son at the gate.") // Authored (not Wiki).
            return
        }
        val section =
            if (father) "Talking to the troll father before freeing the troll mother"
            else "Talking to the troll mother before freeing the troll father"
        play(null, section)
    }

    /* The gates, the cave and the ledge */

    private suspend fun ProtectedAccess.iceGate() {
        val west = player.coords.x <= GATE_WEST_X
        if (west && (ice < DEAL || state !in FIND_DIAMONDS..COMPLETE)) {
            startDialogue { mesbox("The bars are frozen tightly shut and a sturdy layer of ice prevents you from slipping through.") }
            return
        }
        if (west && player.vars[DtIceVarBits.child_intro] == 0) {
            VarPlayerIntMapSetter.set(player, DtIceVarBits.child_intro, 1)
            play(null, "Entering the ice gate for the first time")
        }
        startDialogue { mesbox("You squeeze through the large icy bars of the gate.") }
        telejump(if (west) GATE_EAST else GATE_WEST)
    }

    private suspend fun ProtectedAccess.ledge(level: Int) {
        if (level > 0) {
            telejumpNear(LEDGE_BOTTOM, radius = 3)
            return
        }
        if (player.worn[Wearpos.Feet.slot]?.id != DtIceObjs.spiked_boots.id) {
            play(null, "Trying to climb the ice ledge without wearing spiked boots")
            return
        }
        telejumpNear(LEDGE_TOP, radius = 3)
    }

    private suspend fun ProtectedAccess.smallGate() {
        startDialogue { mesbox("You Squeeze through the large icy bars of the gate.") }
        telejumpNear(PARENTS_LEDGE, radius = 3)
    }

    /* Kills */

    private fun trollKilled(player: Player) {
        if (player.vars[DtIceVarBits.ice] < DEAL || player.questState(DESERT_TREASURE) !in FIND_DIAMONDS until COMPLETE) return
        val killed = player.vars[DtIceVarBits.trolls_killed]
        if (killed >= TROLLS) return
        VarPlayerIntMapSetter.set(player, DtIceVarBits.trolls_killed, killed + 1)
        launcher.launch(player) { startDialogue { mesbox("A chunk of ice falls away from the cave entrance.") } }
    }

    /** Every second spell from afar: to a free tile next to [target], with nothing between the two. */
    private fun stepBeside(npc: Npc, target: Player) {
        val casts = (castsFromAfar[npc] ?: 0) + 1
        castsFromAfar[npc] = casts % CASTS_BEFORE_STEP
        if (casts < CASTS_BEFORE_STEP) return
        val tile =
            AgrithNaNa.beside(target.coords, size = 1, from = npc.coords).firstOrNull {
                collision[it.x, it.z, it.level] and TAKEN == 0 && lines.hasLineOfWalk(it, target.coords)
            }
        if (tile != null) npc.telejump(collision, tile)
    }

    private fun kamilKilled(player: Player) {
        if (player.vars[DtIceVarBits.ice] != DEAL) return
        VarPlayerIntMapSetter.set(player, DtIceVarBits.ice, KAMIL_DEAD)
        launcher.launch(player) { play(null, "After defeating Kamil") }
    }

    companion object {
        const val FED = 1
        const val DEAL = 2
        const val KAMIL_DEAD = 3
        const val PARENTS_FREE = 4
        const val DIAMOND = 5

        private const val TROLLS = 5
        private const val CASTS_BEFORE_STEP = 2
        private const val TAKEN =
            CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        private const val SMASH_TICKS = 3
        private const val FROZEN = "There is a thick layer of ice covering this troll. You will have to find some way of shattering it."
        private const val CAVE_ICED = "The entrance to the cave is covered in too much ice to get through."

        /** The ice gate (icegate_left/right, 2838,3736-3740): data rows land at 2837 / 2839,3739. */
        private const val GATE_WEST_X = 2837
        private val GATE_WEST = CoordGrid(2837, 3739, 0)
        private val GATE_EAST = CoordGrid(2839, 3739, 0)
        /** The ice ledge (2837-2838,3804, levels 0 and 1; QH 2837,3804). */
        private val LEDGE_BOTTOM = CoordGrid(2837, 3802, 0)
        /** Below the top ledge's climb (2838,3804,1): its ice floor lies south of it, open air north. */
        private val LEDGE_TOP = CoordGrid(2838, 3803, 1)
        /** Past the small gate (QH 2854,3811,1) up to the parents' ledge (QH 2826,3808,2). */
        private val PARENTS_LEDGE = CoordGrid(2850, 3809, 2)
        /** The top ledge's Step-off (trollrescue_blankmodel2 2852,3809,2) back to the small gate. */
        private val STEP_OFF = CoordGrid(2855, 3810, 1)
    }
}

internal object DtIceNpcs : NpcReferences() {
    /** The troll child at the ice gate (multinpc on `fd_icewarrior_subquest`). */
    val child_base = find("fourdiamonds_troll_child")
    val child_crying = find("fourdiamonds_troll_child_crying")
    val child_okay = find("fourdiamonds_troll_child_okay")
    val kamil = find("icediamond_icewarrior")
    val block_dad_base = find("troll_block_1")
    val block_mum_base = find("troll_block_2")
    val block_dad = find("fd_trollblock1")
    val block_mum = find("fd_trollblock2")
    /** The freed parents back at the gate (multinpcs on the subquest, shown from 4). */
    val frozen_dad_base = find("troll_frozen_1")
    val frozen_mum_base = find("troll_frozen_2")
    val dad = find("fd_troll_dad")
    val mum = find("fd_troll_mum")
    val ice_trolls =
        listOf(
            find("trollrescue_icetroll_melee1"),
            find("trollrescue_icetroll_melee2"),
            find("trollrescue_icetroll_melee3"),
            find("trollrescue_icetroll_melee4"),
            find("trollrescue_icetroll_melee5"),
            find("trollrescue_icetroll_melee6"),
            find("trollrescue_icetroll_melee7"),
        )
}

internal object DtIceLocs : LocReferences() {
    val gate_left = find("icegate_left")
    val gate_right = find("icegate_right")
    /** The cave entrance under ice (multiloc children for 0-4 trolls killed). */
    val cave_blocked =
        listOf(
            find("trollrescue_troll_cave_entrance1"),
            find("trollrescue_troll_cave_entrance2"),
            find("trollrescue_troll_cave_entrance3"),
            find("trollrescue_troll_cave_entrance4"),
            find("trollrescue_troll_cave_entrance5"),
        )
    val ledge = find("trollrescue_blankmodel")
    val ledge_top = find("trollrescue_blankmodel2")
    val gate_small_left = find("icegate_left_small")
    val gate_small_right = find("icegate_right_small")
}

internal object DtIceObjs : ObjReferences() {
    val diamond = find("fd_icediamond")
    val spiked_boots = find("death_spikedboots")
    private val cake = find("cake")
    private val partial_cake = find("partial_cake")
    private val cake_slice = find("cake_slice")
    private val chocolate_cake = find("chocolate_cake")
    private val partial_chocolate_cake = find("partial_chocolate_cake")
    private val chocolate_slice = find("chocolate_slice")
    private val chocolate_bar = find("chocolate_bar")

    /** Sweet food the child takes (Wiki: cake or chocolate). */
    val sweet: List<() -> ObjType> =
        listOf(
            { cake },
            { partial_cake },
            { cake_slice },
            { chocolate_cake },
            { partial_chocolate_cake },
            { chocolate_slice },
            { chocolate_bar },
        )
}

internal object DtIceVarBits : VarBitReferences() {
    val ice = find("fd_icewarrior_subquest")
    val trolls_killed = find("fd_icewarrior_trollskilled")
    val dad_free = find("fd_icewarrior_dadfree")
    val mum_free = find("fd_icewarrior_mumfree")
    val child_intro = find("fd_trollchild_intro")
    val column_ice = find("fd_column_ice")
}
