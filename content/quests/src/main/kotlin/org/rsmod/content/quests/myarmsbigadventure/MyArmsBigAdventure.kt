package org.rsmod.content.quests.myarmsbigadventure

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.NpcUDefaultEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * My Arm's Big Adventure (OSRS Wiki). Cache quest varbit `myarm` (myarm_quest bits 0-9), end state
 * 320 (quest dbrow `quest_myarmsbigadventure`). Needs Eadgar's Ruse, The Feud and Jungle Potion, 29
 * Farming (boostable) and 10 Woodcutting; 1 QP, 10,000 Herblore xp, 5,000 Farming xp (plus 315 as
 * My Arm harvests), 29 burnt meat and the roof herb patch (the patch itself is skilling's; this
 * only sets the quest state it checks). The stage values are the real OSRS ones (Quest Helper's
 * MyArmsBigAdventure) and match the cache npc multis: the kitchen My Arm (`myarm_multi_kitchen`)
 * shows at 20-70, the Ardougne docks one (`myarm_multi_ardougne`) at 150 and 220, the Brimhaven
 * dock one (`myarm_multi_brimhaven`) at 160 and the one east of the Tai Bwo Wannai store
 * (`myarm_multi_village`) at 170-210; the roof My Arm is the companion `myarm_fixed`. Captain
 * Barnaby at Ardougne docks is the `myarm_barnaby` world spawn, whose quest form
 * (`myarm_barnaby_ship`) shows while `myarm_barnabyswap` is 1 (set for 150). Stages:
 * - 0-30 Burntmeat (Troll Stronghold kitchen) wants his assistant My Arm to learn farming: "Yes."
 *   (10), his cutscene over (20), your answer to his last question (30), his chat over (40);
 *   My Arm wants the goutweedy lump from the cooking pot on Death Plateau (60; use a bucket on it);
 *   give it to My Arm (talk or use it on him): he eats it (70) and leads you to the roof (80).
 * - 80 My Arm gives you Farmer Gricoller's farming manual (90); read it (100) and talk to him
 *   (110): 3 ugthanki dung (The Feud's camel dung) and 7 supercompost used on his patch with a spade
 *   (varbits `myarm_dung` / `myarm_supercompost`; the patch loc follows `myarm_fakepatch`) treats it
 *   (120).
 * - 120 My Arm wants to see Murcaily (130 as you talk, 140 once he names Murcaily): the screen
 *   fades to Ardougne docks (150) and Captain Barnaby is asked for passage (decline and talk to
 *   him again there); the ship lands you in Brimhaven (160), where My Arm runs off to the village
 *   (170); My Arm, east of the store, sends you to Murcaily (180); Murcaily gives the hardy gout
 *   tubers (200; 190 if your inventory was full), My Arm's rumble ends (210, My Arm by the store)
 *   and you sail back to Ardougne (220); My Arm on the dock sends you to the roof (230).
 * - 220/230 On the roof (240): give My Arm a rake (`myarm_fakepatch` 6), supercompost (7), the tubers
 *   (`myarm_tubers`) and a seed dibber (the drunken dwarf): the goutweed grows and a baby roc
 *   attacks (250); killing it brings the giant roc (260); dead, My Arm wants a spade (270),
 *   harvests (280) and sends you to Burntmeat (290); Burntmeat (300) gives his reward (310); My Arm's secret
 *   about herbs completes it (320).
 *
 * Simplified: the cutscenes are dialogue plus teleports (roof, Brimhaven docks, Ardougne docks);
 * the roof My Arm at 150 replays the fade to the docks and Barnaby's question; Tai Bwo Wannai
 * Cleanup isn't built, so the 60% favour requirement and deduction are skipped and Murcaily always has enough favour (his `chat_murc` varbit is set to 1 if unset so
 * he is visible); the crop never sickens (no plant cure step); the rake
 * never breaks; My Arm keeps no tools (you keep them).
 * The rocs are per-player fighters like The Feud's (others can see them). Items used on My Arm while
 * the quest is inactive go on to the companion storage (Companions owns `myarm_fixed`'s Talk-to
 * default and its item-on-npc default). Lines marked "Authored (not Wiki)" fill gaps.
 */
