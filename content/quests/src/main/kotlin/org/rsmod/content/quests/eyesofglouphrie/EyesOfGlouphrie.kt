package org.rsmod.content.quests.eyesofglouphrie

import jakarta.inject.Inject
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Eyes of Glouphrie (OSRS Wiki quick guide + transcript; Quest Helper's eyeglo_quest values).
 *
 * States (varbit eyeglo_quest, cache end 60): 0; 1 look around (eyeglo_bowl_seen +
 * eyeglo_machine_seen -> 2); 2 tell Brimstail; 5 see Hazelmere (10 his mind-speech story started);
 * 15 back to Brimstail (the violet pentagon); 20 the sabotage (machine multilocs on
 * eyeglo_machine_broken 1); 21 Brimstail told; 22 the damage inspected; 25 repaired
 * (eyeglo_machine_broken 0, locked); 27 (DISCS_GIVEN) Brimstail's discs (the four eyeglo_coin_value
 * targets are rolled); 30 front panel unlocked (eyeglo_machine_broken 2); 35 Brimstail on the
 * control panel; 36 the machine is running and the spies show (eyeglo_killed_eye_N 1); 40 Brimstail
 * sends you to the King; 45 the King knows; 50 all six spies dead (eyeglo_killed_eye_N 2); 60 King
 * Narnode's crystal saw seed. On completion the crystal bridge to the singing bowl appears
 * (eyeglo_crystal_bridge 1, a completion var: also raised at login for a quest finished before it).
 *
 * The machine and the exchanger use dialogue menus instead of their interfaces (manager-approved
 * "option B"; BACKLOG P3 has the real interfaces). The Wiki's rules are exact: a disc is worth its
 * colour (red 1 .. violet 7) times its sides (circle 1, triangle 3, square 4, pentagon 5); the
 * yellow circle never exists; Brimstail never hands out circles or red discs (bar his first two,
 * per the transcript); the exchanger takes at most 35 points at a time and gives the same total
 * back; the front panel takes one disc equal to the first number; the control panel takes 1, 2 and
 * 3 discs equal to the other three. Each use runs as one conversation: the discs leave the
 * inventory only when it succeeds, so nothing sits in the machine across a logout.
 *
 * Spec-driven: content/quests/specs/the_eyes_of_glouphrie.toml holds the talk, the bowl, the machine's ops, the glue
 * and the rewards; [EyesOfGlouphrieHooks] the parts in Kotlin. This script is the anchor.
 */
class EyesOfGlouphrie
@Inject
constructor(private val spec: QuestSpecRunner, private val eog: EyesOfGlouphrieHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        with(eog) { bindScenes() }
        with(spec) { bind(EYES_OF_GLOUPHRIE, SPEC, EyesOfGlouphrie::class.java, eog.hooks()) }
    }

    public companion object {
        public const val SPEC: String = "the_eyes_of_glouphrie"

        public const val STARTED: Int = 1
        public const val LOOKED: Int = 2
        public const val HAZELMERE: Int = 5
        public const val HAZELMERE_STORY: Int = 10
        public const val TOLD: Int = 15
        public const val SABOTAGED: Int = 20
        public const val SABOTAGE_TOLD: Int = 21
        public const val INSPECTED: Int = 22
        public const val REPAIRED: Int = 25
        public const val DISCS_GIVEN: Int = 27
        public const val UNLOCKED: Int = 30
        public const val PANEL_TOLD: Int = 35
        public const val OPERATIONAL: Int = 36
        public const val BRIMSTAIL_WARNED: Int = 40
        public const val KING_TOLD: Int = 45
        public const val ALL_KILLED: Int = 50
        public const val COMPLETE: Int = 60

        public const val MACHINE_LOCKED: Int = 0
        public const val MACHINE_BROKEN: Int = 1
        public const val MACHINE_FIXED: Int = 2
        public const val SPY_SHOWN: Int = 1
        public const val SPY_DEAD: Int = 2
        /** eyeglo_crystal_bridge: the bridge multilocs show the crystal bridge (Walk-across). */
        public const val BRIDGE_BUILT: Int = 1

        public const val EXCHANGE_MAX: Int = 35
        private const val MAX_TARGET = 63

        /** The four targets (1, 1, 2 and 3 random discs), each rerolled until it fits 6 bits. */
        public fun rollTargetValues(rng: GameRandom): IntArray {
            fun sum(n: Int): Int {
                var total: Int
                do total = (1..n).sumOf { rng.pick(OBTAINABLE).value } while (total > MAX_TARGET)
                return total
            }
            return intArrayOf(sum(1), sum(1), sum(2), sum(3))
        }

        /**
         * Every disc (Wiki colour x sides), the yellow circle included (it is never handed out).
         */
        public val DISCS: List<Disc> by lazy {
            COLOURS.flatMapIndexed { c, colour ->
                SHAPES.map { (shape, sides) -> Disc(EogObjs.disc(colour, shape), (c + 1) * sides) }
            }
        }

        /**
         * Discs the exchanger can give: all but the yellow circle (Wiki: "can never be obtained").
         */
        public val OBTAINABLE: List<Disc> by lazy {
            DISCS.filter { it.obj.id != EogObjs.disc("yellow", "circle").id }
        }

        /** Brimstail's random discs: no circles and no red ones (Wiki). */
        internal val BRIMSTAIL_DISCS: List<Disc> by lazy {
            DISCS.filter { it.obj.id !in EogObjs.circles && it.obj.id !in EogObjs.reds }
        }

        /**
         * [left] points in the largest obtainable discs (a red circle is worth 1, so it always
         * fits).
         */
        public fun change(left: Int): List<Disc> {
            val out = mutableListOf<Disc>()
            var rest = left
            val byValue = OBTAINABLE.sortedByDescending { it.value }
            while (rest > 0) {
                val disc = byValue.first { it.value <= rest }
                out += disc
                rest -= disc.value
            }
            return out
        }

        private val COLOURS = listOf("red", "orange", "yellow", "green", "blue", "indigo", "violet")
        private val SHAPES = listOf("circle" to 1, "triangle" to 3, "square" to 4, "pentagon" to 5)

        public val EYES_OF_GLOUPHRIE: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { EogVarbits.quest },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { EogObjs.violet_pentagon },
                    listRow = "quest_eyesofglouphrie",
                    completionVars =
                        (0 until 6).map { i -> CompletionVar({ EogVarbits.killed_eye[i] }, SPY_DEAD) } +
                            CompletionVar({ EogVarbits.machine_broken }, MACHINE_FIXED) +
                            CompletionVar({ EogVarbits.crystal_bridge }, BRIDGE_BUILT),
                )
            }
    }
}


