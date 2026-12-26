package org.rsmod.content.quests.twilightspromise

import jakarta.inject.Inject
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Twilight's Promise (OSRS Wiki, its Transcript and Quick guide). Progress is the cache varbit `vmq2` with
 * Quest Helper's values (end state 50):
 * - 0 Ennius or Furia Tullus at the Sunrise Palace -> 4; 4 Metzli in the temple (6 met) -> 8 asked about the
 *   Prince; 8 the crypt behind the temple gate, Prince Itzla and Servius -> 12;
 * - 12 the twins in the palace, at Furia's crest line -> 14 (the Varlamore crest); 14..20 one step per knight task done (bazaar,
 *   cothon, pub, Colosseum, each with its own cache varbit: 1 talked, 2 the task's thing done, 3 reported);
 *   all four -> 22; 22 the twins (Judgement) -> 24;
 * - 24 the Kualti Headquarters chest -> 26 (the incriminating letter); reading it only marks it read
 *   (`vmq2_message_read`); 26 the twins, read, at the player's line naming Velam -> 28, Velam's judgement
 *   (30, 32) -> 34; 34 Regulus Cento's quetzal feed -> 36; 36 feeding Renu -> 38;
 * - 38 Renu to the Teomat -> 40; 40 the Prince -> 42; 42 Metzli in the library -> 44; 44 eight cultists ->
 *   46; 46 the Prince -> complete (50).
 *
 * The Varrock Regulus Cento (Children of the Sun's reward, `vmq2_first_travel`) takes the player on the first
 * trip to Fortis and back again from then on.
 *
 * Simplified (authored, noted): cutscenes are their Transcript dialogue; the letter is always in Velam's chest
 * (the Wiki: either of two, at random); Azali doesn't stop on the way (the Transcript's "Azali, occasionally");
 * Mezan's spar is in the Colosseum's training room, not its arena; Renu flies only Fortis and the Teomat (the
 * Quetzal Transport System's map is its own item); the cultists come one at a time and the guards' part of the
 * fight is left out.
 *
 * Spec-driven: content/quests/specs/twilights_promise.toml holds the talk, the crates, chests and Colosseum doors,
 * Azali's follow and the rewards; [TwilightsPromiseHooks] the parts in Kotlin; Mezan is a quest boss
 * (content/bosses/specs/mezan.toml). This script is the anchor.
 */
class TwilightsPromise
@Inject
constructor(private val spec: QuestSpecRunner, private val tp: TwilightsPromiseHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        with(tp) { bindScenes() }
        with(spec) { bind(TWILIGHTS_PROMISE, SPEC, TwilightsPromise::class.java, tp.hooks()) }
        with(tp) { bindLast() }
    }

    companion object {
        const val SPEC = "twilights_promise"

        /** "Yes." said, the twins' first chat not finished (the spec's resume point). */
        const val STARTED = 2
        const val TALK_METZLI = 4
        const val METZLI_MET = 6
        const val TO_CRYPT = 8
        const val PRINCE_MET = 10
        const val CREST = 12
        const val KNIGHTS = 14
        /** One, two and three of the four knight tasks reported. */
        const val KNIGHTS_1 = 16
        const val KNIGHTS_2 = 18
        const val KNIGHTS_3 = 20
        const val KNIGHTS_DONE = 22
        const val HQ = 24
        const val LETTER = 26
        const val LETTER_READ = 28
        const val JUDGEMENT = 30
        /** Velam judged, the twins' chat not finished (the spec's resume point). */
        const val JUDGED = 32
        const val REGULUS = 34
        const val FEED_RENU = 36
        const val FLY = 38
        const val TEOMAT = 40
        const val METZLI_LIBRARY = 42
        const val CULTISTS = 44
        const val CULTISTS_DONE = 46
        /** The guard gone with Servius, the prince's chat not finished (the spec's resume point). */
        const val GUARD_GONE = 48
        const val COMPLETE = 50

        const val TASK_DONE = 3

        /** `vmq2_first_travel` (cache multinpc of the Varrock Regulus): 1-2 Talk-to only, 3-4 Travel too. */
        const val FIRST_TRIP_OFFERED = 1
        const val FIRST_TRIP_ASKED = 2
        const val FIRST_TRIP_DONE = 3

        /** `vmq2_drunk_knight_vis` (cache multinpc): 1 at the pub, 2 following, 3 at the fountain. */
        const val AZALI_AT_PUB = 1
        const val AZALI_FOLLOWING = 2
        const val AZALI_AT_FOUNTAIN = 3

        /** `quetzal_fortis` (cache multinpc): 1 Renu takes feed, 2 green Renu with Travel. */
        const val RENU_FEED = 1
        const val RENU_GREEN = 2

        /** Authored (not Wiki): the lines of the ops around the quest that the Wiki gives no text for (TwilightsPromiseHooks). */
        const val CITIZEN_LINE = "Can't stop, I've shopping to do."
        const val NELTA_LINE = "May Ranul guide you through the darkness."
        const val SQUIRE_LINE = "One day I'll be a Knight of Varlamore, you'll see."
        const val SCROLLS_LINE = "The scrolls are old and faded. You can't make anything out."
        const val RENU_PET_LINE = "You pet Renu. She ruffles her feathers happily."

        /** Wiki: "Defeat the cultists"; the checklist and Quick guide: eight. */
        const val CULTIST_COUNT = 8

        /** Wiki: Crate (Twilight's Promise), x 1778 y 3149. */
        val WEAPONS_CRATE = CoordGrid(1778, 3149, 0)

        /** Quest Helper: the fountain step (1757, 3069); the spec's `at:` box is 3 tiles around it. */
        val FOUNTAIN = CoordGrid(1757, 3069, 0)

        /** Wiki: Quetzal Transport System, Civitas illa Fortis (1696, 3141) and The Teomat (1437, 3169); the landing is the free tile beside it. */
        val FORTIS_LANDING = CoordGrid(1696, 3141, 0)
        val RALOS_RISE_LANDING = CoordGrid(1435, 3169, 0)

        /** Wiki: Regulus Cento's Varrock map (3281, 3413); the spec's "Yes please." goes there. */
        val VARROCK_LANDING = CoordGrid(3281, 3413, 0)

        /** Beside Mezan in the Colosseum's training room (Wiki: 1804, 9522). */
        val SPAR_TILE = CoordGrid(1806, 9521, 0)

        val TWILIGHTS_PROMISE: QuestDef =
            QuestSpecs.load(SPEC).let { s ->
                QuestDef(
                    name = s.name,
                    varbit = { TpVarBits.quest },
                    complete = s.complete,
                    questPoints = s.questPoints,
                    rewards = s.rewards.lines,
                    scrollObj = { TpObjs.crest },
                    listRow = "quest_twilightspromise",
                    // Done, the Varrock Regulus has had his first trip: Travel from then on.
                    completionVars = listOf(CompletionVar({ TpVarBits.first_travel }, FIRST_TRIP_DONE)),
                )
            }
    }
}

