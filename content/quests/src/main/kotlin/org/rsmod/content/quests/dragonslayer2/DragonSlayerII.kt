package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onIfModalDrag
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.animalmagnetism.AnimalMagnetism.Companion.ANIMAL_MAGNETISM
import org.rsmod.content.quests.bonevoyage.BoneVoyage.Companion.BONE_VOYAGE
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.ghostsahoy.GhostsAhoy.Companion.GHOSTS_AHOY
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II (OSRS Wiki walkthrough + transcript; Quest Helper's `ds2` values). Spec-driven:
 * content/quests/specs/dragon_slayer_ii.toml holds the talk and the locs of chapters 1-3, DragonSlayerIIHooks the parts
 * the spec calls. This script is the anchor.
 *
 * States (varbit ds2, cache end 215): 0; 5 Dallas at Musa Point; 10 Dallas in Elvarg's lair; 15 look around (the
 * blockage, Investigate); 16 the blockage found (mine it with a pickaxe); 17 the tunnel open (the laboratory scene plays
 * on entering); 18 in the laboratory (inspect the mural); 22 the Spawn out of the strange egg (kill it); 25 the mural
 * again; 30 Dallas about the mural; 35 to the House on the Hill on Fossil Island.
 *
 * Chapter 2 (walkthrough "The House on the Hill"): 35 Dallas in the house's basement; 40 the 24 map pieces (five finds,
 * handed to Dallas: `fossil_map_piece_*`); 45 the map puzzle ([Ds2FossilMap]); 50 solved (Dallas: "Finishing the map");
 * 55 find Jardric for a boat.
 *
 * Chapter 3 ("To Lithkren!"): 60 build the rowboat on the west coast (8 oak planks, 10 swamp paste, 12 nails, a hammer
 * and a saw; Jardric and Dallas wait there); 65 built ("Are you ready to go?"); 75 Dallas at the Ancient Doors under
 * Lithkren; 80 look around (the charred skeleton gives Aivas' diary); 81 the diary found; 85 read; 90 find Bob the cat
 * (the next chapter).
 */
class DragonSlayerII
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val spec: QuestSpecRunner,
    private val ds2: DragonSlayerIIHooks,
) : PluginScript() {
    override fun ScriptContext.startup() {
        JournalStages.register(DRAGON_SLAYER_II) { journalStep(it) }
        with(spec) { bind(DRAGON_SLAYER_II, SPEC, DragonSlayerII::class.java, ds2.hooks()) }
        // Aivas' diary: Read is a held op (the spec's obj interacts take `use` only).
        check(onHeldOpLabel(objTypes, Ds2Objs.diary, "Read") { with(ds2) { readDiary() } }) { "DS2: lithkren_diary has no Read op" }
        onIfModalButton(Ds2Components.grid) { with(ds2) { rotatePiece(it.comsub, it.op) } }
        onIfModalDrag(Ds2Components.grid) { with(ds2) { swapPieces(it.selectedSlot, it.targetSlot) } }
    }

    /** The Quick guide step each stage is on (quest_dragonslayer2.journal). */
    private fun journalStep(player: Player): Int? =
        when (player.questState(DRAGON_SLAYER_II)) {
            STARTED -> 2
            LAIR -> 3
            in LOOK_AROUND..TUNNEL -> 4
            in LAB_FOUND until SPAWN_KILLED -> 5
            SPAWN_KILLED -> 6
            MURAL_SEEN -> 7
            FOSSIL -> 8
            in PIECES until PUZZLE -> 9
            in PUZZLE until MAP_SOLVED -> 10
            MAP_SOLVED -> 11
            JARDRIC -> 12
            in BUILD_BOAT until BOAT_BUILT -> 13
            in BOAT_BUILT until DOORS -> 14
            // 16-17 are the dungeon route (no stage of their own).
            DOORS -> 15
            in LOOK_AROUND_DOORS until DIARY_READ -> 18
            DIARY_READ -> 19
            FIND_BOB -> 20
            SOPHANEM -> 21
            // 22 is the Quick guide's "bring your seal of passage" note.
            ONEIROMANCER -> 23
            POTION -> potionStep(player)
            IN_DREAM -> 27
            ROBERT -> 28
            in ROBERT_KILLED until KEYS -> 29
            KEYS -> 30
            else -> null
        }

    /** Quick guide 24-26: crush the rune, make the potion, the brazier (by what the player holds). */
    private fun potionStep(player: Player): Int {
        fun holds(obj: ObjType) = player.inv.objs.any { it != null && it.isType(obj) }
        return when {
            holds(Ds2DreamObjs.dream_potion) -> 26
            holds(Ds2Objs.ground_astral) || holds(Ds2Objs.dream_vial_herb) -> 25
            else -> 24
        }
    }
    /** One spot's map pieces: each obj with the varbit flagging it handed to Dallas. */
    internal class MapPiece(val obj: ObjType, val given: VarBitType)

    internal class MapFind(val loc: org.rsmod.game.type.loc.LocType, val pieces: List<MapPiece>)

    /**
     * The release gate (manager 2026-12-13): the start is refused while this is off, until the
     * Ungael key piece, the voyage and Galvek (PRs 4-6) make the quest completable. Tests flip it.
     *
     * Checklist before the flag flips: strict DS2 must pass with no strict_gate_baseline row.
     */
    public object Ds2Release {
        @Volatile public var open: Boolean = false
    }

    public companion object {
        public const val STARTED: Int = 5
        public const val LAIR: Int = 10
        public const val LOOK_AROUND: Int = 15
        public const val BLOCKAGE: Int = 16
        public const val TUNNEL: Int = 17
        public const val LAB_FOUND: Int = 18
        public const val SPAWN: Int = 22
        public const val SPAWN_KILLED: Int = 25
        public const val MURAL_SEEN: Int = 30
        public const val FOSSIL: Int = 35
        public const val PIECES: Int = 40
        public const val PUZZLE: Int = 45
        public const val MAP_SOLVED: Int = 50
        public const val JARDRIC: Int = 55
        public const val BUILD_BOAT: Int = 60
        public const val BOAT_BUILT: Int = 65
        public const val DOORS: Int = 75
        public const val LOOK_AROUND_DOORS: Int = 80
        public const val DIARY_FOUND: Int = 81
        public const val DIARY_READ: Int = 85
        public const val FIND_BOB: Int = 90
        public const val SOPHANEM: Int = 95
        public const val ONEIROMANCER: Int = 100
        public const val POTION: Int = 105
        public const val IN_DREAM: Int = 110
        public const val ROBERT: Int = 111
        public const val ROBERT_KILLED: Int = 115
        public const val MEMORIES: Int = 120
        public const val KEYS: Int = 125
        /** 126-129: how many of the four key pieces are found (Quest Helper's goAndForgeTheKey). */
        public const val ONE_PIECE: Int = 126
        public const val TWO_PIECES: Int = 127
        public const val THREE_PIECES: Int = 128
        public const val ALL_PIECES: Int = 129
        /** Dallas and Bob told the pieces are found: forge the key (Quest Helper's goForgeKey). */
        public const val FORGE: Int = 130
        /** The dragon key remade at the Ancient Cavern's forge (Quest Helper goOpenDoorWithKey). */
        public const val KEY_FORGED: Int = 135
        /** The dragon key in the Ancient Doors: into the vault (Quest Helper openDoorWithoutKey). */
        public const val DOORS_OPEN: Int = 140
        /** Out of the vault with Bob; Dallas lost (Quest Helper goTalkToBobAfterRelease). */
        public const val BOB_ESCAPED: Int = 150
        /** Bob and Jardric gone for help: see King Roald (Quest Helper talkToRoald). */
        public const val SEE_ROALD: Int = 155
        /** Roald's errand: Brundt, Sir Amik and King Lathas (Quest Helper recruitTheTeam). */
        public const val RECRUIT: Int = 160
        /** All three agreed: the dining room (Quest Helper enterVarrockDiningRoom). */
        public const val LEADERS_GATHERED: Int = 161
        /** The meeting held: Bob outside (Quest Helper talkToBobAfterDiningRoom). */
        public const val MEETING_DONE: Int = 165
        /** To the fleet at Rellekka (Quest Helper takeBoatToUngael). */
        public const val TO_THE_FLEET: Int = 170
        /** Galvek dead, the battle won: tell Alec (Quest Helper talkToAlecToFinish 205/210). */
        public const val FINISHING: Int = 205

        /** The pieces found (each piece's own varbit at its "has the piece" value, as in Quest Helper). */
        internal fun piecesFound(player: Player): Int =
            listOf(
                    player.vars[Ds2KeyVarBits.mory] >= Ds2Keys.PIECE,
                    player.vars[Ds2CryptVarBits.zeah] >= Ds2Crypt.PIECE,
                    player.vars[Ds2MazeVarBits.karam] >= Ds2Maze.PIECE,
                    player.vars[Ds2KeyVarBits.frem] >= FREM_PIECE,
                )
                .count { it }

        /** After a piece: the main state counts them, 125 + found (to 129), until the forge. */
        internal fun countPieces(player: Player) {
            val state = player.questState(DRAGON_SLAYER_II)
            if (state !in KEYS until FORGE) return
            val target =
                when (piecesFound(player)) {
                    0 -> KEYS
                    1 -> ONE_PIECE
                    2 -> TWO_PIECES
                    3 -> THREE_PIECES
                    else -> ALL_PIECES
                }
            if (target > state) player.setQuestState(DRAGON_SLAYER_II, target)
        }

        /** ds2_frem at the Ungael piece (Quest Helper: hasTheFremennikKeyPiece 35). */
        private const val FREM_PIECE = 35

        public const val COMPLETE: Int = 215

        public const val REQUIRED_QP: Int = 200
        private const val SPEC = "dragon_slayer_ii"

        public val REQUIRED_SKILLS: List<Pair<StatType, Int>> by lazy {
            listOf(
                stats.magic to 75,
                stats.smithing to 70,
                stats.mining to 68,
                stats.crafting to 62,
                stats.agility to 60,
                stats.thieving to 60,
                stats.construction to 50,
                stats.hitpoints to 50,
            )
        }

        internal val REQUIRED_QUESTS: List<QuestDef> by lazy {
            listOf(LEGENDS_QUEST, DREAM_MENTOR, ANIMAL_MAGNETISM, GHOSTS_AHOY, BONE_VOYAGE, CLIENT_OF_KOUREND, TOTC)
        }

        /** Walkthrough + Quest Helper: where each of the 24 map pieces is found. */
        internal val MAP_FINDS: List<MapFind> by lazy {
            fun find(loc: org.rsmod.game.type.loc.LocType, vararg codes: String) =
                MapFind(loc, codes.map { code -> MapPiece(Ds2Objs.mapPiece(code), Ds2VarBits.mapPieceGiven(code)) })
            listOf(
                find(Ds2Locs.chest_1, "a1", "a3", "a4", "a6", "b1"),
                find(Ds2Locs.chest_2, "b2", "b4", "b5"),
                find(Ds2Locs.fungi, "c1", "c3", "c4", "c5"),
                find(Ds2Locs.briar, "d2", "d4", "d5", "d6", "e1", "e2", "e3"),
                find(Ds2Locs.mushtree, "e5", "f2", "f4", "f5", "f6"),
            )
        }

        /** Transcript:Aivas' diary: an entry's paragraphs, a box each (the date leads its first). */
        internal val AIVAS_DIARY: List<String> =
            listOf(
                "12th Moevyng: One of the scouts came back today with a disturbing report. He claimed that he had seen the enemy abducting various beasts from the caves north of Karville. Demons, giants and spectres were just some of the ones he mentioned.",
                "Of course, the kin are no strangers when it comes to experimenting on creatures, but the scale here is much larger than anything they've done in the past.",
                "Robert seems concerned, but not surprised. As the tide of this war turned, he always said they would try new methods to regain the advantage.",
                "An emergency council was called and it was agreed that this be considered a priority threat. Robert has redirected many of our scouts to investigate further and try to work out where the kin are taking these beasts.",
                "19th Bennath: It's been over a month since the first abductions were sighted and in the time since we've heard very little. However, that changed today as new reports came in. Interestingly, these reports came not from our own scouts, but from a group of sailors. The kin have been terrorising most of the major shipping routes as of late and the sailors have been having to brave more treacherous waters to avoid them. While navigating the rarely travelled northern seas, they spotted an unmapped group of islands to the east.",
                "They claimed that one of the islands was the home of a large fortress, one built in the distinct architecture of the kin. However, what was most interesting was what they saw on the shores of the island. Demons. A small scout force has been sent out to verify the reports. In the meantime, we prepare for battle.",
                "32nd Bennath: The scout force has returned and there is now no doubt. This island is what we've been looking for. Robert has issued a call to arms and a force is being prepared for an assault on the island. Much remains uncertain however.",
                "Although our scouts have verified that this island is where the abducted beasts are being taken, we still have no idea what the kin are doing with them. Looking at the previous experiments of the kin, it's possible that we will face some new foes when we arrive.",
                "4th Raktuber: We expect to reach the island tomorrow morning and I can feel the fear in the air. Our people are more than familiar with the kin at this point, but to look in the eyes of our enemy is still as terrifying as ever.",
                "Not for me though. We fight beside Robert the Strong, one of the finest heroes humanity has ever seen. With him on our side, I know we will be victorious. So we now make our final preparations, for with tomorrow, comes war.",
            )

        /** Off the rowboat on Lithkren's south-east shore, and back on Fossil Island's west coast. */
        public val LITHKREN_LANDING: CoordGrid = CoordGrid(3580, 3972, 0) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        public val FOSSIL_LANDING: CoordGrid = CoordGrid(3660, 3849, 0) // Beside Quest Helper DragonSlayerII.java:759 (3659,3849,0); the exact tile is authored, off by 1 tiles (Manhattan).

        /** In front of the blockage, outside the tunnel (it's approached from the south). */
        public val LAIR_TUNNEL: CoordGrid = CoordGrid(2860, 9647, 0) // Beside Quest Helper DragonSlayerII.java:722 (2860,9648,0); the exact tile is authored, off by 1 tiles (Manhattan).
        /** Inside the laboratory, north of its cave exit. */
        public val LAB_ARRIVAL: CoordGrid = CoordGrid(2866, 9674, 0) // Beside Quest Helper DragonSlayerII.java:727 (2867,9676,0); the exact tile is authored, off by 3 tiles (Manhattan).
        /** Beside the strange egg, in front of the mural. */
        public val SPAWN_AT: CoordGrid = CoordGrid(2866, 9678, 0) // Beside Quest Helper DragonSlayerII.java:726 (2867,9680,0); the exact tile is authored, off by 3 tiles (Manhattan).

        public val DRAGON_SLAYER_II: QuestDef =
            QuestDef(
                name = "Dragon Slayer II",
                varbit = { Ds2VarBits.quest },
                complete = COMPLETE,
                questPoints = 5,
                rewards =
                    listOf(
                        "5 Quest Points",
                        "80,000 Smithing experience",
                        "60,000 Mining experience",
                        "50,000 Agility experience",
                        "50,000 Thieving experience",
                        "Access to the Myths' Guild",
                    ),
                scrollObj = { Ds2Objs.crandor_notes },
                listRow = "quest_dragonslayer2",
            )
    }
}