class MyArmsBigAdventure
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
    private val diaries: AchievementDiaries,
    private val rocFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(MyArmsBigAdventure::class.java, "my_arms_big_adventure") }

    // transient: the baby roc (temp npc); progress is the Perm quest state (BIRDS), and My Arm's
    // chat spawns one for the (new) uid.
    private val babyRocs = HashMap<Int, Npc>()
    // transient: the giant roc (temp npc); progress is the Perm quest state (GIANT_ROC), and My
    // Arm's chat spawns one for the (new) uid.
    private val giantRocs = HashMap<Int, Npc>()
    private var manualReadable = true

    private val speakers by lazy {
        mapOf(
            "My Arm" to MabaNpcs.my_arm,
            "Adventurer" to MabaNpcs.adventurer,
            "Captain Barnaby" to MabaNpcs.barnaby,
            "Qutiedoll" to MabaNpcs.qutiedoll,
            "Jagdakobo" to MabaNpcs.jagbakoba,
            "Drunken dwarf" to MabaNpcs.drunken_dwarf,
            "Unnamed troll child" to MabaNpcs.troll_child,
            "Tool leprechaun" to MabaNpcs.leprechaun,
        )
    }

    override fun ScriptContext.startup() {
        // The Giant Roc's fight: boss spec giant_roc.
        rocFight.start(this, "giant_roc")
        JournalStages.register(MY_ARMS_BIG_ADVENTURE) { journalStep(it) }
        // ::questcomplete only: Burntmeat hands over the burnt meat mid-quest.
        QuestRewards.keepItems(
            MY_ARMS_BIG_ADVENTURE,
            QuestRewards.KeptItem(MabaObjs.burnt_meat, BURNT_MEAT),
        )
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(MY_ARMS_BIG_ADVENTURE) {
            xp(stats.herblore, HERBLORE_XP)
            xp(stats.farming, FARMING_XP)
        }
        with(QuestTalk) {
            // Eadgar's Ruse owns Burntmeat's default conversation.
            register(npcTypes, MabaNpcs.burntmeat, MY_ARMS_BIG_ADVENTURE, wants = { player.isQuestComplete(EADGARS_RUSE) && state < COMPLETE }) {
                talkBurntmeat(it)
            }
            // Companions owns the roof My Arm's default (post-quest companion) conversation.
            register(npcTypes, MabaNpcs.my_arm, MY_ARMS_BIG_ADVENTURE, wants = { state in STARTED until COMPLETE }) {
                talkMyArm(it)
            }
            // QH 150 "talkToBarnaby": Captain Barnaby's quest form on Ardougne dock (op-less
            // `myarm_barnaby` base, visible child `myarm_barnaby_ship` while the swap bit is 1).
            register(npcTypes, MabaNpcs.barnaby, MY_ARMS_BIG_ADVENTURE, wants = { state == TRIP }) {
                askBarnaby(it)
            }
            forwardBase(npcTypes, MabaNpcs.barnaby_base, MabaNpcs.barnaby)
        }
        // The other My Arms are multis whose child is `myarm_fixed`: the op resolves through the child's
        // Talk-to (bound above) but publishes on the base id, so bind each base's op1 directly.
        for (base in MabaNpcs.my_arm_multis) onOpNpc1(base) { talkMyArm(it.npc) }
        onOpNpc1(MabaNpcs.murcaily) { talkMurcaily(it.npc) }

        // Items used on any My Arm resolve on the child `myarm_fixed`.
        for (obj in MabaObjs.given) onOpNpcU(MabaNpcs.my_arm, obj) { itemOnMyArm(it) }

        onOpLocU(MabaLocs.cooking_pot, MabaObjs.bucket) { bucketOnPot() }

        onOpLocU(MabaLocs.soil_untreated, MabaObjs.dung) { dungOnPatch() }
        onOpLocU(MabaLocs.soil_untreated, MabaObjs.supercompost) { supercompostOnPatch() }
        onOpLocU(MabaLocs.soil_untreated, MabaObjs.compost) { talkPatch("Using normal compost or ultracompost on the patch") }
        onOpLocU(MabaLocs.soil_untreated, MabaObjs.ultracompost) { talkPatch("Using normal compost or ultracompost on the patch") }
        onOpLocU(MabaLocs.soil_untreated) { talkPatch("Using an irrelevant item on the patch") }
        onOpLocU(MabaLocs.soil_treated) { talk(null, "Using an item on the patch after adding enough compost and dung") }
        bindLoc(MabaLocs.goutweed, "Pick") { pickGoutweed() }

        bindLoc(MabaLocs.cave_ladder, "Climb-up") { climbToRoof() }
        bindLoc(MabaLocs.roof_ladder, "Climb-down") { telejump(CAVE_LANDING) }

        // If another script owns the manual's Read, carrying it counts as having read it.
        manualReadable = onHeldOpLabel(objTypes, MabaObjs.manual, "Read") { readManual() }

        onEvent<NpcKilledEvent> { rocKilled(this) }
    }

    private fun ScriptContext.bindLoc(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        check(onLocOpLabel(locTypes, loc, label, action)) {
            "My Arm's Big Adventure: ${loc.internalName} has no $label"
        }
    }

    /* Vars */

    /**
     * The journal snapshot (journals/quest_myarmsbigadventure.journal step) within a stage: the
     * lump stage shows the walk to Death Plateau until the lump is carried, then the way back; the
     * preparing and climb back to the roof (ARDOUGNE) leave no trace, so it shows its first step;
     * the birds stage shows the fight once the goutweed is grown. `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? =
        when (player.questState(MY_ARMS_BIG_ADVENTURE)) {
            FETCH_LUMP -> if (MabaObjs.lump in player.inv) 6 else 4
            ARDOUGNE,
            READY -> 15
            BIRDS -> if (player.vars[MabaVarBits.fakepatch] >= PATCH_GROWN) 20 else null
            else -> null
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(MY_ARMS_BIG_ADVENTURE)

    private fun ProtectedAccess.setStage(stage: Int) = player.setQuestState(MY_ARMS_BIG_ADVENTURE, stage)

    private fun ProtectedAccess.flag(bit: Int): Boolean = player.vars[MabaVarps.progress] and bit != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, MabaVarps.progress, player.vars[MabaVarps.progress] or bit)
    }

    private fun Player.setBit(varbit: VarBitType, value: Int) =
        VarPlayerIntMapSetter.set(this, varbit, value)

    private fun ProtectedAccess.setPatch(value: Int) = player.setBit(MabaVarBits.fakepatch, value)

    private val ProtectedAccess.patch: Int
        get() = player.vars[MabaVarBits.fakepatch]

    /** QH 240 sub-steps (`myarm_fakepatch`): 6 raked, 7 supercompost given. */
    private fun ProtectedAccess.weeded(): Boolean = patch >= PATCH_EMPTY

    private fun ProtectedAccess.composted(): Boolean = patch >= PATCH_COMPOSTED

    /** QH 250: the baby roc comes once the goutweed is grown (`myarm_fakepatch` 14). */
    private fun ProtectedAccess.grown(): Boolean = patch >= PATCH_GROWN

    private fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    private fun ProtectedAccess.has(obj: ObjType): Boolean = carries(obj) || wears(obj)

    private fun ProtectedAccess.xp(stat: StatType, amount: Double) {
        statAdvance(stat, amount * xpMods.get(player, stat))
    }

    private suspend fun ProtectedAccess.talk(
        npc: Npc?,
        section: String,
        hooks: SimpleQuestHooks = SimpleQuestHooks(),
    ) = runQuestSection(npc, dialogue, section, hooks, speakers)

    /* Burntmeat */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(EADGARS_RUSE) &&
            player.isQuestComplete(THE_FEUD) &&
            player.isQuestComplete(JUNGLE_POTION) &&
            stat(stats.farming) >= FARMING_LEVEL &&
            statBase(stats.woodcutting) >= WOODCUTTING_LEVEL

    private suspend fun ProtectedAccess.talkBurntmeat(npc: Npc) {
        when (state) {
            0 ->
                if (!meetsRequirements()) {
                    talk(npc, "Talking to Burntmeat without meeting the requirements")
                } else {
                    val begin: suspend () -> Unit = { if (state == 0) setStage(BEGUN) }
                    val hooks =
                        SimpleQuestHooks(
                            conditions = swanSong,
                            options = startHooks + mapOf("Yes." to begin), // QH 0 -> 10.
                            actions = startActions,
                        )
                    talk(npc, "Talking to Burntmeat", hooks)
                    if (state == AGREED) setStage(STARTED) // QH 30 -> 40: his chat is over.
                }
            in BEGUN..AGREED -> resumeStart(npc)
            STARTED,
            ARM_MET -> talk(npc, "Talking to Burntmeat after agreeing to help My Arm")
            // QH 60 is one stage for fetching and carrying the lump.
            FETCH_LUMP ->
                if (carries(MabaObjs.lump)) {
                    talk(npc, "Talking to Burntmeat after obtaining the goutweedy lump")
                } else {
                    val boots = has(MabaObjs.climbing_boots) || has(MabaObjs.climbing_boots_g)
                    val hooks =
                        SimpleQuestHooks(
                            conditions =
                                mapOf(
                                    "If the player has climbing boots:" to { boots },
                                    "If the player doesn't have climbing boots:" to { !boots },
                                )
                        )
                    talk(npc, "Talking to Burntmeat after talking to My Arm", hooks)
                }
            HARVESTED,
            TELL_BURNTMEAT,
            TOLD -> rewardBurntmeat(npc)
            in REWARDED..COMPLETE -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has completed Gertrude's Cat:" to { player.isQuestComplete(GERTRUDES_CAT) },
                                "If the player has played Pest Control:" to { false },
                            )
                    )
                talk(npc, "Talking to Burntmeat again", hooks)
            }
            else -> talk(npc, "Talking to Burntmeat after My Arm eats the goutweedy lump")
        }
    }

    /** Burntmeat's start chat after a walk-off (QH 10-30, all "talk to Burntmeat"). */
    private suspend fun ProtectedAccess.resumeStart(npc: Npc) {
        val yes = dialogue.section("Talking to Burntmeat").first { it is Node.Option && it.label == "Yes." }.children
        val nodes =
            when (state) {
                // Wiki "Talking to Burntmeat after interrupting his cutscene", then the chat from
                // "Yah. But Burntmeat is hearing where goutweed is growing again."
                BEGUN ->
                    dialogue.section("Talking to Burntmeat after interrupting his cutscene").filter { it !is Node.Action } +
                        yes.dropWhile { !(it is Node.Line && it.text.startsWith("Yah. But Burntmeat")) }
                CUTSCENE_SEEN -> yes.dropWhile { !(it is Node.Line && it.text.startsWith("You killed that poor chap")) }
                else -> yes.dropWhile { it !is Node.Select }
            }
        val hooks = SimpleQuestHooks(conditions = swanSong, options = startHooks, actions = startActions)
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (state == AGREED) setStage(STARTED) // QH 30 -> 40.
    }

    /** Swan Song isn't built: Burntmeat's start chat takes its "not completed" branch. */
    private val swanSong: Map<String, () -> Boolean> =
        mapOf(
            "If the player has completed Swan Song:" to { false },
            "If the player has not completed Swan Song:" to { true },
        )

    /** QH 20 -> 30: an answer to Burntmeat's last question ("What would you like to say?"). */
    private val ProtectedAccess.startHooks: Map<String, suspend () -> Unit>
        get() {
            val agree: suspend () -> Unit = { if (state == CUTSCENE_SEEN) setStage(AGREED) }
            return mapOf("Can I have all that dragon stuff as my reward?" to agree, "Alright, I'll lend him a hand." to agree)
        }

    /** QH 10 -> 20: the cutscene of the cooked adventurer ends (My Arm shows in the kitchen at 20). */
    private val ProtectedAccess.startActions: Map<String, suspend () -> Unit>
        get() = mapOf("Cutscene ends." to { if (state == BEGUN) setStage(CUTSCENE_SEEN) })

    private suspend fun ProtectedAccess.rewardBurntmeat(npc: Npc) {
        // QH 290 -> 300: Burntmeat hears the news; a walk-off before the meat leaves 300.
        if (state == HARVESTED || state == TELL_BURNTMEAT) setStage(TOLD)
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "burnt meat given" to {
                            if (state == TOLD) {
                                setStage(REWARDED) // QH 300 -> 310.
                                repeat(BURNT_MEAT) { invAddOrDrop(objRepo, MabaObjs.burnt_meat) }
                            }
                        }
                    )
            )
        talk(npc, "Talking to Burntmeat (2)", hooks)
    }

    /* My Arm */

    private suspend fun ProtectedAccess.talkMyArm(npc: Npc) {
        when (state) {
            STARTED,
            ARM_MET -> {
                // QH 40 -> 50 as the talk starts (both "talk to My Arm"); a walk-off leaves 50.
                if (state == STARTED) setStage(ARM_MET)
                val tuber = carries(MabaObjs.gout_tuber)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If My Arm has recently spoken to another player:" to { false },
                                "If My Arm has not recently spoken to another player:" to { true },
                                "If the player has a gout tuber:" to { tuber },
                                "If the player doesn't have a gout tuber:" to { !tuber },
                            )
                    )
                talk(npc, "Talking to My Arm", hooks)
                if (state == ARM_MET) setStage(FETCH_LUMP) // QH 50 -> 60.
            }
            FETCH_LUMP ->
                if (carries(MabaObjs.lump)) giveLump(npc) else talk(npc, "Talking to My Arm again")
            LUMP_EATEN -> {
                // QH 70: the lump is eaten but the walk to the roof was cut short.
                talk(npc, "Interrupting the dialogue after giving My Arm the goutweedy lump")
                leadToRoof()
            }
            ROOF -> {
                val dung = carries(MabaObjs.dung)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has Ugthanki dung:" to { dung },
                                "If the player doesn't have Ugthanki dung:" to { !dung },
                            ),
                        actions = mapOf("manual given" to { giveManual() }),
                    )
                talk(npc, "Talking to My Arm on the roof", hooks)
            }
            READ -> fertiliserTalk(npc)
            MANUAL ->
                when {
                    !manualReadable && has(MabaObjs.manual) -> fertiliserTalk(npc)
                    has(MabaObjs.manual) -> talk(npc, "Talking to My Arm again before reading the manual")
                    else ->
                        talk(
                            npc,
                            "Talking to My Arm after losing the manual",
                            SimpleQuestHooks(actions = mapOf("manual given" to { giveManual() })),
                        )
                }
            FERTILISE -> talk(npc, "Talking to My Arm after being told to fetch camel dung")
            TREATED,
            PLANNED,
            WALKING -> {
                // QH 120 -> 130 as the talk starts, 130 -> 140 once My Arm names Murcaily (all three
                // "talk to My Arm on the roof"); a walk-off leaves either.
                if (state == TREATED) setStage(PLANNED)
                val tuber = carries(MabaObjs.gout_tuber)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has a gout tuber:" to { tuber },
                                "If the player doesn't have a gout tuber:" to { !tuber },
                            ),
                        actions = mapOf("Murcaily named" to { if (state == PLANNED) setStage(WALKING) }),
                    )
                talk(npc, "Talking to My Arm after treating the patch", hooks)
                if (state != WALKING) return
                setStage(TRIP) // QH 140 -> 150.
                toArdougneDocks()
            }
            TRIP ->
                if (npc.id == npcTypes[MabaNpcs.my_arm_ardougne].id) {
                    // Wiki: My Arm waits on the dock while you talk to Barnaby.
                    if (player.vars[MabaVarBits.barnabyswap] == 0) player.setBit(MabaVarBits.barnabyswap, 1)
                    talk(npc, "Talking to My Arm at Ardougne docks")
                } else {
                    // The roof My Arm at 150 (you left the docks): the fade to the docks again.
                    toArdougneDocks()
                }
            // QH 160 "talkAfterBoat": the landing was cut short; My Arm on Brimhaven dock.
            BRIMHAVEN -> arriveBrimhaven(npc)
            VILLAGE -> {
                talk(npc, "Talking to My Arm outside Tai Bwo Wannai")
                if (state == VILLAGE) setStage(MURCAILY) // QH 170 -> 180.
            }
            in MURCAILY..TUBERS_GIVEN -> talk(npc, "Talking to My Arm again (2)")
            // QH 210 "talkToMyArmAfterMurcaily": the rumble's aftermath was cut short; My Arm by
            // the store picks up at "Anyway, you got da goutweedy stuff, right?".
            RUMBLED -> {
                val rows = rowsFrom(MURCAILY_AGAIN_SECTION, "Anyway, you got da goutweedy stuff")
                val hooks = SimpleQuestHooks(conditions = tuberConditions())
                startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, rows) }
                backToArdougne()
            }
            ARDOUGNE,
            READY ->
                if (npc.id == npcTypes[MabaNpcs.my_arm_ardougne].id) {
                    // The Ardougne docks My Arm after the trip back (cache: shown at 220 only): his
                    // last line of the Murcaily conversation (Wiki); then he's off to the roof.
                    startDialogue(npc) {
                        chatNpc(
                            neutral,
                            "You probably wanna go to bank now to fetch yer fightin' stuff. When you finished, go " +
                                "back to da Troll Stronghold. My Arm gonna be waitin' by our farming patch on da roof.",
                        )
                    }
                    if (state == ARDOUGNE) setStage(READY) // QH 220 -> 230.
                } else {
                    talk(npc, "Talking to My Arm at the patch")
                    if (state == ARDOUGNE || state == READY) {
                        setStage(GROW) // QH 220/230 -> 240.
                        setPatch(PATCH_WEEDS)
                    }
                }
            GROW ->
                if (!weeded()) {
                    talk(npc, "Talking to My Arm before weeding")
                } else {
                    val given = player.vars[MabaVarBits.tubers] != 0
                    val hooks =
                        SimpleQuestHooks(
                            conditions =
                                mapOf(
                                    "If My Arm was not given the hardy gout tubers:" to { !given },
                                    "If My Arm was given the hardy gout tubers:" to { given },
                                )
                        )
                    talk(npc, "Talking to My Arm after weeding", hooks)
                }
            BIRDS ->
                if (!grown()) {
                    // QH 250 "talk to My Arm": an interrupted planting picks up with the birds.
                    birdsArrive()
                } else {
                    startDialogue(npc) { chatNpc(neutral, "It gonna eat da goutweed - kill it, quick!") }
                    spawnRoc(babyRocs, MabaNpcs.baby_roc, BABY_ROC_TILE)
                }
            GIANT_ROC -> {
                startDialogue(npc) { chatNpc(neutral, "Dat birdie behind you.") }
                spawnRoc(giantRocs, MabaNpcs.giant_roc, GIANT_ROC_TILE)
            }
            HARVEST -> talk(npc, "Talking to My Arm after defeating the giant roc")
            HARVESTED -> {
                // QH 280: the harvest conversation was cut short (after the harvest box).
                setPatch(PATCH_EMPTY)
                talk(npc, "Talking to My Arm again before talking to Burntmeat")
                if (state == HARVESTED) setStage(TELL_BURNTMEAT) // QH 280 -> 290.
            }
            TELL_BURNTMEAT -> talk(npc, "Talking to My Arm again before talking to Burntmeat")
            REWARDED -> finishQuest(npc)
            else -> // Authored (not Wiki): stages without a My Arm conversation (e.g. 0).
                startDialogue(npc) { chatNpc(neutral, "My Arm busy. Go 'way, diddy human.") }
        }
    }

    private fun ProtectedAccess.giveManual() {
        if (!has(MabaObjs.manual)) invAddOrDrop(objRepo, MabaObjs.manual)
        if (state == ROOF) setStage(MANUAL) // QH 80 -> 90.
    }

    private suspend fun ProtectedAccess.readManual() {
        // Authored lines (not Wiki): the manual's text isn't in the transcript.
        startDialogue {
            mesbox(
                "You read the section on preparing mountain soil: mix three buckets of camel dung and seven buckets of " +
                    "supercompost into the soil."
            )
        }
        if (state == MANUAL) setStage(READ) // QH 90 -> 100: reading the book.
    }

    private suspend fun ProtectedAccess.fertiliserTalk(npc: Npc) {
        val dung = carries(MabaObjs.dung, DUNG_NEEDED)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has 3 ugthanki dung:" to { dung },
                        "If the player doesn't have 3 ugthanki dung:" to { !dung },
                        "If the player is wearing a camulet:" to { wears(MabaObjs.camulet) },
                        "If the player has a camulet in their inventory:" to { carries(MabaObjs.camulet) },
                        "If the player has a camulet in the bank:" to { false },
                        "If the player has completed Enakhra's Lament and doesn't have their camulet:" to { false },
                        "If the player has not completed Enakhra's Lament:" to { true },
                    )
            )
        talk(npc, "Talking to My Arm again after reading the manual", hooks)
        // QH 100 -> 110 (or 90 -> 110 when another script owns the manual's Read).
        if (state == MANUAL || state == READ) setStage(FERTILISE)
    }

    private suspend fun ProtectedAccess.giveLump(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "lump eaten" to {
                            // Set the stage with the deletion so walking away can't lose the lump.
                            if (state == FETCH_LUMP) {
                                invDel(inv, MabaObjs.lump)
                                setStage(LUMP_EATEN) // QH 60 -> 70.
                            }
                        }
                    )
            )
        talk(npc, "Giving the goutweedy lump to My Arm", hooks)
        leadToRoof()
    }

    /** QH 70 -> 80: My Arm leads you up to the roof. */
    private fun ProtectedAccess.leadToRoof() {
        if (state != LUMP_EATEN) return
        setStage(ROOF)
        telejump(ROOF_LANDING)
    }

    /* Captain Barnaby and Karamja */

    /**
     * Wiki: "Screen fades, player and My Arm appear at Ardougne docks." Barnaby (quest form shown
     * by `myarm_barnabyswap`) speaks first.
     */
    private suspend fun ProtectedAccess.toArdougneDocks() {
        player.setBit(MabaVarBits.barnabyswap, 1)
        telejump(ARDOUGNE_TRIP_LANDING)
        askBarnaby(null)
    }

    private suspend fun ProtectedAccess.askBarnaby(npc: Npc?) {
        var sail = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has started Swan Song:" to { false },
                        "If the player has not started Swan Song:" to { true },
                    ),
                options = mapOf("That is My Arm. We'd like to go to Karamja." to { sail = true }),
            )
        talk(npc, "Asking Captain Barnaby for passage", hooks)
        if (!sail || state != TRIP) return
        setStage(BRIMHAVEN) // QH 150 -> 160.
        player.setBit(MabaVarBits.barnabyswap, 0)
        // Simplified: Tai Bwo Wannai Cleanup isn't built, so Murcaily's multi var may still be unset.
        if (player.vars[MabaVarBits.chat_murc] == 0) player.setBit(MabaVarBits.chat_murc, 1)
        telejump(BRIMHAVEN_DOCK)
        arriveBrimhaven(null)
    }

    /** Wiki "Cutscene ends." on Brimhaven dock: My Arm runs off to the village (QH 160 -> 170). */
    private suspend fun ProtectedAccess.arriveBrimhaven(npc: Npc?) {
        talk(npc, "Arriving at Brimhaven")
        if (state == BRIMHAVEN) setStage(VILLAGE)
    }

    private suspend fun ProtectedAccess.talkMurcaily(npc: Npc) {
        when (state) {
            BRIMHAVEN,
            VILLAGE -> talk(npc, "Talking to Murcaily before talking to My Arm")
            in MURCAILY..TUBERS_GIVEN -> askMurcaily(npc)
            else -> murcailyCleanup(npc)
        }
    }

    /**
     * Stand-in (manager 2026-12-06, BACKLOG "KARAMJA MEDIUM PLAN"): Tai Bwo Wannai Cleanup isn't
     * built, so helping Murcaily earns the Karamja Medium "Earn 100% favour" task directly. Wiki
     * "Tai Bwo Wannai Cleanup": the minigame needs Jungle Potion. Favour (varbit 907) isn't
     * written: nothing reads it here. The offer line and reply are authored.
     *
     * Stand-in (manager 2026-12-07): a gout tuber's only source is hacking jungle in the Cleanup,
     * so helping also hands over one gout tuber (Safta Doc's machete needs it); asking again gives
     * another while the player holds none and hasn't bought a machete from Safta Doc yet.
     */
    private suspend fun ProtectedAccess.murcailyCleanup(npc: Npc) {
        val favour = !diaries.isDone(player, DiaryTask.KaramjaCleanup)
        val tuber = !diaries.isDone(player, DiaryTask.KaramjaMachete) && !carries(MabaObjs.gout_tuber)
        val offer = player.isQuestComplete(JUNGLE_POTION) && (favour || tuber)
        startDialogue(npc) {
            chatNpc(neutral, "Is there anything I can do for you, Bwana?")
            if (!offer) return@startDialogue
            val help = choice2("I'd like to help clean up the village.", true, "No thanks.", false) // Authored.
            if (!help) return@startDialogue
            chatPlayer(neutral, "I'd like to help clean up the village.") // Authored.
            chatNpc(happy, "Thank you Bwana! The whole village is grateful for your help.") // Authored.
            if (favour) diaries.complete(player, DiaryTask.KaramjaCleanup)
            if (tuber) {
                access.invAddOrDrop(objRepo, MabaObjs.gout_tuber)
                // Authored line (not Wiki): the stand-in's tuber.
                objbox(MabaObjs.gout_tuber, "Murcaily hands you an unusual plant he dug up while clearing the jungle.")
            }
        }
    }

    private suspend fun ProtectedAccess.askMurcaily(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // Simplified: no Tai Bwo Wannai favour; Murcaily always has enough.
                        "If the player has enough favour:" to { true },
                        "If the player doesn't have enough favour:" to { false },
                        "If the player's inventory is full:" to { inv.isFull() && !carries(MabaObjs.tubers) },
                        "If the player's inventory isn't full:" to { !inv.isFull() || carries(MabaObjs.tubers) },
                        "If the player has the hardy gout tubers:" to { carries(MabaObjs.tubers) },
                        "If the player doesn't have the hardy gout tubers:" to { !carries(MabaObjs.tubers) },
                    ),
                boxes =
                    mapOf(
                        "Murcaily has given you a hardy gout tuber." to {
                            if (!carries(MabaObjs.tubers)) invAddOrDrop(objRepo, MabaObjs.tubers)
                            // QH 200: the tuber is handed over (the rumble and My Arm follow).
                            if (state in MURCAILY until TUBERS_GIVEN) setStage(TUBERS_GIVEN)
                            false
                        },
                        // QH 200 -> 210: the rumble ends ("Cutscene ends." next); My Arm takes over.
                        "Murcaily has given you lots more hardy gout tubers." to {
                            if (state == TUBERS_GIVEN) setStage(RUMBLED)
                            false
                        },
                    ),
                // Simplified: player-owned houses aren't tracked; the default house location.
                rewrites = { it.replace("[location of player-owned house]", "Rimmington") },
            )
        val section =
            if (flag(MURCAILY_ASKED) || state > MURCAILY) {
                "Talking to Murcaily again after previously lacking favour or inventory space"
            } else {
                "Talking to Murcaily after talking to My Arm"
            }
        talk(npc, section, hooks)
        when {
            state !in MURCAILY..RUMBLED -> return
            carries(MabaObjs.tubers) -> backToArdougne()
            else -> {
                setFlag(MURCAILY_ASKED)
                // QH 190: asked, but no tuber yet (inventory full); ask Murcaily again.
                if (state == MURCAILY) setStage(MURCAILY_AGAIN)
            }
        }
    }

    /** QH 210 -> 220: the ship back to Ardougne (Wiki cutscene), with the tubers. */
    private fun ProtectedAccess.backToArdougne() {
        if (state != RUMBLED || !carries(MabaObjs.tubers)) return
        setStage(ARDOUGNE)
        telejump(ARDOUGNE_DOCK)
    }

    private fun ProtectedAccess.tuberConditions(): Map<String, () -> Boolean> =
        mapOf(
            "If the player has the hardy gout tubers:" to { carries(MabaObjs.tubers) },
            "If the player doesn't have the hardy gout tubers:" to { !carries(MabaObjs.tubers) },
        )

    /** [section]'s rows from the line starting [from] to the end of its branch (depth-first). */
    private fun rowsFrom(section: String, from: String): List<Node> {
        fun find(nodes: List<Node>): List<Node>? {
            val at = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(from) }
            if (at >= 0) return nodes.subList(at, nodes.size)
            for (node in nodes) find(node.children)?.let { return it }
            return null
        }
        return find(dialogue.section(section)) ?: error("My Arm's Big Adventure: no \"$from\" in \"$section\"")
    }

    /* Death Plateau */

    private suspend fun ProtectedAccess.bucketOnPot() {
        // QH 60 stays 60 with the lump (its step switches to My Arm on carrying it).
        if (state == FETCH_LUMP && !carries(MabaObjs.lump)) {
            val hooks = SimpleQuestHooks(actions = mapOf("lump found" to { invAddOrDrop(objRepo, MabaObjs.lump) }))
            talk(null, "Obtaining the goutweedy lump", hooks)
            return
        }
        talk(null, "Attempting to scoop from the pot again")
    }

    /* The roof patch */

    private suspend fun ProtectedAccess.talkPatch(section: String) {
        if (state != FERTILISE) {
            talk(null, "Using an irrelevant item on the patch")
            return
        }
        talk(null, section)
    }

    private suspend fun ProtectedAccess.dungOnPatch() {
        val added = player.vars[MabaVarBits.dung]
        when {
            state != FERTILISE -> talk(null, "Using an irrelevant item on the patch")
            added >= DUNG_NEEDED -> talk(null, "Adding more ugthanki dung than needed")
            !carries(MabaObjs.spade) -> talk(null, "Using ugthanki dung on the patch without a spade")
            else -> {
                invReplace(inv, MabaObjs.dung, 1, MabaObjs.bucket)
                player.setBit(MabaVarBits.dung, added + 1)
                // The dung is in the soil: a chat closed over the last one's line still treats the patch.
                commitOnClose({ checkTreated() }) {
                    if (added + 1 == DUNG_NEEDED) {
                        talk(null, "Adding the last ugthanki dung to the patch")
                    } else {
                        mes("You dig the dung into the soil.") // Authored (not Wiki).
                    }
                }
            }
        }
    }

    private suspend fun ProtectedAccess.supercompostOnPatch() {
        val added = player.vars[MabaVarBits.supercompost]
        when {
            state != FERTILISE -> talk(null, "Using an irrelevant item on the patch")
            added >= SUPERCOMPOST_NEEDED -> talk(null, "Adding more supercompost than needed")
            !carries(MabaObjs.spade) -> talk(null, "Using supercompost on the patch without a spade")
            else -> {
                invReplace(inv, MabaObjs.supercompost, 1, MabaObjs.bucket)
                player.setBit(MabaVarBits.supercompost, added + 1)
                commitOnClose({ checkTreated() }) {
                    if (added + 1 == SUPERCOMPOST_NEEDED) {
                        talk(null, "Adding the last supercompost to the patch")
                    } else {
                        mes("You treat the patch with supercompost.") // OSRS farming message (the transcript has none here).
                    }
                }
            }
        }
    }

    private fun ProtectedAccess.checkTreated() {
        val done =
            player.vars[MabaVarBits.dung] >= DUNG_NEEDED &&
                player.vars[MabaVarBits.supercompost] >= SUPERCOMPOST_NEEDED
        if (!done || state != FERTILISE) return
        setPatch(PATCH_TREATED)
        setStage(TREATED)
    }

    private suspend fun ProtectedAccess.pickGoutweed() {
        if (state >= COMPLETE) {
            // authored: fallback line, the Wiki transcript has none
            startDialogue { chatPlayer(neutral, "This is My Arm's problem now.") }
            return
        }
        talk(null, "Attempting to pick the goutweed")
    }

    /* Giving My Arm the farming items */

    private suspend fun ProtectedAccess.itemOnMyArm(event: NpcUEvents.Op) {
        if (state !in STARTED until COMPLETE) {
            // Not ours: the companion storage (or its "not unlocked" line) handles it.
            publish(NpcUDefaultEvents.OpType(event.npc, event.invSlot, event.objType, npcTypes[MabaNpcs.my_arm]))
            return
        }
        val npc = event.npc
        val obj = event.objType.id
        val compost = obj == MabaObjs.supercompost.id || obj == MabaObjs.ultracompost.id || obj == MabaObjs.compost.id
        when {
            obj == MabaObjs.lump.id && state == FETCH_LUMP -> giveLump(npc)
            obj == MabaObjs.rake_head.id && state == GROW -> talk(npc, "Giving rake head")
            obj == MabaObjs.rake_handle.id && state == GROW -> talk(npc, "Giving rake handle")
            obj == MabaObjs.tubers.id && state == GROW && player.vars[MabaVarBits.tubers] == 0 -> {
                invDel(inv, MabaObjs.tubers)
                player.setBit(MabaVarBits.tubers, 1)
                talk(npc, "Giving hardy gout tubers")
            }
            state == GROW && !weeded() ->
                when {
                    obj == MabaObjs.rake.id -> rakePatch()
                    obj == MabaObjs.dibber.id -> talk(npc, "Giving seed dibber before weeding")
                    obj == MabaObjs.plant_cure.id -> talk(npc, "Plant cure before weeding")
                    obj == MabaObjs.spade.id -> talk(npc, "Giving spade before weeding")
                    compost -> talk(npc, "Giving compost after the patch is already treated")
                    else -> irrelevant(npc)
                }
            state == GROW ->
                when {
                    obj == MabaObjs.rake.id || obj == MabaObjs.spade.id -> talk(npc, "Giving rake or spade after weeding")
                    obj == MabaObjs.dibber.id && player.vars[MabaVarBits.tubers] == 0 ->
                        talk(npc, "Giving seed dibber before tubers")
                    obj == MabaObjs.dibber.id -> plantTubers(npc)
                    // QH 240: supercompost after raking (`myarm_fakepatch` 6 -> 7), before the tubers.
                    !composted() && (obj == MabaObjs.supercompost.id || obj == MabaObjs.ultracompost.id) ->
                        compostPatch(if (obj == MabaObjs.supercompost.id) MabaObjs.supercompost else MabaObjs.ultracompost)
                    compost -> talk(npc, "Giving compost after the patch is already treated")
                    else -> irrelevant(npc)
                }
            // An interrupted planting / harvest picks up again with the same item.
            state == BIRDS && !grown() && obj == MabaObjs.dibber.id -> birdsArrive()
            state == HARVEST || state == HARVESTED ->
                if (obj == MabaObjs.spade.id) harvest(npc) else talk(npc, "Giving My Arm an item other than a spade")
            else -> irrelevant(npc)
        }
    }

    private suspend fun ProtectedAccess.irrelevant(npc: Npc) = talk(npc, "Giving an irrelevant item")

    private suspend fun ProtectedAccess.rakePatch() {
        mes("My Arm rakes the weeds out of the patch.") // Authored (not Wiki).
        for (stage in RAKE_STAGES) {
            setPatch(stage)
            delay(RAKE_TICKS)
        }
        setPatch(PATCH_EMPTY) // QH 240: raked (usedRake).
    }

    private fun ProtectedAccess.compostPatch(obj: ObjType) {
        invReplace(inv, obj, 1, MabaObjs.bucket)
        setPatch(PATCH_COMPOSTED)
        mes("You treat the patch with ${objTypes[obj].name.lowercase()}.") // OSRS farming message (no transcript line).
    }

    private suspend fun ProtectedAccess.plantTubers(npc: Npc) {
        setStage(BIRDS) // QH 240 -> 250: the dibber plants the tubers.
        setPatch(PATCH_SEED)
        talk(npc, "After My Arm plants the gout tubers")
        setPatch(PATCH_GROWING)
        birdsArrive()
    }

    /** The goutweed grows and the baby roc comes for it (QH 250). */
    private suspend fun ProtectedAccess.birdsArrive() {
        if (state != BIRDS) return
        setPatch(PATCH_GROWN)
        talk(null, "The birds notice the goutweed")
        spawnRoc(babyRocs, MabaNpcs.baby_roc, BABY_ROC_TILE)
    }

    private suspend fun ProtectedAccess.harvest(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                boxes =
                    mapOf(
                        "As My Arm harvests his crop, you gain Farming XP." to {
                            if (state == HARVEST) {
                                setStage(HARVESTED) // QH 270 -> 280.
                                xp(stats.farming, HARVEST_XP)
                            }
                            false
                        }
                    )
            )
        talk(npc, "Giving My Arm a spade", hooks)
        setPatch(PATCH_EMPTY)
        // QH 280 -> 290: the rest of this conversation is QH's talk to My Arm after the harvest.
        if (state == HARVESTED) setStage(TELL_BURNTMEAT)
    }

    private suspend fun ProtectedAccess.finishQuest(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                // completeQuest posts this itself.
                boxes = mapOf("Congratulations, you've completed a quest: My Arm's Big Adventure" to { true })
            )
        talk(npc, "Talking to My Arm after talking to Burntmeat", hooks)
        if (state != REWARDED) return
        // After the quest My Arm keeps the goutweed growing beside the herb patch.
        setPatch(PATCH_GROWN)
        completeQuest(MY_ARMS_BIG_ADVENTURE) // Rewards come from the reward hook.
    }

    /* The rocs */

    private fun ProtectedAccess.spawnRoc(rocs: HashMap<Int, Npc>, type: NpcType, at: CoordGrid) {
        val existing = rocs[player.uid.packed]
        if (existing != null && existing.isSlotAssigned) {
            existing.opPlayer2(player, aiInteractions)
            return
        }
        val roc = Npc(npcTypes[type], at)
        npcRepo.add(roc, FIGHT_TICKS)
        rocs[player.uid.packed] = roc
        roc.opPlayer2(player, aiInteractions)
    }

    private fun rocKilled(event: NpcKilledEvent) {
        val player = event.hero
        when (event.npc.type.id) {
            npcTypes[MabaNpcs.baby_roc].id -> {
                babyRocs.remove(player.uid.packed)
                if (player.questState(MY_ARMS_BIG_ADVENTURE) != BIRDS) return
                player.setQuestState(MY_ARMS_BIG_ADVENTURE, GIANT_ROC) // QH 250 -> 260.
                launcher.launch(player) {
                    talk(null, "After killing the baby roc")
                    spawnRoc(giantRocs, MabaNpcs.giant_roc, GIANT_ROC_TILE)
                }
            }
            npcTypes[MabaNpcs.giant_roc].id -> {
                giantRocs.remove(player.uid.packed)
                if (player.questState(MY_ARMS_BIG_ADVENTURE) == GIANT_ROC) {
                    player.setQuestState(MY_ARMS_BIG_ADVENTURE, HARVEST) // QH 260 -> 270.
                }
            }
        }
    }

    /* Getting onto the roof */

    private suspend fun ProtectedAccess.climbToRoof() {
        if (state < ROOF) {
            mes("You don't have any reason to go up there.") // Authored (not Wiki).
            return
        }
        telejump(ROOF_LADDER_LANDING)
    }

    companion object {
        // Real OSRS values (Quest Helper MyArmsBigAdventure; endstate 320). Ryan unstarted: no migration.
        // QH steps: 0-30 Burntmeat, 40/50 My Arm, 60 the pot (then My Arm with the lump), 70 My
        // Arm after the lump, 80 My Arm on the roof, 90 read the book, 100 My Arm, 110 the patch,
        // 120-140 My Arm, 150 Barnaby, 160 My Arm (Brimhaven dock), 170 My Arm (village), 180-200
        // Murcaily, 210 My Arm, 220/230 My Arm on the roof, 240 the farming items, 250 the baby roc,
        // 260 the giant roc, 270 the spade, 280 My Arm, 290/300 Burntmeat, 310 My Arm. Every QH
        // value is written.
        /** QH 10/20/30: Burntmeat's start chat ("Yes.", the cutscene over, the last answer). */
        private const val BEGUN = 10
        private const val CUTSCENE_SEEN = 20
        private const val AGREED = 30
        const val STARTED = 40
        /** QH 50: talking to My Arm in the kitchen (40/50 are both "talk to My Arm"). */
        private const val ARM_MET = 50
        private const val FETCH_LUMP = 60
        private const val LUMP_EATEN = 70
        private const val ROOF = 80
        private const val MANUAL = 90
        private const val READ = 100
        private const val FERTILISE = 110
        private const val TREATED = 120
        /** QH 130/140: My Arm's after-treating talk (started; Murcaily named). */
        private const val PLANNED = 130
        private const val WALKING = 140
        private const val TRIP = 150
        private const val BRIMHAVEN = 160
        /** My Arm went ahead to Tai Bwo Wannai (`myarm_multi_village` shows). */
        private const val VILLAGE = 170
        private const val MURCAILY = 180
        // QH 190/200 are Murcaily talks too: 190 asked without a tuber, 200 tuber handed over.
        // Ryan unstarted (2026-11-30): no migration.
        private const val MURCAILY_AGAIN = 190
        private const val TUBERS_GIVEN = 200
        /** My Arm's rumble over (`myarm_multi_village` shows at 210). */
        private const val RUMBLED = 210
        private const val ARDOUGNE = 220
        /** My Arm on Ardougne dock has sent you to the roof (`myarm_multi_ardougne` hides). */
        private const val READY = 230
        /** Rake, supercompost, tubers, dibber: sub-steps in `myarm_fakepatch` / `myarm_tubers`. */
        private const val GROW = 240
        /** The goutweed grows (`myarm_fakepatch` 14) and the baby roc attacks. */
        private const val BIRDS = 250
        private const val GIANT_ROC = 260
        private const val HARVEST = 270
        private const val HARVESTED = 280
        private const val TELL_BURNTMEAT = 290
        /** Burntmeat heard the news; the meat is next. */
        private const val TOLD = 300
        private const val MURCAILY_AGAIN_SECTION = "Talking to Murcaily again after previously lacking favour or inventory space"
        private const val REWARDED = 310
        const val COMPLETE = 320

        /* myarm_progress bits (bit 0, the old manual-read flag, is now the READ stage) */
        private const val MURCAILY_ASKED = 1 shl 1

        /* myarm_fakepatch values (the patch loc's multi children) */
        private const val PATCH_TREATED = 1
        private const val PATCH_WEEDS = 2
        private val RAKE_STAGES = listOf(3, 4)
        private const val PATCH_EMPTY = 6
        /** QH `givenCompost` (supercompost after raking). */
        private const val PATCH_COMPOSTED = 7
        private const val PATCH_SEED = 8
        private const val PATCH_GROWING = 12
        private const val PATCH_GROWN = 14

        private const val FARMING_LEVEL = 29
        private const val WOODCUTTING_LEVEL = 10
        private const val DUNG_NEEDED = 3
        private const val SUPERCOMPOST_NEEDED = 7
        private const val BURNT_MEAT = 29
        private const val HARVEST_XP = 315.0
        private const val HERBLORE_XP = 10_000.0
        private const val FARMING_XP = 5_000.0
        private const val RAKE_TICKS = 2
        private const val FIGHT_TICKS = 500

        private val ROOF_LANDING = CoordGrid(2829, 3693, 0)
        private val ROOF_LADDER_LANDING = CoordGrid(2831, 3678, 0)
        private val CAVE_LANDING = CoordGrid(2830, 10076, 2)
        private val BRIMHAVEN_DOCK = CoordGrid(2772, 3228, 0)
        private val ARDOUGNE_DOCK = CoordGrid(2683, 3267, 0)
        /** Beside Captain Barnaby on the dock walkway (QH talkToBarnaby 2683,3275). */
        private val ARDOUGNE_TRIP_LANDING = CoordGrid(2682, 3275, 0)
        private val BABY_ROC_TILE = CoordGrid(2827, 3692, 0)
        private val GIANT_ROC_TILE = CoordGrid(2824, 3686, 0)

        val MY_ARMS_BIG_ADVENTURE =
            QuestDef(
                name = "My Arm's Big Adventure",
                varbit = { MabaVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "10,000 Herblore XP",
                        "5,000 Farming XP",
                        "Troll Stronghold herb patch",
                        "29 Burnt meat",
                    ),
                scrollObj = { MabaObjs.tubers },
                listRow = "quest_myarmsbigadventure",
            )
    }
}

