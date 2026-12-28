package org.rsmod.content.quests.lunardiplomacy

// HOOK-owned npcs: lunar_moon_dream_man lunar_moon_dream_trees_game_man
// lunar_moon_dream_numbers_game_man lunar_moon_dream_music_game_man lunar_moon_dream_dice_game_man
// lunar_moon_dream_power_game_man lunar_moon_dream_jumping_game_man
// HOOK-owned (Lunar Diplomacy dream world, LunarHooks; the spec must not bind these):
//   lunar_moonclan_brazier_multi + tinderbox   lit through SharedLocUse (Dream Mentor claims it
// too)
//   (soaked kindling on the brazier is the spec's [[interact]] -> hook lunar_enter_dream, 160 ->
// 165)
//   lunar_dream_dream_plinth "Read"            "My life": back to Lunar Isle
//   quest_lunar_spring_*_multi "Step-on"       the spring platforms between the centre and the
// islands
//   npc lunar_moon_dream_man "Talk-to"         the Ethereal Being (165 -> 170, the trial lessons)

import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.WeakHashMap
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.SharedLocUse
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Lunar Diplomacy's dream world (OSRS Wiki quick guide "Dreamville", Quest Helper stages): light
 * the Moonclan brazier, add the soaked kindling in full Lunar gear (160 -> 165), talk to the
 * Ethereal Being (-> 170), clear the six trials on their islands (spring platforms from the
 * centre), each followed by its lesson told to the Being, and read "My life" to wake.
 *
 * Trial progress lives in the quest's own varbits (Quest Helper's): `lunar_num_prog` 6,
 * `lunar_tree_prog` 1, `lunar_emote_prog` 5, `lunar_dice_prog` 5, `lunar_floor_prog` 1,
 * `lunar_skill_prog` 1; `lunar_spoken_centre` 1 = a finished trial still to be told.
 *
 * Wiki: logging out in the dream wakes you on Lunar Isle (the kindling is spent; the Oneiromancer
 * hands out more, spec side), so a login in the dream puts you back by the brazier. Wiki quick guide:
 * "If you log out or lose connection in the Dream World you will have to enter again using more
 * soaked kindling, but any progress made in the Dream World will be saved." So the brazier and the
 * kindling work at every dream stage (160 to 175) and the stage and trial varbits stay
 * (rsmod-backlog#1438 and its re-entry issue). At 180 the dream is over.
 *
 * Authored (not on the Wiki): the brazier lighting message, the arrival / wake tiles.
 */
@OptIn(InternalApi::class)
@Singleton
class LunarHooks
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val launcher: ProtectedAccessLauncher,
    private val collision: CollisionFlagMap,
    numbers: LunarNumbersTrial,
    trees: LunarTreesTrial,
    dice: LunarDiceTrial,
    memory: LunarMemoryTrial,
    race: LunarRaceTrial,
    mimic: LunarMimicTrial,
    private val me: LunarMeFight,
) {
    /** One part per trial (own file each, so the trials are built in parallel). */
    private val parts: Map<Trial, LunarTrialPart> =
        listOf(numbers, trees, dice, memory, race, mimic).associateBy { it.trial }

    internal val dialogue: QuestDialogue by lazy {
        QuestDialogue.load(LunarHooks::class.java, DIALOGUE)
    }

    internal val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Ethereal Being" to DreamNpcs.being,
            "Ethereal Numerator" to DreamNpcs.numerator,
            "Ethereal Perceptive" to DreamNpcs.perceptive,
        )
    }

    internal lateinit var quest: QuestDef

    /** The trial whose lesson the Being hears next (transient: a relog wakes you anyway). */
    // transient: only picks which lesson the Being asks for; lost on relog, it falls back to the
    // generic "after completing some trials" talk (a login in the dream wakes you anyway).
    private val lastFinished = WeakHashMap<Player, Trial>()

    /** The spec's hooks this class runs (the dream entry; [LunarIsleHooks] adds the ore). */
    fun registerHooks(hooks: QuestSpecHooks) {
        hooks.action(ENTER_DREAM_HOOK) { addKindling() }
        hooks.predicate(LOST_ITEMS_HOOK) { player -> DreamObjs.handBack.any { !owns(player, it) } }
        hooks.action(GIVE_LOST_HOOK) { giveLost() }
    }

    /** Inventory, worn or bank (the spec's `owns:`). */
    private fun owns(player: Player, obj: ObjType): Boolean =
        listOfNotNull(player.inv, player.worn, player.invMap[invs.bank]).any { inv -> inv.objs.any { it.isType(obj) } }

    /**
     * The Oneiromancer hands back every one of the 11 things the player no longer owns, while there is room (the
     * rest wait for the next talk). At 160 her "after losing some items" section voices it. At 165-175 her stage talk
     * ends "(Continues above from lost item dialogue.)", which the spec can't follow (a resume point starts only at a
     * line, not at the item conditions), so each item gets an Authored game message instead.
     */
    private fun ProtectedAccess.giveLost() {
        val announce = state() != ENTER_DREAM
        for (obj in DreamObjs.handBack) {
            if (owns(player, obj)) continue
            if (!inv.hasFreeSpace()) {
                if (announce) mes("You don't have space to carry any more.") // Authored (not Wiki).
                return
            }
            invAdd(inv, obj)
            if (announce) mes("The Oneiromancer gives you: ${objTypes[obj].name}.") // Authored (not Wiki).
        }
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@LunarHooks.quest = quest
        onPlayerLogin { login(player) }

        with(SharedLocUse) {
            for (box in DreamObjs.tinderboxes) {
                claim(
                    DreamLocs.brazier,
                    box,
                    owner = "Lunar Diplomacy",
                    claims = { player.questState(quest) in DREAM_STAGES },
                ) {
                    lightBrazier()
                }
            }
        }
        onOpLoc1(DreamLocs.plinth) { readMyLife() }
        for (trial in Trial.entries) {
            onOpLoc1(trial.spring) { stepOn(trial, it.loc.coords) }
        }
        onNpcOpLabel(npcTypes, DreamNpcs.being, "Talk-to") { talkBeing(it) }
        for (part in parts.values) with(part) { bind(this@LunarHooks) }
        with(me) { bind(this@LunarHooks) }
    }

    internal fun ProtectedAccess.state(): Int = player.questState(quest)

    // --- Into the dream -------------------------------------------------------------------------

    private fun ProtectedAccess.lightBrazier() {
        if (vars[DreamVarBits.brazier_lit] == 1) {
            mes("The brazier is already lit.") // Authored (not Wiki).
            return
        }
        vars[DreamVarBits.brazier_lit] = 1
        mes("You light the brazier.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.addKindling() {
        if (state() !in DREAM_STAGES) {
            mes("Nothing interesting happens.")
            return
        }
        val lit = vars[DreamVarBits.brazier_lit] == 1
        val geared = wearsFullLunar()
        var enter = false
        runQuestSection(
            null,
            dialogue,
            "Using soaked kindling on the brazier",
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the brazier isn't lit:" to { !lit },
                        "If the player is not wearing the full equipment:" to { !geared },
                    ),
                actions = mapOf("(The player arrives in Dream Land.)" to { enter = true }),
            ),
        )
        if (!enter) return
        invDel(inv, DreamObjs.kindling_soaked)
        resetTrialsInProgress()
        vars[DreamVarBits.brazier_lit] = 0
        vars[DreamVarBits.was_indream] = 1
        telejump(DREAM_ARRIVAL)
        if (state() == ENTER_DREAM) player.setQuestState(quest, MET_BEING)
    }

    /** Wiki: all the ceremonial gear worn, and the Lunar staff held. */
    private fun ProtectedAccess.wearsFullLunar(): Boolean =
        DreamObjs.gear.all { invTotal(worn, it) > 0 }

    // --- The centre ---------------------------------------------------------------------------

    private suspend fun ProtectedAccess.talkBeing(npc: Npc) {
        val state = state()
        if (state == MET_BEING) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to the Ethereal Being in the Dream World",
                speakers = speakers,
            )
            player.setQuestState(quest, TRIALS)
            return
        }
        if (state > TRIALS) {
            with(me) { talkAfterTrials(npc) }
            return
        }
        if (state != TRIALS) {
            runQuestSection(
                npc,
                dialogue,
                "Talking to the Ethereal Being again",
                speakers = speakers,
            )
            return
        }
        val told = vars[DreamVarBits.spoken_centre] == 1
        val trial = lastFinished.remove(player)?.takeIf { told }
        val section =
            when {
                trial != null -> trial.lesson
                Trial.entries.any { it.done(this) } ->
                    "Talking to the Ethereal Being after completing some trials"
                else -> "Talking to the Ethereal Being again"
            }
        runQuestSection(
            npc,
            dialogue,
            section,
            SimpleQuestHooks(
                conditions =
                    Trial.entries.associate { it.someCondition to { it.done(this) } } +
                        ("If the player has completed all the challenges:" to { false })
            ),
            speakers,
        )
        vars[DreamVarBits.spoken_centre] = 0
        // Wiki: the last lesson runs on into the final challenge (Me).
        if (Trial.entries.all { it.done(this) }) with(me) { allTrialsDone(npc) }
    }

    /** A trial is done: back to its centre platform, with its lesson to tell. */
    internal fun ProtectedAccess.finishTrial(trial: Trial) {
        vars[DreamVarBits.spoken_centre] = 1
        lastFinished[player] = trial
        telejump(land(trial.centrePlatform, trial.centre))
    }

    private suspend fun ProtectedAccess.stepOn(trial: Trial, at: CoordGrid) {
        val fromCentre = at == trial.centrePlatform
        if (!fromCentre) {
            if (with(parts.getValue(trial)) { leaving() })
                telejump(land(trial.centrePlatform, trial.centre))
            return
        }
        if (state() != TRIALS) {
            mes("You should speak to the Ethereal Being first.") // Authored (not Wiki).
            return
        }
        if (vars[DreamVarBits.spoken_centre] == 1) {
            runQuestSection(
                null,
                dialogue,
                "Trying to step-on a spring platform from the center island after just finishing a challenge",
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "For the spring platform to the emote island:" to
                                {
                                    trial == Trial.Mimic
                                },
                            "For all other spring platform:" to { trial != Trial.Mimic },
                        )
                ),
            )
            return
        }
        if (trial.done(this)) {
            runQuestSection(
                null,
                dialogue,
                "Trying to step-on a spring platform to an already completed island",
            )
            return
        }
        if (!parts.getValue(trial).built) {
            mes("The platform doesn't spring.") // Authored placeholder until the trial is built.
            return
        }
        telejump(land(trial.islandPlatform, trial.island))
    }

    // --- Waking ----------------------------------------------------------------------------------

    private suspend fun ProtectedAccess.readMyLife() {
        var wake = false
        runQuestSection(
            null,
            dialogue,
            "Reading My life",
            SimpleQuestHooks(actions = mapOf("(Player returns to Lunar Isle.)" to { wake = true })),
        )
        if (wake) wakeUp()
    }

    private fun ProtectedAccess.wakeUp() {
        resetTrialsInProgress()
        vars[DreamVarBits.was_indream] = 0
        vars[DreamVarBits.brazier_lit] = 0 // world: Dream Mentor relights it later
        lastFinished.remove(player)
        telejump(LUNAR_WAKE)
    }

    /**
     * A trial left half-done starts again (the logging race; a half-answered number sequence; done
     * counts are kept).
     */
    /**
     * A free tile beside a spring platform: [preferred] if the real map lets you stand there, else
     * the free tile within 2 of [platform] nearest to it (the dream's platforms sit among walls and
     * trees, so a fixed step can land inside one).
     */
    private fun land(platform: CoordGrid, preferred: CoordGrid): CoordGrid {
        if (free(preferred)) return preferred
        var best: CoordGrid? = null
        for (dx in -2..2) for (dz in -2..2) {
            if (dx == 0 && dz == 0) continue
            val c = CoordGrid(platform.x + dx, platform.z + dz, platform.level)
            if (!free(c)) continue
            if (best == null || c.chebyshevDistance(preferred) < best.chebyshevDistance(preferred))
                best = c
        }
        return best ?: preferred
    }

    private fun free(c: CoordGrid): Boolean =
        (collision[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    internal fun ProtectedAccess.resetTrialsInProgress() {
        for (part in parts.values) with(part) { reset() }
    }

    private fun login(player: Player) {
        if (!inDream(player.coords)) return
        // Only the move: a login changes no saved var (half-done trials reset on the next entry).
        lastFinished.remove(player)
        launcher.launchLenient(player) { telejump(LUNAR_WAKE) }
    }

    private fun inDream(c: CoordGrid): Boolean =
        c.level == 2 && c.x in 1720..1845 && c.z in 5050..5120

    /**
     * The six trials. [spring] is the platform pair's loc (one at the centre, one on the island);
     * landing tiles sit beside each platform. Trials not built yet keep their island shut.
     */
    enum class Trial(
        val springName: String,
        val centrePlatform: CoordGrid,
        val islandPlatform: CoordGrid,
        val lesson: String,
        val someCondition: String,
    ) {
        Numbers(
            "quest_lunar_spring_numbers_multi",
            CoordGrid(1768, 5080, 2),
            CoordGrid(1787, 5067, 2),
            "Talking to Ethereal Being after finishing the number puzzle",
            "If the player has finished the number puzzle:",
        ),
        Trees(
            "quest_lunar_spring_tree_multi",
            CoordGrid(1764, 5098, 2),
            CoordGrid(1768, 5112, 2),
            "Talking to the Ethereal Being after completing the Woodcutting trial",
            "If the player has completed the Woodcutting trial:",
        ),
        Dice(
            "quest_lunar_spring_dice_multi",
            CoordGrid(1751, 5080, 2),
            CoordGrid(1735, 5069, 2),
            "Talking to the Ethereal Being after finishing the dice puzzle",
            "If the player has completed the dice puzzle:",
        ),
        Memory(
            "quest_lunar_spring_jump_multi",
            CoordGrid(1751, 5095, 2),
            CoordGrid(1736, 5112, 2),
            "Talking to the Ethereal Being after finishing the memory puzzle",
            "If the player has completed the memory puzzle:",
        ),
        Race(
            "quest_lunar_spring_power_multi",
            CoordGrid(1770, 5088, 2),
            CoordGrid(1785, 5078, 2),
            "Talking to the Ethereal Being after winning the race",
            "If the player has completed the race:",
        ),
        Mimic(
            "quest_lunar_spring_music_multi",
            CoordGrid(1765, 5079, 2),
            CoordGrid(1773, 5070, 2),
            "Talking to the Ethereal Being after finishing the emote challenge",
            "If the player has completed the emote puzzle:",
        );

        val spring: LocType
            get() = DreamLocs.springs.getValue(springName)

        /** Off the platform, a step towards the centre. */
        val centre: CoordGrid
            get() = toward(centrePlatform, CENTRE)

        /** Off the island's platform, a step towards the island's middle. */
        val island: CoordGrid
            get() =
                when (this) {
                    // Away from the centre is inside his 2x2 Dream tree (1769,5112): land west.
                    Trees -> CoordGrid(1767, 5112, 2) // Authored (not Wiki).
                    else -> toward(islandPlatform, CENTRE, away = true)
                }

        fun done(access: ProtectedAccess): Boolean =
            when (this) {
                Numbers -> access.vars[DreamVarBits.num_prog] >= NUM_SEQUENCES
                Trees -> access.vars[DreamVarBits.tree_prog] >= 1
                Dice -> access.vars[DreamVarBits.dice_prog] >= 5
                Memory -> access.vars[DreamVarBits.floor_prog] >= 1
                Race -> access.vars[DreamVarBits.skill_prog] >= 1
                Mimic -> access.vars[DreamVarBits.emote_prog] >= 5
            }

        companion object {
            private fun toward(p: CoordGrid, target: CoordGrid, away: Boolean = false): CoordGrid {
                val sx = Integer.signum(target.x - p.x).let { if (away) -it else it }
                val sz = Integer.signum(target.z - p.z).let { if (away) -it else it }
                return CoordGrid(p.x + sx, p.z + sz, p.level)
            }
        }
    }

    companion object {
        const val DIALOGUE = "lunar_diplomacy"

        // Quest Helper's lunar_quest_main stages.
        const val ENTER_DREAM_HOOK = "lunar_enter_dream"
        const val ENTER_DREAM = 160
        const val MET_BEING = 165
        const val TRIALS = 170
        const val FIGHT_ME = 175
        const val WAKE_TO_REPORT = 180

        /** The stages the dream can be entered at: the first time (160) and again after waking (165-175). */
        val DREAM_STAGES = ENTER_DREAM..FIGHT_ME

        const val LOST_ITEMS_HOOK = "lunar_lost_items"
        const val GIVE_LOST_HOOK = "lunar_give_lost"

        const val NUM_SEQUENCES = 6

        val CENTRE = CoordGrid(1760, 5088, 2)
        val DREAM_ARRIVAL = CoordGrid(1761, 5085, 2) // Authored: beside the Being.
        val LUNAR_WAKE = CoordGrid(2074, 3911, 0) // Authored: beside the Moonclan brazier.
    }
}

internal object DreamNpcs : NpcReferences() {
    val being = find("lunar_moon_dream_man")
    val numerator = find("lunar_moon_dream_numbers_game_man")
    val perceptive = find("lunar_moon_dream_trees_game_man")
}

internal object DreamLocs : LocReferences() {
    val brazier = find("lunar_moonclan_brazier_multi")
    val plinth = find("lunar_dream_dream_plinth")
    val springs: Map<String, LocType> =
        listOf(
                "quest_lunar_spring_numbers_multi",
                "quest_lunar_spring_tree_multi",
                "quest_lunar_spring_dice_multi",
                "quest_lunar_spring_jump_multi",
                "quest_lunar_spring_power_multi",
                "quest_lunar_spring_music_multi",
            )
            .associateWith { find(it) }
}

internal object DreamObjs : ObjReferences() {
    val kindling_soaked = find("lunar_moonclan_kindling_soaked")
    val kindling = find("lunar_moonclan_kindling")
    val vial_full = find("lunar_moonclan_liminal_vial_full")
    val tinderboxes: List<ObjType> = listOf(find("tinderbox"))
    val gear: List<ObjType> =
        listOf(
            find("lunar_helmet"),
            find("lunar_torso"),
            find("lunar_legs"),
            find("lunar_gloves"),
            find("lunar_boots"),
            find("lunar_cape"),
            find("lunar_amulet"),
            find("lunar_ring"),
            find("lunar_moonclan_liminal_staff"),
        )

    /** What the Oneiromancer hands back (Wiki: 8 pieces, the staff, the kindling and a waking sleep vial). */
    val handBack: List<ObjType> by lazy { gear + kindling + vial_full }
}

internal object DreamVarBits : VarBitReferences() {
    val brazier_lit = find("lunar_brazier_lit")
    val was_indream = find("lunar_was_indream")
    val spoken_centre = find("lunar_spoken_centre")
    val num_prog = find("lunar_num_prog")
    val tree_prog = find("lunar_tree_prog")
    val dice_prog = find("lunar_dice_prog")
    val floor_prog = find("lunar_floor_prog")
    val skill_prog = find("lunar_skill_prog")
    val emote_prog = find("lunar_emote_prog")
}