internal object Ds2Npcs : NpcReferences() {
    val alec = find("alec_kincade")
    val dallas = find("dallas_jones")
    val dallas_musa = find("dallas_jones_musa")
    val dallas_lair = find("dallas_jones_crandor_lair")
    val dallas_lab = find("dallas_jones_crandor_lab")
    val spawn = find("strange_spawn")
    val dallas_fossil = find("dallas_jones_fossil_island")
    val dallas_boat = find("dallas_jones_fossil_boat")
    val dallas_dungeon = find("dallas_jones_dungeon")
    val dallas_cat = find("dallas_jones_cat")
    val jardric_camp = find("jardric_camp")
    val jardric_boat = find("jardric_boat")
    val jardric = find("jardric")
    val jardric_travel = find("jardric_travel")
}

internal object Ds2Locs : LocReferences() {
    val blockage_investigate =
        listOf(find("dragon_slayer_mine_tunnel_right_investigate"), find("dragon_slayer_mine_tunnel_left_investigate"))
    val blockage_mine = listOf(find("dragon_slayer_mine_tunnel_right_mine"), find("dragon_slayer_mine_tunnel_left_mine"))
    val blockage_enter = listOf(find("dragon_slayer_mine_tunnel_right_enter"), find("dragon_slayer_mine_tunnel_left_enter"))
    val lab_exit = find("crandor_lab_exit")
    val mural = find("crandor_lab_birthing_pool_mural")
    val machinery = find("crandor_lab_machine_notes")
    val chest_1 = find("ds2_map_chest_1_op")
    val chest_2 = find("ds2_map_chest_2_op")
    val fungi = find("ds2_map_fungi_op")
    val briar = find("ds2_map_bush_op")
    val mushtree = find("ds2_map_tree_op")
    val map_puzzle = find("fossil_dragonkin_map_puzzle")
    val rowboat_space = find("fossil_rowboat_lithkren_hotspot")
    val rowboat_fossil = find("fossil_rowboat_lithkren_built")
    val rowboat_lithkren = find("lithkren_rowboat")
    val skeleton = find("lithkren_dungeon_skeleton_op")
}