/** A crystal disc: its obj and its Wiki value (colour x sides). */
public class Disc(public val obj: ObjType, public val value: Int)

public object EogNpcs : NpcReferences() {
    public val brimstail: NpcType = find("gnome_brimstail_1op")
    public val brimstails: List<NpcType> =
        listOf(find("gnome_brimstail_1op"), find("gnome_brimstail_2op"))
    public val hazelmere: NpcType = find("grandtree_hazelmere")
    public val kings: List<NpcType> =
        listOf(find("grandtree_narnode_1op"), find("grandtree_narnode_2ops"))
    public val glouphrie: NpcType = find("gnome_glouphrie")
    public val oaknock: NpcType = find("gnome_oaknock")
    public val healthorg: NpcType = find("eyeglo_king_healthorg")
    public val goblin: NpcType = find("eyeglo_goblin_soldier_1")

    /** Each spy: its multinpc base (eyeglo_killed_eye_N) and its revealed form. */
    public val spies: List<List<NpcType>> =
        (1..6).map { listOf(find("eyeglo_fluffie_$it"), find("eyeglo_fluffie_evil_$it")) }
}

public object EogLocs : LocReferences() {
    public val bowl = find("eyeglo_singing_bowl")
    public val panel = find("eyeglo_machine_clue_panel")
    public val machine_locked = find("eyeglo_gnome_machine_02_locked")
    public val machine_fixed = find("eyeglo_gnome_machine_02_fixed")
    public val exchanger = find("eyeglo_gnome_machine_03_fixed")
    /** How the bridge multilocs (eyeglo_brimstails_bridge_multiloc_north / _south) show once eyeglo_crystal_bridge is 1. */
    public val bridge = find("eyeglo_brimstails_bridge_fixed")
    public val broken =
        listOf(
            find("eyeglo_gnome_machine_02_broken"),
            find("eyeglo_gnome_machine_01_broken"),
            find("eyeglo_gnome_machine_03_broken"),
        )
}

public object EogObjs : ObjReferences() {
    public val violet_pentagon = find("eyeglo_violet_pentagon")
    public val red_square = find("eyeglo_red_square")
    public val yellow_triangle = find("eyeglo_yellow_triangle")
    public val mud_rune = find("mudrune")
    public val pestle_and_mortar = find("pestle_and_mortar")
    public val ground_mud_runes = find("eyeglo_ground_mud_runes")
    public val sap = find("ics_little_sap_bucket")
    public val magic_glue = find("eyeglo_magic_glue")
    public val oak_logs = find("oak_logs")
    public val maple_logs = find("maple_logs")
    public val hammer = find("hammer")
    public val saw = find("poh_saw")
    public val saw_seed = find("crystal_seed_old_small")
    public val crystal_saw = find("eyeglo_crystal_saw")

    private val discs: Map<String, ObjType> =
        listOf("red", "orange", "yellow", "green", "blue", "indigo", "violet")
            .flatMap { c ->
                listOf("circle", "triangle", "square", "pentagon").map { s -> "${c}_$s" }
            }
            .associateWith { find("eyeglo_$it") }

    public fun disc(colour: String, shape: String): ObjType = discs.getValue("${colour}_$shape")

    public val circles: Set<Int> by lazy {
        discs.filterKeys { it.endsWith("_circle") }.values.map { it.id }.toSet()
    }
    public val reds: Set<Int> by lazy {
        discs.filterKeys { it.startsWith("red_") }.values.map { it.id }.toSet()
    }
}

public object EogVarbits : VarBitReferences() {
    public val quest = find("eyeglo_quest")
    public val machine_broken = find("eyeglo_machine_broken")
    public val bowl_seen = find("eyeglo_bowl_seen")
    public val machine_seen = find("eyeglo_machine_seen")
    public val unlock_val = find("eyeglo_unlock_val")
    public val saw_charges = find("eyeglo_crystal_saw_charges")
    public val coin_value: List<VarBitType> = (1..4).map { find("eyeglo_coin_value_$it") }
    public val operate_val: List<VarBitType> = (1..3).map { find("eyeglo_operate${it}_val") }
    public val killed_eye: List<VarBitType> = (1..6).map { find("eyeglo_killed_eye_$it") }
    /** The bridge multilocs' var: 1 shows the crystal bridge to the singing bowl (a completion var). */
    public val crystal_bridge = find("eyeglo_crystal_bridge")
}