internal object TpNpcs : NpcReferences() {
    val ennius_outer = find("vmq2_ennius_outer_palace")
    val furia_outer = find("vmq2_furia_outer_palace")
    val ennius_inner = find("vmq2_ennius_inner_palace")
    val furia_inner = find("vmq2_furia_inner_palace")
    val ennius_vis = find("vmq2_ennius_vis")
    val furia_vis = find("vmq2_furia_vis")
    val metzli_fortis = find("vmq2_metzli_fortis")
    val metzli_teomat = find("vmq2_metzli_teomat")
    val metzli_vis = find("vmq2_metzli_vis")
    val itzla_fortis = find("vmq2_itzla_fortis")
    val itzla_teomat = find("vmq2_itzla_teomat")
    val itzla_vis = find("vmq2_itzla_vis")
    val servius_fortis = find("vmq2_servius_fortis")
    val servius_teomat = find("vmq2_servius_teomat")
    val servius_vis = find("vmq2_servius_vis")
    val knight_1_bazaar = find("vmq2_knight_1_bazaar")
    val knight_1_vis = find("vmq2_knight_1_vis")
    val knight_2_bazaar = find("vmq2_knight_2_bazaar")
    val knight_2_vis = find("vmq2_knight_2_vis")
    val knight_3_cothon = find("vmq2_knight_3_cothon")
    val knight_3_vis = find("vmq2_knight_3_vis")
    val knight_4_pub = find("vmq2_knight_4_pub")
    val knight_4_vis = find("vmq2_knight_4_vis")
    val knight_5_pub = find("vmq2_knight_5_pub")
    val knight_5_follower = find("vmq2_knight_5_follower")
    val knight_5_fountain = find("vmq2_knight_5_fountain")
    val knight_5_drunk = find("vmq2_knight_5_drunk")
    val knight_5_vis = find("vmq2_knight_5_vis")
    val knight_6_colosseum = find("vmq2_knight_6_colosseum")
    val knight_6_vis = find("vmq2_knight_6_vis")
    val mezan_combat = find("vmq2_knight_6_combat")
    val citizen = find("vmq2_citizen")
    val citizen_vis = find("vmq2_citizen_vis")
    val nelta = find("varlamore_nelta_ranul_m_1")
    val squires = listOf(find("varlamore_squire_m_1"), find("varlamore_squire_m_2"))
    val guard = find("vmq2_guard_1")
    val regulus_fortis = find("vmq2_quetzal_keeper_fortis")
    val regulus_varrock = find("vmq2_quetzal_keeper_varrock")
    val regulus_varrock_1op = find("vmq2_quetzal_keeper_1op")
    val regulus_varrock_2op = find("vmq2_quetzal_keeper_2op")
    val primio_varrock = find("vmq2_quetzal_varrock")
    val primio_fortis = find("vmq2_quetzal_fortis")
    val renu_fortis = find("quetzal_fortis")
    val renu_teomat = find("quetzal_teomat")
    val cultists =
        listOf(
            find("vmq2_cultist_m_1"),
            find("vmq2_cultist_f_1"),
            find("vmq2_cultist_m_2"),
            find("vmq2_cultist_f_2"),
            find("vmq2_cultist_m_3"),
            find("vmq2_cultist_f_3"),
        )