internal object MabaNpcs : NpcReferences() {
    val burntmeat = find("eadgar_troll_chief_cook")
    /** The roof My Arm (also every My Arm multi's child); Companions spawns and defaults it. */
    val my_arm = find("myarm_fixed")
    /** Ardougne docks (cache: shows at 150 and 220). */
    val my_arm_ardougne = find("myarm_multi_ardougne")
    val my_arm_multis =
        listOf(
            find("myarm_multi_kitchen"),
            my_arm_ardougne,
            find("myarm_multi_brimhaven"),
            find("myarm_multi_village"),
        )
    val murcaily = find("tbwcu_murcaily_multinpc")
    val adventurer = find("myarm_man_in_pot")
    /** Captain Barnaby's quest form: the child of [barnaby_base] while `myarm_barnabyswap` is 1. */
    val barnaby = find("myarm_barnaby_ship")
    /** The Ardougne dock Barnaby world spawn (op-less multinpc base). */
    val barnaby_base = find("myarm_barnaby")
    val qutiedoll = find("wom_fakeplayer2")
    val jagbakoba = find("myarm_jagbakoba")
    val drunken_dwarf = find("macro_dwarf")
    val troll_child = find("myarm_troll_child")
    val leprechaun = find("myarm_leprechaun")
    val baby_roc = find("myarm_baby_roc")
    val giant_roc = find("myarm_giant_roc")
}