internal object Ds2Objs : ObjReferences() {
    val crandor_notes = find("ds2_crandor_notes")
    val diary = find("lithkren_diary")
    val hammer = find("hammer")
    val saw = find("poh_saw")
    val oak_plank = find("plank_oak")
    val swamp_paste = find("swamppaste")
    val ground_astral = find("dream_groundastral")
    val dream_vial_herb = find("dream_vial_weed")
    val nails =
        listOf("nails_bronze", "nails_iron", "nails_black", "nails_mithril", "nails_adamant", "nails_rune", "nails_dragon")
            .map { find(it) }
    private val pieces = PIECE_CODES.associateWith { find("fossil_map_piece_$it") }

    fun mapPiece(code: String): ObjType = pieces.getValue(code)
}

/** The 24 map pieces' codes (grid slot names: Quest Helper's hadMap1..24). */
private val PIECE_CODES =
    listOf("a1", "a3", "a4", "a6", "b1", "b2", "b4", "b5", "c1", "c3", "c4", "c5") +
        listOf("d2", "d4", "d5", "d6", "e1", "e2", "e3", "e5", "f2", "f4", "f5", "f6")

internal object Ds2VarBits : VarBitReferences() {
    val quest = find("ds2")
    val barbarian_pyre = find("brut_craft_ship")
    private val given = PIECE_CODES.associateWith { find("fossil_map_piece_$it") }
    /** The puzzle's piece / angle varbits, by free slot (Ds2FossilMap.FREE order). */
    val map_pieces = Ds2FossilMap.FREE.map { find("ds2_map_piece_${Ds2FossilMap.slotName(it)}") }
    val map_angles = Ds2FossilMap.FREE.map { find("ds2_map_angle_${Ds2FossilMap.slotName(it)}") }

    fun mapPieceGiven(code: String): VarBitType = given.getValue(code)
}

internal object Ds2Seqs : SeqReferences() {
    val build = find("human_poh_build")
}

internal object Ds2Interfaces : InterfaceReferences() {
    val map = find("ds2_fossil_map")
}

internal object Ds2Components : ComponentReferences() {
    val grid = find("ds2_fossil_map:grid")
}