    /** Each spawned multinpc base with the child that carries its Talk-to. */
    val forwarded: List<Pair<NpcType, NpcType>>
        get() =
            listOf(
                ennius_outer to ennius_vis,
                furia_outer to furia_vis,
                ennius_inner to ennius_vis,
                furia_inner to furia_vis,
                metzli_fortis to metzli_vis,
                metzli_teomat to metzli_vis,
                itzla_fortis to itzla_vis,
                itzla_teomat to itzla_vis,
                servius_fortis to servius_vis,
                servius_teomat to servius_vis,
                knight_1_bazaar to knight_1_vis,
                knight_2_bazaar to knight_2_vis,
                knight_3_cothon to knight_3_vis,
                knight_4_pub to knight_4_vis,
                knight_5_pub to knight_5_drunk,
                knight_5_follower to knight_5_drunk,
                knight_5_fountain to knight_5_vis,
                knight_6_colosseum to knight_6_vis,
                citizen to citizen_vis,
            )
}

internal object TpLocs : LocReferences() {
    val temple_stairs_top = find("vmq2_temple_stairs_top")
    val temple_stairs_bottom = find("vmq2_temple_stairs_bottom")
    val temple_gate = find("vmq2_temple_gate")
    val cothon_crate = find("vmq2_cothon_crate")
    val fallen_scrolls = find("dov_varrock_fallen_scrolls")
}

internal object TpObjs : ObjReferences() {
    val crest = find("vmq2_crest")
    val amulet = find("vmq2_amulet")
    val letter = find("vmq2_incriminating_letter")
    val feed = find("vmq2_quetzal_feed")
}

internal object TpVarBits : VarBitReferences() {
    val quest = find("vmq2")
    val bazaar_knights = find("vmq2_bazaar_knights")
    val cothon_knight = find("vmq2_cothon_knight")
    val pub_knights = find("vmq2_pub_knights")
    val colosseum_knight = find("vmq2_colosseum_knight")
    val given_crest = find("vmq2_given_crest")
    val message_read = find("vmq2_message_read")
    val first_travel = find("vmq2_first_travel")
    val drunk_knight_vis = find("vmq2_drunk_knight_vis")
    val quetzal_fortis = find("quetzal_fortis")
    val quetzal_teomat = find("quetzal_teomat")
    val itzla_teomat_vis = find("vmq3_itzla_vis")
    val varlamore_visited = find("varlamore_visited")
}