internal object MabaLocs : LocReferences() {
    val cooking_pot = find("death_troll_cauldron")
    /** `myarm_fakefarmingpatch` children (varbit `myarm_fakepatch`): 0 untreated, 1 treated, 14 grown. */
    val soil_untreated = find("myarm_fakepatch_soil1")
    val soil_treated = find("myarm_fakepatch_soil2")
    val goutweed = find("myarm_fakepatch_fullygrown")
    val cave_ladder = find("myarm_ladder")
    val roof_ladder = find("myarm_exit")
}

internal object MabaObjs : ObjReferences() {
    val bucket = find("bucket_empty")
    val lump = find("myarm_lump")
    val manual = find("myarm_book")
    val tubers = find("myarm_hardytubers")
    val gout_tuber = find("village_rare_tuber")
    val dung = find("feud_camel_pooh_bucket")
    val supercompost = find("bucket_supercompost")
    val ultracompost = find("bucket_ultracompost")
    val compost = find("bucket_compost")
    val spade = find("spade")
    val rake = find("rake")
    val rake_head = find("rake_head")
    val rake_handle = find("rake_handle")
    val dibber = find("dibber")
    val plant_cure = find("plant_cure")
    val burnt_meat = find("burnt_meat")
    val climbing_boots = find("death_climbingboots")
    val climbing_boots_g = find("climbing_boots_g")
    val camulet = find("camulet")

    /** Items with a My Arm response (item-on-npc keys on the obj; the rest go to Companions). */
    val given =
        listOf(
            lump,
            tubers,
            supercompost,
            ultracompost,
            compost,
            spade,
            rake,
            rake_head,
            rake_handle,
            dibber,
            plant_cure,
        )
}

internal object MabaVarBits : VarBitReferences() {
    val quest = find("myarm")
    val dung = find("myarm_dung")
    val supercompost = find("myarm_supercompost")
    val tubers = find("myarm_tubers")
    val fakepatch = find("myarm_fakepatch")
    /** Tai Bwo Wannai Cleanup's Murcaily multi var (0 hides him). */
    val chat_murc = find("chat_murc")
    /** 1 shows Barnaby's quest form (`myarm_barnaby` -> `myarm_barnaby_ship`) for the trip (150). */
    val barnabyswap = find("myarm_barnabyswap")
}

internal object MabaVarps : VarpReferences() {
    /** Server varp (65805): the `myarm_progress` bits in [MyArmsBigAdventure.Companion]. */
    val progress = find("myarm_progress")
}

internal object MabaVarpBuilds : VarpBuilder() {
    init {
        build("myarm_progress")
    }
}
