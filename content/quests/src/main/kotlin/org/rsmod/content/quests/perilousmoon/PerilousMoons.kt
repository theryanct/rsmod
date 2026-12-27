package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Inject
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Perilous Moons (OSRS Wiki, its Transcript and Quick guide). Progress is the cache varbit `pmoon_quest` with Quest
 * Helper's values (end state 36, the dbrow's):
 * - 0 Attala or Zuma at the gates of Cam Torum -> 2; 2 the quest's Sulphur Nagua -> 4; 4 back to Attala -> 5;
 * - 5..6 Jessamine in Cam Torum -> 7; 7 into Neypotzli -> 8; 8 Attala, Zuma and Jessamine at the murals -> 10;
 * - 10 the three camps -> 12; 12..14 Jessamine, the two talismans -> 15; 15 Nahta -> 16; 16 the blacksmith -> 17;
 * - 17 the talisman search -> 18; 18..22 Eyatlalli, then Jessamine -> 23; 23 the ritual items (24 scales, 25 tail,
 *   26 paste) -> 27; 27 Eyatlalli -> 28;
 * - 28..29 the three Moons (bosses: content/bosses/specs, moons/MoonsOfPeril.kt) -> 30 at Jessamine; 30 Zuma -> 31;
 *   31 Eyatlalli -> complete (36).
 *
 * Spec-driven: content/quests/specs/perilous_moons.toml; [PerilousMoonsHooks] the parts in Kotlin. This script is the
 * anchor.
 */
class PerilousMoons
@Inject
constructor(
    private val spec: QuestSpecRunner,
    private val pm: PerilousMoonsHooks,
    private val camp: PmCamp,
    private val build: PmBuild,
    private val search: PmSearch,
    private val talismans: PmTalismans,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(camp) { bindCamp() }
        with(build) { bindBuild() }
        with(search) { bindSearch() }
        with(pm) { bindNpcs() }
        PmPassages.register()
        with(spec) { bind(PERILOUS_MOONS, SPEC, PerilousMoons::class.java, pm.hooks().apply { with(talismans) { talismanHooks() } }) }
    }

    companion object {
        const val SPEC = "perilous_moons"

        /** "Yes." said at the gates: the quest's Sulphur Nagua. */
        const val STARTED = 2
        const val NAGUA_DEAD = 4
        /** Let into Cam Torum: Jessamine (5 and 6 alike in Quest Helper). */
        const val CAM_TORUM = 5
        const val CAM_TORUM_2 = 6
        const val TO_NEYPOTZLI = 7
        const val MURALS = 8
        const val CAMPS = 10
        /** The camps built: Jessamine and the two talismans (12..14 alike in Quest Helper). */
        const val CAMPS_BUILT = 12
        const val TALISMANS_1 = 13
        const val TALISMANS_2 = 14
        const val NAHTA = 15
        const val BLACKSMITH = 16
        const val SEARCH = 17
        const val EYATLALLI_FOUND = 18
        /** Eyatlalli met: Jessamine (19..22 alike in Quest Helper). */
        const val SHAKING = 19
        const val SHAKING_2 = 20
        const val SHAKING_3 = 21
        const val SHAKING_4 = 22
        const val RITUAL_ITEMS = 23
        const val SCALES_PLACED = 24
        const val TAIL_PLACED = 25
        const val PASTE_PLACED = 26
        const val RITUAL_DONE = 27
        const val TO_MOONS = 28
        const val TO_MOONS_2 = 29
        const val MOONS_DONE = 30
        const val ZUMA_DONE = 31
        const val COMPLETE = 36

        val PERILOUS_MOONS: QuestDef =
            QuestSpecs.load(SPEC).let { s ->
                QuestDef(
                    name = s.name,
                    varbit = { PmVarBits.quest },
                    complete = s.complete,
                    questPoints = s.questPoints,
                    rewards = s.rewards.lines,
                    scrollObj = { PmObjs.icosahedron },
                    listRow = "quest_perilousmoons",
                    // After the quest (Wiki: Eyatlalli on the east side of the Ancient Shrine, Attala in Cam Torum):
                    // their post-quest forms show by these vars; Zuma's in the Teomat shows at 36 by itself.
                    completionVars =
                        listOf(
                            CompletionVar({ PmVarBits.eyatlalli_postquest }, 1),
                            CompletionVar({ PmVarBits.attala_cam_torum }, 1),
                        ),
                )
            }
    }
}

internal object PmNpcs : NpcReferences() {
    val eyatlalli = find("pmoon_eyatlalli")
    val eyatlalli_vis = find("pmoon_eyatlalli_vis")
    val attala_gates = find("pmoon_attala_gates")
    val attala_vis = find("pmoon_attala_vis")
    val zuma_gates = find("pmoon_zuma_gates")
    val zuma_vis = find("pmoon_zuma_vis")
    val builders_plank = find("pmoon_digsite_workers_plank")
    val builders_plank_vis = find("pmoon_digsite_workers_plank_vis")
    val quest_nagua = find("pmoon_quest_nagua")
    val jessamine_camtorum = find("pmoon_jessica_camtorum")
    val jessamine_dungeon = find("pmoon_jessica_dungeon")
    val jessamine_vis = find("pmoon_jessica_vis")
    val attala_camtorum = find("pmoon_attala_camtorum")
    val attala_dungeon = find("pmoon_attala_dungeon")
    val zuma_camtorum = find("pmoon_zuma_camtorum")
    val zuma_dungeon = find("pmoon_zuma_dungeon")
    val builders_noplank = find("pmoon_digsite_workers_noplank")
    val builders_noplank_vis = find("pmoon_digsite_workers_noplank_vis")
    val nahta = find("cam_torum_shop_magic")
    val blacksmith = find("cam_torum_shop_blacksmith")
    /** After the quest: Attala in Cam Torum, Zuma upstairs in the Teomat, Eyatlalli at the Ancient Shrine. */
    val attala_cam_torum = find("cam_torum_attala")
    val zuma_teomat = find("zuma_teomat")
    val eyatlalli_postquest = find("pmoon_eyatlalli_postquest")
}

internal object PmVarBits : VarBitReferences() {
    val quest = find("pmoon_quest")
    val blue_dead = find("pmoon_boss_blue_dead")
    val blood_dead = find("pmoon_boss_blood_dead")
    val eclipse_dead = find("pmoon_boss_eclipse_dead")
    val camp_prison = find("pmoon_camp_1")
    val camp_earth = find("pmoon_camp_2")
    val camp_stream = find("pmoon_camp_3")
    val trap_1 = find("pmoon_lizard_trap_set_1")
    val trap_2 = find("pmoon_lizard_trap_set_2")
    val trap_3 = find("pmoon_lizard_trap_set_3")
    val eyatlalli_postquest = find("pmoon_eyatlalli_vis")
    val attala_cam_torum = find("vmq4_attala_cam_torum_market_vis")
}

internal object PmObjs : ObjReferences() {
    val icosahedron = find("pmoon_icosahedron")
    val knife = find("knife")
    val big_net = find("big_net")
    val rope = find("rope")
    val insect_net = find("hunting_butterfly_net")
    val pestle = find("pestle_and_mortar")
    val vial_water = find("vial_water")
    val grub = find("moonlight_grub")
    val paste = find("moonlight_grub_paste")
    val bream = find("bream_fish_raw")
    val scales = find("pmoon_fish_scales")
    val lizard = find("raw_lizard")
    val tail = find("pmoon_lizard_tail")
}
