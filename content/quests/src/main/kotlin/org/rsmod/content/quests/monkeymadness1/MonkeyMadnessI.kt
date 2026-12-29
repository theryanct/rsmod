package org.rsmod.content.quests.monkeymadness1

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.RoomBeside
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.launchWinScene
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Monkey Madness I (OSRS Wiki). Cache quest varp `mm_main`, end state 9 (dbrow
 * `quest_monkeymadness1` column 19); 1-6 are the real OSRS values Quest Helper reads (7, also
 * "talk to Narnode", isn't written here). Needs The Grand Tree and Tree Gnome Village.
 * Rewards: 3 QP, 10,000 coins and 3 diamonds from King Narnode, then Daero's training (35,000 xp
 * in Attack and Defence and 20,000 in Strength and Hitpoints, or the other way round) and Daga's
 * dragon scimitars (his shop opens once the quest is complete).
 * Stages:
 * - 1 King Narnode gives the royal seal; the shipyard foreman points to G.L.O. Caranock (2).
 * - 2 (the whole trip, sub-progress in the `mm_gnomes` varbits): Narnode writes orders for Daero
 *   (Grand Tree, by the bar; `mm_narnode` 7); Daero decodes them and blindfolds you to the
 *   Underground Military Glider Hangar (`mm_daero` 4, 5 once he explains), where Waydar waits for
 *   the reinitialisation code (the Reinitialisation Panel; `mm_daero` 6, 7 after Daero again);
 *   Waydar flies you to Crash Island; Lumdo refuses to row until Waydar orders him (3).
 * - 3 Lumdo rows you to Ape Atoll. Without a disguise the Bamboo Gate gets you knocked out and
 *   jailed (Pick-lock the cell door). Garkor wants a monkey insider; Zooknock (end of the Ape Atoll
 *   dungeon) takes the m'amulet mould (crate under the crate over the hole), the monkey dentures
 *   (denture crate) and a gold bar, and returns an enchanted bar for the Wall of flame (Temple of
 *   Marimbo dungeon) -> unstrung m'speak amulet -> ball of wool. The Monkey Child lends his
 *   talisman (you're his uncle; five bananas); the talisman and monkey remains make a greegree (4).
 * - 4 Garkor sees you as a Karamjan monkey (`mm_garkor` 3); Kruk escorts you to Awowogei (the
 *   throne), who wants a captive from Ardougne Zoo (the monkey minder); 5 Garkor hears Awowogei's
 *   deal with Caranock and Waydar and gives you the 10th squad sigil. Wearing it takes you to the
 *   Jungle Demon (spawned for you); 6 it's dead, Zooknock sends you back to Ape Atoll; Narnode
 *   hears the report and sees the sigil (7), then pays out (9).
 * - Server varp `mm1_progress` (65811): the flag bits in the companion (0-25, 30), bits 26-29 the
 *   remains handed to Zooknock (index into [MonkeyRemains] + 1).
 * - Cache varbits on `mm_gnomes` drive the Travel ops: `mm_daero` 4 (Daero's 2-op child, 4-8),
 *   `mm_waydar` 1 and `mm_lumdo` 3.
 *
 * Simplified: no cutscenes or chapter scrolls (their lines play as dialogue); the shipyard gate is
 * The Grand Tree's (open once it is complete), so the seal check there is skipped; the sliding
 * puzzle is solved by operating the panel once Waydar has explained it (no Glough option); the
 * hangar teleporter is Daero's Travel; no fall damage, no rockfall, no guard patrols or aunt (the
 * Monkey Child's toy and a lost talisman come back at once); the greegree is a worn check, not a
 * monkey transformation (there is no greegree equip hook to transmog from); "disguised" means
 * wearing a greegree and the m'speak amulet (any greegree gets you past the Bamboo Gate); a second
 * talk with the Elder Guard plays Kruk's audience (in case his bridge ladders don't work here); the
 * mould crate drops you into its cavern with no climb back bound (teleport out); Daga's whole
 * shop waits for the quest; the zoo monkey comes from talking to the minder while disguised (no
 * cage, and teleporting doesn't lose it); the Jungle Demon is fought alone on the platform over the
 * banana plantation under Ape Atoll (falling back to the Grand Tree's courtyard
 * if that region isn't loaded; how he fights: content/bosses specs/jungle_demon.toml), with no 10th
 * squad allies or heal-on-gnome-kill (rsmod-backlog #1374). A logout takes him away; the sigil brings him back. Ape Atoll
 * aggression is ignored. Karamja monkeys drop monkey bones while you need remains. Lines marked
 * "Authored (not Wiki)" fill gaps.
 */
class MonkeyMadnessI
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
    private val audience: AwowogeiAudience,
    private val spawns: TempSpawns,
    private val demonFight: QuestBossFight,
    private val room: RoomBeside,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(MonkeyMadnessI::class.java, "monkey_madness_1") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "King Narnode Shareen" to MmNpcs.narnode_talk,
            "Shipyard worker" to MmNpcs.shipyard_worker,
            "Foreman" to MmNpcs.foreman,
            "G.L.O. Caranock" to MmNpcs.caranock,
            "Daero" to MmNpcs.daero_talk,
            "Waydar" to MmNpcs.waydar_talk,
            "Lumdo" to MmNpcs.lumdo_talk,
            "Lumo" to MmNpcs.lumo_talk,
            "Bunkdo" to MmNpcs.bunkdo_talk,
            "Carado" to MmNpcs.carado_talk,
            "Karam" to MmNpcs.karam_talk,
            "Garkor" to MmNpcs.garkor_talk,
            "Zooknock" to MmNpcs.zooknock_talk,
            "Waymottin" to MmNpcs.waymottin_talk,
            "Bunkwicket" to MmNpcs.bunkwicket_talk,
            "Kruk" to MmNpcs.kruk_talk,
            "Awowogei" to MmNpcs.awowogei,
            "King Awowogei" to MmNpcs.awowogei,
            "Uwogo" to MmNpcs.uwogo,
            "Muruwoi" to MmNpcs.muruwoi,
            "Monkey" to MmNpcs.zoo_monkey,
        )
    }

    override fun ScriptContext.startup() {
        demonFight.start(this, "jungle_demon")
        JournalStages.register(MONKEY_MADNESS_I) { journalStep(it) }
        // ::questcomplete only: the m'speak amulet and Karamjan greegree are made mid-quest.
        QuestRewards.keepItems(
            MONKEY_MADNESS_I,
            QuestRewards.KeptItem(MmObjs.amulet),
            QuestRewards.KeptItem(MmObjs.karamjan_greegree),
        )
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(MONKEY_MADNESS_I) {
            invAddOrDrop(objRepo, MmObjs.coins, REWARD_COINS)
            invAddOrDrop(objRepo, MmObjs.diamond, REWARD_DIAMONDS)
        }
        with(QuestTalk) {
            for (king in MmNpcs.kings) {
                register(npcTypes, king, MONKEY_MADNESS_I, wants = { canTalkNarnode() }) { talkNarnode(it) }
            }
            register(npcTypes, MmNpcs.foreman, MONKEY_MADNESS_I, wants = { state == STARTED }) { talkForeman(it) }
            register(npcTypes, MmNpcs.caranock, MONKEY_MADNESS_I, wants = { state in STARTED until COMPLETE }) {
                talkCaranock(it)
            }
        }

        // Op-less multinpc bases: op1 is the children's Talk-to, op3 their Travel.
        onOpNpc1(MmNpcs.daero) { talkDaero(it.npc) }
        // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
        onOpNpcU(MmNpcs.daero, MmObjs.orders) { talkDaero(it.npc) }
        onOpNpc3(MmNpcs.daero) { travelDaero() }
        onOpNpc1(MmNpcs.waydar) { talkWaydar(it.npc) }
        onOpNpc3(MmNpcs.waydar) { travelWaydar() }
        onOpNpc1(MmNpcs.lumdo) { talkLumdo(it.npc) }
        onOpNpc3(MmNpcs.lumdo) { travelLumdo() }
        onOpNpc1(MmNpcs.garkor) { talkGarkor(it.npc) }
        onOpNpc1(MmNpcs.karam) { talk(it.npc, "Talking to Karam outside the town") }
        onOpNpc1(MmNpcs.zooknock) { talkZooknock(it.npc) }
        onOpNpc1(MmNpcs.waymottin) { talkWaymottin(it.npc) }
        onOpNpc1(MmNpcs.bunkwicket) { randomBranch(it.npc, "Talking to Bunkwicket or Waymottin") }
        onOpNpc1(MmNpcs.kruk) { talkKruk(it.npc) }
        for (obj in MmObjs.handIns) onOpNpcU(MmNpcs.zooknock, obj) { handToZooknock(it.npc, obj) }
        for (remains in MonkeyRemains.entries) {
            onOpNpcU(MmNpcs.zooknock, remains.obj()) { remainsToZooknock(it.npc, remains) }
        }

        bindTalk(MmNpcs.elder_guard) { talkElderGuard(it) }
        bindTalk(MmNpcs.monkey_child) { talkMonkeyChild(it) }
        bindTalk(MmNpcs.monkey_minder) { talkMinder(it) }
        onPlayerTimer(MmTimers.zoo_pen) { penTick() }
        // Logged out in the pen: the check carries on, so taking the greegree off still lets you out.
        onPlayerLogin { if (inPen(player)) player.timer(MmTimers.zoo_pen, PEN_CHECK_TICKS) }
        // Saves from when the bamboo gate left players inside the fence.
        onPlayerLogin { if (player.coords in INSIDE_FENCE) player.coords = BEFORE_GATE }
        // Saves from when the Jungle Demon was fought in a closed cave by the hangar.
        onPlayerLogin { if (inOldArena(player.coords)) player.coords = GRAND_TREE_COURTYARD }
        // With him dead the sigil brings nobody here any more, and the gnomes who show the way out have left.
        onPlayerLogin {
            if (onPlatform(player.coords) && player.questState(MONKEY_MADNESS_I) != SIGIL) {
                player.coords = collision.nearestWalkable(APE_ATOLL, 3)
            }
        }
        bindTalk(MmNpcs.muruwoi) { npc ->
            if (understands()) {
                val section = if (flag(MONKEY_DELIVERED)) "Talking to Muruwoi after bringing Awowogei a monkey" else "Talking to Muruwoi"
                talk(npc, section)
            }
        }
        bindTalk(MmNpcs.uwogo) { if (understands()) talk(it, "Talking to Uwogo") }
        onOpNpcU(MmNpcs.monkey_child, MmObjs.talisman) { toyOnChild(it.npc) }
        onOpNpcU(MmNpcs.monkey_child) { if (understands()) talk(it.npc, "Using an item on the Monkey Child") }

        bindLoc(MmLocs.panel, "Operate") { operatePanel() }
        bindLoc(MmLocs.spare_controls, "Search") { searchCrate("Searching the crate of spare controls", MmObjs.spare_controls) }
        bindLoc(MmLocs.denture_crate, "Search") { searchCrate("Searching the denture crate", MmObjs.dentures) }
        bindLoc(MmLocs.mould_crate, "Search") { searchCrate("Searching the mould crate", MmObjs.mould) }
        bindLoc(MmLocs.crate_over_hole, "Search") { crateOverHole() }
        for (tree in MmLocs.banana_trees) bindLoc(tree, "Search") { searchBananaTree() }
        for (gate in MmLocs.gates) bindLoc(gate, "Open") { bambooGate(it) }
        bindLoc(MmLocs.jail_door, "Pick-lock") { pickJailDoor(it) }
        bindLoc(MmLocs.jail_door_gnomes, "Pick-lock") {
            mes("This lock is far too sturdy for you to pick.") // Authored (not Wiki).
        }
        bindLoc(MmLocs.temple_trapdoor, "Climb-down") { telejump(TEMPLE_DUNGEON) }
        bindLoc(MmLocs.temple_trapdoor_closed, "Open") { telejump(TEMPLE_DUNGEON) }
        bindLoc(MmLocs.temple_rope, "Climb") { telejump(TEMPLE_TRAPDOOR_SIDE) }
        bindLoc(MmLocs.throne, "Talk-to") { talkAwowogei() }
        for (wall in MmLocs.flame_walls) onOpLocU(wall, MmObjs.enchanted_bar) { castAmulet() }
        onOpHeldU(MmObjs.ball_of_wool, MmObjs.amulet_unstrung) { stringAmulet() }
        if (!onHeldOpLabel(objTypes, MmObjs.sigil, "Wear") { wearSigil() }) {
            logger.warn { "Monkey Madness I: the 10th squad sigil's Wear op is missing or taken." }
        }

        ShopGates.register(MmNpcs.daga) {
            if (player.isQuestComplete(MONKEY_MADNESS_I)) {
                true
            } else {
                mes("Daga won't trade with you.") // Authored (not Wiki).
                false
            }
        }
        onEvent<NpcKilledEvent> { npcKilled(this) }
    }

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        if (!onNpcOpLabel(npcTypes, npc, "Talk-to", action)) {
            logger.warn { "Monkey Madness I: ${npc.internalName} has no Talk-to." }
        }
    }

    private fun ScriptContext.bindLoc(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        if (!onLocOpLabel(locTypes, loc, label, action)) {
            logger.warn { "Monkey Madness I: ${loc.internalName} has no $label." }
        }
    }

    /* Vars */

    /**
     * Quick guide steps that share a stage, from the `progress` flags, the `mm_gnomes` varbits, the
     * items and two code pins ([CRASH_ISLAND], [MOULD_CAVERN]); later progress implies the earlier
     * items (the amulet parts go to Zooknock). Travel, resupply and optional steps set nothing (the
     * step before stays). This script gets the zoo monkey after Awowogei asks for one, so at
     * [DISGUISED] the guide's zoo steps are passed over. `null`: the pinned step.
     */
    private fun journalStep(player: Player): Int? {
        val has = { obj: ObjType -> obj in player.inv || obj in player.worn }
        fun near(pin: CoordGrid, range: Int): Boolean =
            player.coords.level == pin.level && player.coords.chebyshevDistance(pin) <= range
        return when (player.questState(MONKEY_MADNESS_I)) {
            STARTED -> if (player.flag(FOREMAN_MET)) 5 else 2
            TRIP -> {
                val daero = player.vars[MmVarBits.daero]
                when {
                    daero >= DAERO_SOLVED ->
                        when {
                            player.flag(LUMDO_REFUSED) -> 12
                            player.flag(DAERO_POST) && near(CRASH_ISLAND, 20) -> 11
                            else -> 10
                        }
                    daero >= DAERO_TRAVEL -> if (player.flag(HANGAR_INTRO)) 9 else 8
                    player.vars[MmVarBits.narnode] >= NARNODE_ORDERS -> 7
                    else -> 6
                }
            }
            ATOLL -> {
                val bar = has(MmObjs.enchanted_bar) || has(MmObjs.amulet_unstrung) || has(MmObjs.amulet)
                val dentures = has(MmObjs.dentures) || player.flag(DENTURES_GIVEN) || bar
                val mould = has(MmObjs.mould) || player.flag(MOULD_GIVEN) || bar
                val garkor = player.flag(GARKOR_MET)
                val bananas =
                    player.inv.indices.sumOf { slot ->
                        player.inv[slot]?.takeIf { it.isType(MmObjs.banana) }?.count ?: 0
                    }
                when {
                    player.flag(TALISMAN_TAKEN) || player.flag(TALISMAN_GIVEN) -> 40
                    player.flag(BANANAS_GIVEN) -> 38
                    player.flag(CHILD_UNCLE) && bananas >= BANANAS -> 37
                    player.flag(CHILD_UNCLE) -> 36
                    player.flag(CHILD_MET) -> 35
                    has(MmObjs.amulet) -> 32
                    bar -> 28
                    garkor && dentures && mould && player.flag(ZOOK_MET) -> 27
                    garkor && dentures && mould -> 21
                    garkor && dentures && near(MOULD_CAVERN, 15) -> 20
                    garkor && dentures -> 19
                    garkor -> 17
                    player.flag(JAILED) -> 15
                    near(CRASH_ISLAND, 20) -> 13 // Lumdo ordered, not yet rowed across.
                    else -> 14
                }
            }
            DISGUISED ->
                when {
                    player.vars[MmVarBits.garkor] < GARKOR_DISGUISE -> 45 // The greegree is made.
                    player.flag(MONKEY_DELIVERED) -> 59
                    player.flag(AWOWOGEI_ASKED) -> 58
                    player.flag(KRUK_DONE) -> 57
                    player.flag(ELDER_TOLD) -> 55
                    else -> 54
                }
            SIGIL ->
                when {
                    spawns.active(player, DEMON_KEY) != null -> 63
                    else -> 61
                }
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(MONKEY_MADNESS_I)

    private fun ProtectedAccess.setStage(stage: Int) = player.setQuestState(MONKEY_MADNESS_I, stage)

    private fun Player.flag(bit: Int): Boolean = vars[MmVarps.progress] and bit != 0

    private fun ProtectedAccess.flag(bit: Int): Boolean = player.flag(bit)

    private fun Player.setFlag(bit: Int, on: Boolean = true) {
        val now = vars[MmVarps.progress]
        VarPlayerIntMapSetter.set(this, MmVarps.progress, if (on) now or bit else now and bit.inv())
    }

    private fun ProtectedAccess.setFlag(bit: Int, on: Boolean = true) = player.setFlag(bit, on)

    private var ProtectedAccess.remainsGiven: MonkeyRemains?
        get() = MonkeyRemains.entries.getOrNull(((player.vars[MmVarps.progress] shr REMAINS_SHIFT) and REMAINS_MASK) - 1)
        set(value) {
            val cleared = player.vars[MmVarps.progress] and (REMAINS_MASK shl REMAINS_SHIFT).inv()
            val index = if (value == null) 0 else value.ordinal + 1
            VarPlayerIntMapSetter.set(player, MmVarps.progress, cleared or (index shl REMAINS_SHIFT))
        }

    private fun ProtectedAccess.setGnomeVar(varbit: VarBitType, value: Int) {
        if (player.vars[varbit] < value) VarPlayerIntMapSetter.set(player, varbit, value)
    }

    /* Sub-progress at [TRIP] (OSRS keeps the whole trip at 1-2), in the real `mm_gnomes` varbits. */

    private fun ProtectedAccess.ordersWritten(): Boolean = player.vars[MmVarBits.narnode] >= NARNODE_ORDERS

    private fun ProtectedAccess.ordersHanded(): Boolean = player.vars[MmVarBits.daero] >= DAERO_TRAVEL

    private fun ProtectedAccess.puzzleSolved(): Boolean = player.vars[MmVarBits.daero] >= DAERO_SOLVED

    /** Daero's hangar task not yet given ("before being tasked with aligning it"). */
    private fun ProtectedAccess.beforeHangarTask(): Boolean =
        state < TRIP || (state == TRIP && (!ordersHanded() || (!puzzleSolved() && !flag(HANGAR_INTRO))))

    /** Garkor has seen the Karamjan monkey disguise (OSRS `mm_garkor` 3, within [DISGUISED]). */
    private fun ProtectedAccess.sawDisguise(): Boolean =
        state > DISGUISED || (state == DISGUISED && player.vars[MmVarBits.garkor] >= GARKOR_DISGUISE)

    private fun ProtectedAccess.wears(obj: ObjType): Boolean = invTotal(worn, obj) > 0

    private fun ProtectedAccess.has(obj: ObjType): Boolean = carries(obj) || wears(obj)

    private fun ProtectedAccess.giveIfMissing(obj: ObjType) {
        if (!has(obj)) invAddOrDrop(objRepo, obj)
    }

    private fun ProtectedAccess.wearsAmulet(): Boolean = wears(MmObjs.amulet)

    private fun ProtectedAccess.isKaramjan(): Boolean = wears(MmObjs.karamjan_greegree)

    private fun ProtectedAccess.wearsGreegree(): Boolean = MonkeyRemains.entries.any { wears(it.greegree()) }

    private fun ProtectedAccess.disguised(): Boolean = wearsGreegree() && wearsAmulet()

    /** Monkeys only make sense through the m'speak amulet. */
    private fun ProtectedAccess.understands(): Boolean {
        if (wearsAmulet()) return true
        mes("You cannot understand what the monkey is saying.") // Authored (not Wiki).
        return false
    }

    private fun ProtectedAccess.inHangar(): Boolean = player.coords.z > UNDERGROUND_Z

    private fun ProtectedAccess.onCrashIsland(): Boolean = player.coords.x >= CRASH_ISLAND_X

    private fun ProtectedAccess.canTalkNarnode(): Boolean =
        player.isQuestComplete(GRAND_TREE) && player.isQuestComplete(TREE_GNOME_VILLAGE)

    /* Dialogue */

    private fun ProtectedAccess.mmHooks(
        conds: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    ): MmHooks = MmHooks(conds, options, boxes, player.appearance.bodyType != constants.bodytype_a)

    private suspend fun ProtectedAccess.talk(npc: Npc?, section: String, hooks: MmHooks = mmHooks()) {
        runNodes(npc, dialogue.section(section), hooks)
    }

    private suspend fun ProtectedAccess.runNodes(npc: Npc?, nodes: List<Node>, hooks: MmHooks = mmHooks()) {
        val conversation: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = conversation) else startDialogue(conversation)
    }

    /** The children of [section]'s condition [cond] (a branch played on its own). */
    private fun condNodes(section: String, cond: String): List<Node> =
        dialogue.section(section).firstOrNull { it is Node.Cond && it.text == cond }?.children.orEmpty()

    /**
     * Sections whose "options" are the Wiki's "Dialogue 1/2/3" variants: plays one at random, then
     * (when [rest]) the nodes after the variants.
     */
    private suspend fun ProtectedAccess.randomBranch(npc: Npc?, section: String, rest: Boolean = false) {
        val nodes = dialogue.section(section)
        val variants = nodes.filterIsInstance<Node.Option>().filter { it.label.startsWith("Dialogue") }
        val picked = variants.getOrNull(random.of(variants.size.coerceAtLeast(1)))?.children.orEmpty()
        val after = if (rest) nodes.filter { it !is Node.Option } else emptyList()
        val played = picked.filterNot { it is Node.Action && it.tag == "continues" } + after
        runNodes(npc, played)
    }

    /** Fades to [pin] (nearest free tile) unless that zone isn't loaded. */
    private suspend fun ProtectedAccess.travel(pin: CoordGrid, message: String? = null): Boolean {
        val dest = collision.nearestWalkable(pin, 3)
        if (!collision.isZoneValid(dest) || (collision[dest.x, dest.z, dest.level] and BLOCKED) != 0) {
            mes("You can't travel there right now.") // Authored (not Wiki).
            return false
        }
        message?.let { mes(it) }
        fadeOverlay(startColour = 0, startTransparency = 255, endColour = 0, endTransparency = 0, clientDuration = 50)
        delay(TRAVEL_TICKS)
        telejump(dest)
        delay(1)
        fadeOverlay(startColour = 0, startTransparency = 0, endColour = 0, endTransparency = 255, clientDuration = 50)
        closeFadeOverlay()
        return true
    }

    /* King Narnode */

    private suspend fun ProtectedAccess.talkNarnode(npc: Npc) {
        when {
            state == 0 -> offerQuest(npc)
            state == STARTED ->
                if (has(MmObjs.seal)) {
                    talk(npc, "Talking to King Narnode after starting the quest")
                } else {
                    val hooks = mmHooks(boxes = mapOf(SEAL_BOX to { invAddOrDrop(objRepo, MmObjs.seal); false }))
                    talk(npc, "Talking to King Narnode after losing the royal seal", hooks)
                }
            state == TRIP && !ordersWritten() -> {
                val hooks = mmHooks(boxes = mapOf(ORDERS_BOX to { giveIfMissing(MmObjs.orders); false }))
                talk(npc, "Returning to King Narnode", hooks)
                setGnomeVar(MmVarBits.narnode, NARNODE_ORDERS) // QH 2: mm_narnode 7 (was our 2 -> 3).
            }
            state in DEMON_SLAIN until COMPLETE -> finishQuest(npc) // QH 6/7 -> 9.
            state in TRIP until COMPLETE -> {
                val handed = state > TRIP || ordersHanded()
                val hooks =
                    mmHooks(
                        conds =
                            mapOf(
                                "If you still have the orders:" to { handed || has(MmObjs.orders) },
                                "If you lost the orders:" to { !handed && !has(MmObjs.orders) },
                            ),
                        boxes = mapOf(ORDERS_BOX to { giveIfMissing(MmObjs.orders); false }),
                    )
                talk(npc, "Talking to King Narnode again", hooks)
            }
            else -> talk(npc, "King Narnode")
        }
    }

    private suspend fun ProtectedAccess.offerQuest(npc: Npc) {
        val hooks =
            mmHooks(
                options = mapOf("Yes." to { if (state == 0) setStage(STARTED) }, "No." to { setFlag(DECLINED) }),
                boxes = mapOf(SEAL_BOX to { giveIfMissing(MmObjs.seal); false }),
            )
        val section =
            if (flag(DECLINED)) "Talking to King Narnode again after previously declining to help" else "Talking to King Narnode Shareen"
        talk(npc, section, hooks)
    }

    private suspend fun ProtectedAccess.finishQuest(npc: Npc) {
        // QH 6 -> 7: the report given, the sigil shown (both QH talkToNarnodeToFinish); a close
        // before the reward leaves 7, and Narnode again pays out.
        val hooks =
            mmHooks(boxes = mapOf(SIGIL_SHOWN_BOX to { if (state == DEMON_SLAIN) setStage(REPORTED); false }))
        talk(npc, "Returning to King Narnode (2)", hooks)
        completeQuest(MONKEY_MADNESS_I) // 10,000 coins and 3 diamonds come from the reward hook.
    }

    /* The shipyard */

    private suspend fun ProtectedAccess.talkForeman(npc: Npc) {
        val hooks = mmHooks(conds = mapOf("First time:" to { !flag(FOREMAN_MET) }))
        talk(npc, "Talking to the foreman", hooks)
        setFlag(FOREMAN_MET)
    }

    private suspend fun ProtectedAccess.talkCaranock(npc: Npc) {
        if (state == STARTED) {
            talk(npc, "Talking to G.L.O. Caranock")
            setStage(TRIP)
        } else {
            talk(npc, "Talking to Caranock again")
        }
    }

    /* Daero */

    private suspend fun ProtectedAccess.talkDaero(npc: Npc) {
        if (inHangar()) {
            talkDaeroHangar(npc)
            return
        }
        when {
            state < TRIP || (state == TRIP && !ordersWritten()) -> startDialogue(npc) {
                chatNpc(neutral, "Greetings, adventurer. I am rather busy attending to the tree.") // Authored (not Wiki).
            }
            state == TRIP && !ordersHanded() -> daeroOrders(npc)
            state < COMPLETE -> {
                var go = false
                talk(npc, "Talking to Daero outside of the bunker", mmHooks(boxes = mapOf(BLINDFOLD_BOX to { go = true; false })))
                if (go) toHangar()
            }
            else -> daeroTraining(npc)
        }
    }

    private suspend fun ProtectedAccess.daeroOrders(npc: Npc) {
        var handed = false
        var go = false
        val hooks =
            mmHooks(
                conds =
                    mapOf(
                        "If you don't have the orders:" to { !has(MmObjs.orders) },
                        "If you have the orders:" to { has(MmObjs.orders) },
                    ),
                boxes =
                    mapOf(
                        "You hand King Narnode's orders to Daero." to {
                            handed = invDel(inv, MmObjs.orders).success
                            false
                        },
                        BLINDFOLD_BOX to { go = true; false },
                    ),
            )
        // The orders leave the inventory in a box: closing after it must still advance the stage.
        commitOnClose({
            // QH 2: mm_daero 4 (was our 3 -> 4).
            if (handed) setGnomeVar(MmVarBits.daero, DAERO_TRAVEL)
        }) {
            talk(npc, "Speaking to Daero", hooks)
        }
        if (handed && go) toHangar()
    }

    private suspend fun ProtectedAccess.toHangar() {
        travel(HANGAR_ARRIVAL)
    }

    private suspend fun ProtectedAccess.talkDaeroHangar(npc: Npc) {
        val hangar = state == TRIP && ordersHanded() && !puzzleSolved()
        when {
            hangar && !flag(HANGAR_INTRO) -> {
                talk(npc, "Speaking to Daero in the underground hangar")
                setFlag(HANGAR_INTRO)
                setGnomeVar(MmVarBits.daero, DAERO_PUZZLE)
            }
            hangar -> talk(npc, "Talking to Daero in the hangar before completing the puzzle")
            state == TRIP && puzzleSolved() && !flag(DAERO_POST) -> {
                talk(npc, "Speaking to Daero in the underground hangar after the puzzle is complete")
                setFlag(DAERO_POST)
                setGnomeVar(MmVarBits.daero, DAERO_POST_PUZZLE)
                setGnomeVar(MmVarBits.waydar, WAYDAR_TRAVEL)
            }
            else -> talk(npc, "Talking to Daero again")
        }
    }

    private suspend fun ProtectedAccess.travelDaero() {
        if (inHangar()) {
            talk(null, "Selecting Travel at Daero when in the hangar")
            travel(GRAND_TREE_DAERO)
        } else if (state > TRIP || ordersHanded()) {
            mes(BLINDFOLD_BOX)
            toHangar()
        }
    }

    private suspend fun ProtectedAccess.daeroTraining(npc: Npc) {
        var go = false
        val hooks =
            mmHooks(
                options =
                    mapOf(
                        "Focus on increasing strength and stamina..." to { train(attackDefence = false) },
                        "Focus on improving attack and defence techniques..." to { train(attackDefence = true) },
                    ),
                boxes = mapOf(BLINDFOLD_BOX to { go = true; false }),
            )
        talk(npc, "Daero", hooks)
        if (go) toHangar()
    }

    private fun ProtectedAccess.train(attackDefence: Boolean) {
        if (flag(TRAINED)) return
        val (high, low) =
            if (attackDefence) {
                listOf(stats.attack, stats.defence) to listOf(stats.strength, stats.hitpoints)
            } else {
                listOf(stats.strength, stats.hitpoints) to listOf(stats.attack, stats.defence)
            }
        for (stat in high) statAdvance(stat, TRAINING_HIGH_XP * xpMods.get(player, stat))
        for (stat in low) statAdvance(stat, TRAINING_LOW_XP * xpMods.get(player, stat))
        setFlag(TRAINED)
    }

    /* The hangar */

    private suspend fun ProtectedAccess.operatePanel() {
        when {
            beforeHangarTask() -> talk(null, "Interacting with the panel before being tasked with aligning it")
            state == TRIP && !puzzleSolved() -> {
                // Simplified: the sliding puzzle is taken as solved.
                talk(null, "Upon solving the puzzle")
                setGnomeVar(MmVarBits.daero, DAERO_SOLVED) // QH 2: mm_daero 6 (was our 4 -> 5).
            }
            else -> mes("The hangar has already been reinitialised.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.searchCrate(section: String, obj: ObjType) {
        var take = false
        talk(null, section, mmHooks(options = mapOf("Yes" to { take = true })))
        if (!take) return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, obj)
    }

    /* Waydar */

    private suspend fun ProtectedAccess.talkWaydar(npc: Npc) {
        if (inHangar()) {
            when {
                beforeHangarTask() -> talk(npc, "Talking to Waydar before Daero")
                state == TRIP && !puzzleSolved() -> talk(npc, "Talking to Waydar before completing the puzzle")
                state == TRIP && !flag(DAERO_POST) -> talk(npc, "Speaking to Waydar after solving the puzzle")
                else -> {
                    var go = false
                    val section = if (state == TRIP && !flag(LUMDO_REFUSED)) "Travelling with Waydar" else "Talking to Waydar in the bunker"
                    talk(npc, section, mmHooks(options = mapOf("Yes" to { go = true })))
                    if (go) flyToCrashIsland()
                }
            }
            return
        }
        if (state == TRIP && puzzleSolved()) {
            if (!flag(LUMDO_REFUSED)) {
                talk(npc, "Speaking to Waydar on Crash Island")
                return
            }
            var home = false
            val hooks =
                mmHooks(
                    options =
                        mapOf(
                            "I cannot convince Lumdo to take us to the island..." to { orderLumdo() },
                            "Can you take me back to your kingdom?" to { home = true },
                        )
                )
            talk(npc, "Returning to Waydar on Crash Island", hooks)
            if (home) flyHome()
            return
        }
        var home = false
        talk(npc, "Talking to Waydar on Crash Island", mmHooks(options = mapOf("I need to return to your kingdom." to { home = true })))
        if (home) flyHome()
    }

    private fun ProtectedAccess.orderLumdo() {
        setFlag(LUMDO_ORDERED)
        setGnomeVar(MmVarBits.lumdo, LUMDO_TRAVEL)
        if (state == TRIP) setStage(ATOLL) // QH 2 -> 3 (was our 5 -> 6, on Lumdo's rowing).
    }

    private suspend fun ProtectedAccess.travelWaydar() {
        when {
            !inHangar() -> flyHome()
            state > TRIP || (state == TRIP && flag(DAERO_POST)) -> flyToCrashIsland()
            else -> talk(null, "Speaking to Waydar after solving the puzzle")
        }
    }

    private suspend fun ProtectedAccess.flyToCrashIsland() {
        travel(CRASH_ISLAND, "You board the military glider.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.flyHome() {
        travel(GLIDER_HOME, "You board the military glider.") // Authored (not Wiki).
    }

    /* Lumdo */

    private suspend fun ProtectedAccess.talkLumdo(npc: Npc) {
        if (!onCrashIsland()) {
            talk(npc, "Talking to Lumbo on Ape Atoll")
            travel(CRASH_ISLAND)
            return
        }
        when {
            state < TRIP || (state == TRIP && !puzzleSolved()) -> talk(npc, "Talking to Lumbo again")
            state == TRIP && !flag(LUMDO_REFUSED) -> {
                talk(npc, "Speaking to Lumdo", mmHooks(conds = mapOf("If the player still has the royal seal:" to { has(MmObjs.seal) })))
                setFlag(LUMDO_REFUSED)
            }
            state == TRIP -> talk(npc, "Talking to Lumbo again")
            else -> {
                talk(npc, "Talking to Lumbo on Crash Island")
                rowToAtoll()
            }
        }
    }

    private suspend fun ProtectedAccess.travelLumdo() {
        when {
            !onCrashIsland() -> travel(CRASH_ISLAND)
            state >= ATOLL || flag(LUMDO_ORDERED) -> rowToAtoll()
            else -> talk(null, "Talking to Lumbo again")
        }
    }

    private suspend fun ProtectedAccess.rowToAtoll() {
        travel(APE_ATOLL, "Lumdo rows you across to the atoll.") // Authored (not Wiki).
    }

    /* Ape Atoll: the gate and the jail */

    private suspend fun ProtectedAccess.bambooGate(gate: BoundLocInfo) {
        val outside = player.coords.z < gate.coords.z
        if (!outside || wearsGreegree() || state >= COMPLETE || state < ATOLL) {
            // The gate is a block of four tiles, not a thin wall: to the path behind its middle two.
            telejump(CoordGrid(player.coords.x.coerceIn(GATE_PATH), gate.coords.z + (if (outside) 1 else -1), 0))
            delay(1)
            return
        }
        telejump(collision.nearestWalkable(JAIL_CELL, 1))
        if (!flag(JAILED)) {
            setFlag(JAILED)
            talk(null, "Approaching the bamboo gate")
            return
        }
        startDialogue { mesbox(KNOCKED_OUT_BOX) }
        randomBranch(null, "Getting sent back to jail")
    }

    private suspend fun ProtectedAccess.pickJailDoor(door: BoundLocInfo) {
        mes("You attempt to pick the lock...") // Authored (not Wiki).
        delay(PICK_TICKS)
        mes("You manage to pick the lock.") // Authored (not Wiki).
        passThroughWall(door)
    }

    /* Garkor */

    private suspend fun ProtectedAccess.talkGarkor(npc: Npc) {
        when {
            state >= COMPLETE || flag(DEMON_DEAD) -> talk(npc, "Garkor")
            state < ATOLL -> talk(npc, "Talking to Garkor again")
            state <= DISGUISED && !flag(GARKOR_MET) -> {
                talk(npc, "Talking to Garkor")
                setFlag(GARKOR_MET)
            }
            state <= DISGUISED && !sawDisguise() && wearsGreegree() -> {
                val section = if (flag(PLAN_HEARD)) "Returning to Garkor after hearing his plan" else "Talking to Garkor while disguised"
                val hooks =
                    mmHooks(
                        conds =
                            mapOf(
                                "If the player is not transformed into a Karamjan monkey:" to { !isKaramjan() },
                                "If the player is transformed into a Karamjan monkey:" to { isKaramjan() },
                            )
                    )
                talk(npc, section, hooks)
                setFlag(PLAN_HEARD)
                // QH 4: mm_garkor 3 (was our 6 -> 7; OSRS is at 4 from the greegree on).
                if (isKaramjan() && state == DISGUISED) setGnomeVar(MmVarBits.garkor, GARKOR_DISGUISE)
            }
            state <= DISGUISED && !sawDisguise() && flag(GREEGREE_MADE) -> talk(npc, "Talking to Garkor while not disguised")
            state == ATOLL -> talk(npc, "Talking to Garkor again")
            state == DISGUISED && !flag(MONKEY_DELIVERED) ->
                talk(npc, "Talking to Garkor again after showing him a Karamjan monkey disguise")
            state == DISGUISED -> {
                talk(npc, "Returning to Garkor")
                val hooks = mmHooks(boxes = mapOf("Garkor hands you some kind of medallion." to { giveIfMissing(MmObjs.sigil); false }))
                talk(npc, "Chapter 4", hooks)
                giveIfMissing(MmObjs.sigil)
                setStage(SIGIL) // QH 4 -> 5 (was our 7 -> 8).
            }
            else -> talk(npc, "Talking to Garkor again (2)")
        }
    }

    /* Zooknock */

    private suspend fun ProtectedAccess.talkZooknock(npc: Npc) {
        // A hand-in left pending: an auto-save in the middle of the chat followed by a hard stop keeps
        // all three parts given with nothing back. Wiki: "Talk to Zooknock to get an Enchanted bar and
        // your M'amulet mould back" (rsmod-backlog#1255).
        if (flag(MOULD_GIVEN) && flag(DENTURES_GIVEN) && flag(GOLD_GIVEN)) {
            amuletDone()
            mes("Zooknock hands you back the gold bar and the monkey amulet mould.")
            return
        }
        when {
            state < ATOLL -> talk(npc, "Talking to Zooknock again while having not yet talked to Garkor")
            state >= COMPLETE || flag(DEMON_DEAD) -> talk(npc, "Talking to Zooknock (2)")
            !flag(ZOOK_MET) -> {
                val garkor = flag(GARKOR_MET)
                val hooks =
                    mmHooks(
                        conds =
                            mapOf(
                                "Before talking to Sergeant Garkor:" to { !garkor },
                                "After talking to Sergeant Garkor:" to { garkor },
                            )
                    )
                talk(npc, "Talking to Zooknock", hooks)
                setFlag(ZOOK_MET)
                if (garkor) setFlag(ZOOK_BRIEFED)
            }
            !flag(GARKOR_MET) -> talk(npc, "Talking to Zooknock again while having not yet talked to Garkor")
            !flag(ZOOK_BRIEFED) || !flag(GREEGREE_MADE) -> {
                talk(npc, "Talking to Zooknock again after talking to Garkor")
                setFlag(ZOOK_BRIEFED)
            }
            // Both "Yes" answers just mean: hand the materials over again.
            else -> talk(npc, "Talking to Zooknock (2)")
        }
    }

    /** Told about the disguise; a finished quest counts, also one finished by an admin command. */
    private fun ProtectedAccess.zooknockHelps(): Boolean =
        state >= COMPLETE || (state >= ATOLL && flag(ZOOK_BRIEFED))

    private fun ProtectedAccess.resetHandIns() {
        setFlag(TALISMAN_GIVEN, false)
        remainsGiven = null
    }

    private suspend fun ProtectedAccess.handToZooknock(npc: Npc, obj: ObjType) {
        if (!zooknockHelps()) {
            startDialogue(npc) { chatNpc(neutral, "What would I want with that, human?") } // Authored (not Wiki).
            return
        }
        when (obj) {
            MmObjs.mould -> amuletPart(npc, MOULD_GIVEN, obj, "Using the monkey amulet mould on Zooknock")
            MmObjs.dentures -> amuletPart(npc, DENTURES_GIVEN, obj, "Using the monkey dentures on Zooknock")
            MmObjs.gold_bar -> amuletPart(npc, GOLD_GIVEN, obj, "Using the gold bar on Zooknock")
            MmObjs.talisman -> {
                if (flag(TALISMAN_GIVEN)) return
                invDel(inv, obj)
                setFlag(TALISMAN_GIVEN)
                if (remainsGiven == null) talk(npc, "Using the monkey talisman on Zooknock first") else makeGreegree(npc)
            }
            else -> Unit
        }
    }

    private suspend fun ProtectedAccess.amuletPart(npc: Npc, bit: Int, obj: ObjType, section: String) {
        if (flag(bit)) {
            startDialogue(npc) { chatNpc(neutral, "You have already given me that, human.") } // Authored (not Wiki).
            return
        }
        if (carries(MmObjs.enchanted_bar)) {
            startDialogue(npc) { chatNpc(neutral, "You already have the enchanted bar, human.") } // Authored (not Wiki).
            return
        }
        invDel(inv, obj)
        setFlag(bit)
        val done = flag(MOULD_GIVEN) && flag(DENTURES_GIVEN) && flag(GOLD_GIVEN)
        // The part is already taken: closing part-way must still hand back the enchanted bar.
        commitOnClose({ amuletDone() }) { amuletDialogue(npc, obj, section, done) }
    }

    private suspend fun ProtectedAccess.amuletDialogue(npc: Npc, obj: ObjType, section: String, done: Boolean) {
        if (obj == MmObjs.gold_bar) {
            val hooks =
                mmHooks(
                    conds = mapOf("If all items required for the monkeyspeak amulet have been given to Zooknock:" to { done }),
                    boxes = mapOf("Zooknock hands you back the gold bar and the monkey amulet mould." to { amuletDone(); false }),
                )
            talk(npc, section, hooks)
        } else {
            talk(npc, section)
            if (done) {
                val hooks = mmHooks(boxes = mapOf("Zooknock hands you back the gold bar and the monkey amulet mould." to { amuletDone(); false }))
                runNodes(npc, condNodes("Using the gold bar on Zooknock", "If all items required for the monkeyspeak amulet have been given to Zooknock:"), hooks)
            }
        }
    }

    private fun ProtectedAccess.amuletDone() {
        if (!(flag(MOULD_GIVEN) && flag(DENTURES_GIVEN) && flag(GOLD_GIVEN))) return
        setFlag(MOULD_GIVEN, false)
        setFlag(DENTURES_GIVEN, false)
        setFlag(GOLD_GIVEN, false)
        invAddOrDrop(objRepo, MmObjs.enchanted_bar)
        invAddOrDrop(objRepo, MmObjs.mould)
    }

    private suspend fun ProtectedAccess.remainsToZooknock(npc: Npc, remains: MonkeyRemains) {
        if (!zooknockHelps()) {
            startDialogue(npc) { chatNpc(neutral, "What would I want with that, human?") } // Authored (not Wiki).
            return
        }
        if (remainsGiven != null) return
        invDel(inv, remains.obj())
        remainsGiven = remains
        if (!flag(TALISMAN_GIVEN)) talk(npc, "Using the monkey remains on Zooknock first") else makeGreegree(npc)
    }

    private suspend fun ProtectedAccess.makeGreegree(npc: Npc) {
        val remains = remainsGiven ?: return
        var given = false
        fun grant() {
            if (!given) {
                invAddOrDrop(objRepo, remains.greegree())
                given = true
            }
        }
        fun finish() {
            grant()
            resetHandIns()
            setFlag(GREEGREE_MADE)
            if (state == ATOLL) setStage(DISGUISED) // QH 3 -> 4 (was: a flag at our 6).
        }
        // Both items are already taken: closing the chat part-way must still hand the greegree back.
        commitOnClose({ finish() }) {
            talk(
                npc,
                "After using both items on Zooknock",
                mmHooks(boxes = mapOf("Zooknock hands you back the talisman. It seems to glow slightly." to { grant(); false })),
            )
        }
    }

    private suspend fun ProtectedAccess.talkWaymottin(npc: Npc) {
        when {
            state == SIGIL && !flag(DEMON_DEAD) && !has(MmObjs.sigil) -> {
                randomBranch(npc, "Talking to Waymottin without a sigil", rest = true)
                giveIfMissing(MmObjs.sigil)
            }
            state >= COMPLETE -> randomBranch(npc, "Waymottin", rest = true)
            else -> randomBranch(npc, "Talking to Bunkwicket or Waymottin")
        }
    }

    /* The monkey amulet */

    private suspend fun ProtectedAccess.crateOverHole() {
        var down = false
        talk(null, "Searching the crate leading to the area with the mould", mmHooks(options = mapOf("Yes, I'm sure." to { down = true })))
        if (down) telejump(collision.nearestWalkable(MOULD_CAVERN, 3))
    }

    private suspend fun ProtectedAccess.castAmulet() {
        if (!carries(MmObjs.mould)) {
            mes("You need the monkey amulet mould to shape the gold.") // Authored (not Wiki).
            return
        }
        invReplace(inv, MmObjs.enchanted_bar, 1, MmObjs.amulet_unstrung)
        mes("You hold the gold bar in the flames and it melts into the monkey amulet mould.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.stringAmulet() {
        invDel(inv, MmObjs.ball_of_wool)
        invReplace(inv, MmObjs.amulet_unstrung, 1, MmObjs.amulet)
        talk(null, "Stringing the monkeyspeak amulet")
    }

    /* The monkey talisman */

    private suspend fun ProtectedAccess.talkMonkeyChild(npc: Npc) {
        if (!wearsAmulet()) {
            talk(npc, "Talking to the Monkey Child without a m'speak amulet")
            return
        }
        when {
            !flag(CHILD_MET) -> {
                talk(npc, "Talking to the Monkey Child")
                setFlag(CHILD_MET)
            }
            !flag(CHILD_UNCLE) -> {
                talk(npc, "Talking to the Monkey Child again", mmHooks(options = mapOf("Well I'll be a monkey's uncle!" to { setFlag(CHILD_UNCLE) })))
            }
            !flag(BANANAS_GIVEN) && !flag(TALISMAN_TAKEN) -> bananasForChild(npc)
            flag(CHILD_CRYING) -> {
                val hooks = mmHooks(boxes = mapOf(TALISMAN_BOX to { giveTalisman(); false }))
                talk(npc, "If enough time has passed or the player has logged in and out after taking the toy", hooks)
            }
            !flag(TALISMAN_TAKEN) -> {
                talk(npc, "Talking to the Monkey Child after he receives the toy", mmHooks(boxes = mapOf(TALISMAN_BOX to { giveTalisman(); false })))
            }
            else -> {
                val hooks = mmHooks(options = mapOf("I've lost that toy you gave me..." to { setFlag(CHILD_CRYING) }))
                talk(npc, "If the player has previously taken a toy from the monkey child", hooks)
            }
        }
    }

    private suspend fun ProtectedAccess.bananasForChild(npc: Npc) {
        val count = invTotal(inv, MmObjs.banana)
        when {
            count == 0 -> talk(npc, "Talking to the Monkey Child again after selecting the uncle option")
            count < BANANAS -> talk(npc, "Talking to the Monkey Child with less than five bananas")
            else -> {
                val hooks =
                    mmHooks(
                        boxes =
                            mapOf(
                                "You give the monkey child your bananas." to {
                                    invDel(inv, MmObjs.banana, minOf(count, MAX_BANANAS))
                                    setFlag(BANANAS_GIVEN)
                                    false
                                }
                            )
                    )
                talk(npc, "Talking to the Monkey Child with at least five bananas", hooks)
            }
        }
    }

    private fun ProtectedAccess.giveTalisman() {
        if (!flag(TALISMAN_TAKEN) || flag(CHILD_CRYING)) invAddOrDrop(objRepo, MmObjs.talisman)
        setFlag(TALISMAN_TAKEN)
        setFlag(CHILD_CRYING, false)
    }

    private suspend fun ProtectedAccess.toyOnChild(npc: Npc) {
        if (!understands()) return
        if (!flag(TALISMAN_TAKEN)) {
            talk(npc, "Using an item on the Monkey Child")
            return
        }
        invDel(inv, MmObjs.talisman)
        setFlag(TALISMAN_TAKEN, false)
        talk(npc, "Using the toy on the Monkey Child")
    }

    private suspend fun ProtectedAccess.searchBananaTree() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invAdd(inv, MmObjs.banana)
        mes("You pick a banana from the tree.") // Authored (not Wiki).
    }

    /* Awowogei */

    private suspend fun ProtectedAccess.talkElderGuard(npc: Npc) {
        if (!understands()) return
        when {
            !sawDisguise() || !disguised() -> talk(npc, "Talking to an Elder Guard early")
            audienceClaimed() -> enterThroneRoom(npc)
            !flag(KRUK_DONE) && !flag(ELDER_TOLD) -> {
                talk(npc, "Talking to an Elder Guard")
                setFlag(ELDER_TOLD)
            }
            // Simplified: Kruk can be reached through the Elder Guard (his bridge may not be walkable).
            !flag(KRUK_DONE) -> krukAudience(npc)
            else -> enterThroneRoom(npc)
        }
    }

    private suspend fun ProtectedAccess.enterThroneRoom(npc: Npc) {
        startDialogue(npc) { chatNpc(neutral, "Kruk vouches for you. Go on through.") } // Authored (not Wiki).
        telejump(collision.nearestWalkable(THRONE_ROOM, 2))
    }

    /** Another quest wants Awowogei: only once this quest is complete, so it can't change it. */
    private fun ProtectedAccess.audienceClaimed(): Boolean = state >= COMPLETE && audience.claimed(this)

    private suspend fun ProtectedAccess.talkKruk(npc: Npc) {
        if (!understands()) return
        when {
            flag(KRUK_DONE) || state >= SIGIL -> talk(npc, "Talking to Kruk (2)")
            !sawDisguise() || !disguised() -> talk(npc, "Talking to Kruk early")
            else -> krukAudience(npc)
        }
    }

    /** "Talking to Kruk": a Karamjan monkey is escorted to Awowogei. */
    private suspend fun ProtectedAccess.krukAudience(npc: Npc) {
        val hooks =
            mmHooks(
                conds =
                    mapOf(
                        "If the player is transformed into the wrong monkey:" to { !isKaramjan() },
                        "If the player is transformed into a Karamjan monkey:" to { isKaramjan() },
                    )
            )
        talk(npc, "Talking to Kruk", hooks)
        if (!isKaramjan()) return
        setFlag(KRUK_DONE)
        telejump(collision.nearestWalkable(THRONE_ROOM, 2))
    }

    private suspend fun ProtectedAccess.talkAwowogei() {
        if (!understands()) return
        if (!disguised()) {
            mes("Awowogei ignores you.") // Authored (not Wiki).
            return
        }
        if (audienceClaimed()) return audience.talk(this)
        when {
            !sawDisguise() || !flag(KRUK_DONE) -> mes("Awowogei ignores you.") // Authored (not Wiki).
            !flag(AWOWOGEI_ASKED) -> {
                talk(null, "Talking to Awowogei")
                setFlag(AWOWOGEI_ASKED)
            }
            !flag(MONKEY_DELIVERED) && !carries(MmObjs.monkey) -> talk(null, "Talking to Awowogei again before freeing a monkey")
            !flag(MONKEY_DELIVERED) -> {
                invDel(inv, MmObjs.monkey)
                setFlag(MONKEY_DELIVERED)
                talk(null, "Bringing Awowogei a monkey")
            }
            else -> {
                val hooks =
                    mmHooks(conds = mapOf("As a Karamjan monkey:" to { isKaramjan() }, "As another kind of monkey:" to { !isKaramjan() }))
                talk(null, "Talking to Awowogei again", hooks)
            }
        }
    }

    private suspend fun ProtectedAccess.talkMinder(npc: Npc) {
        val wanted = sawDisguise() && state == DISGUISED && flag(AWOWOGEI_ASKED) && !flag(MONKEY_DELIVERED) && !carries(MmObjs.monkey)
        if (!wanted || !disguised()) {
            // Ardougne Hard: "Have a zookeeper put you in Ardougne Zoo's monkey cage." (Wiki: only
            // as a Karamjan monkey).
            if (isKaramjan() && wearsAmulet()) {
                talk(npc, "Getting captured by the monkey minder")
                putInPen()
                diaries.complete(player, DiaryTask.ArdyMonkeyCage)
                return
            }
            talk(npc, "Talking to the monkey minder")
            return
        }
        talk(npc, "Getting captured by the monkey minder")
        putInPen()
        if (isKaramjan()) diaries.complete(player, DiaryTask.ArdyMonkeyCage)
        talk(null, "Talking to a monkey in the cage")
        if (inv.isFull()) {
            mes("You don't have room for the monkey.") // Authored (not Wiki).
            return
        }
        invAdd(inv, MmObjs.monkey)
        mes("The monkey jumps into your backpack.") // Authored (not Wiki).
    }

    /*
     * The zoo's monkey pen (Wiki, Monkey Madness I: the minder "will place you in the cage"; to leave,
     * "unequip the greegree and speak to the Monkey minder again. He will be confused and let you
     * out."). The minder stands outside the railings, so taking the greegree off inside the pen is
     * enough: he notices on the next check ("Escaping the cage") and lets you out by his post.
     */
    private fun ProtectedAccess.putInPen() {
        telejump(collision.nearestWalkable(PEN_INSIDE, 1))
        player.timer(MmTimers.zoo_pen, PEN_CHECK_TICKS)
    }

    private fun inPen(player: Player): Boolean {
        val c = player.coords
        return c.level == 0 && c.x in PEN_X && c.z in PEN_Z
    }

    private suspend fun ProtectedAccess.penTick() {
        if (!inPen(player)) {
            clearTimer(MmTimers.zoo_pen) // Teleported or walked out some other way.
            return
        }
        if (wearsGreegree()) return
        // Out first, then his lines: closing the chat can't leave anyone behind the railings.
        clearTimer(MmTimers.zoo_pen)
        telejump(collision.nearestWalkable(PEN_EXIT, 2))
        talk(null, "Escaping the cage")
    }

    /* The final battle */

    private suspend fun ProtectedAccess.wearSigil() {
        if (state != SIGIL || flag(DEMON_DEAD)) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        var go = false
        val existing = spawns.active(player, DEMON_KEY)
        val hooks =
            mmHooks(
                conds = mapOf("First time:" to { existing == null }, "Subsequent times:" to { existing != null }),
                options = mapOf("Yes" to { go = true }),
            )
        talk(null, "Equipping the sigil", hooks)
        if (!go) return
        val arena = if (zoneReady(PLANTATION)) PLANTATION else GRAND_TREE_COURTYARD
        if (!travel(arena)) return
        // Who died or teleported out left him there, wounded: the sigil starts the fight anew.
        spawns.despawn(player, DEMON_KEY)
        val spot =
            room.across(player.coords, npcTypes[MmNpcs.demon].size, DEMON_GAP)
                ?: collision.nearestWalkable(player.coords.translate(0, DEMON_GAP), 3)
        val demon = spawns.spawn(player, DEMON_KEY, MmNpcs.demon, spot, DEMON_TICKS, onKilled = ::demonKilled)
        demon.opPlayer2(player, aiInteractions)
    }

    private fun zoneReady(pin: CoordGrid): Boolean {
        val dest = collision.nearestWalkable(pin, 3)
        return collision.isZoneValid(dest) && (collision[dest.x, dest.z, dest.level] and BLOCKED) == 0
    }

    private fun demonKilled(player: Player) {
        if (player.questState(MONKEY_MADNESS_I) != SIGIL || player.flag(DEMON_DEAD)) return
        player.setFlag(DEMON_DEAD)
        player.setQuestState(MONKEY_MADNESS_I, DEMON_SLAIN) // QH 5 -> 6 (was: a flag at our 8).
        // A busy player (an animation, a delay) still gets the gnomes and the way out: launch() would refuse them and
        // leave them on the platform (rsmod-backlog#1383). A dying one dies as usual and goes on from Narnode.
        launcher.launchWinScene(player) { afterBattle() }
    }

    private fun npcKilled(event: NpcKilledEvent) {
        val player = event.hero
        if (event.npc.type.name.lowercase() != "monkey") return
        if (player.questState(MONKEY_MADNESS_I) !in STARTED..ATOLL || player.flag(GREEGREE_MADE)) return
        val inv = player.inv
        if (MonkeyRemains.entries.any { inv.count(objTypes[it.obj()]) > 0 }) return
        objRepo.add(MmObjs.monkey_bones, event.npc.coords, DROP_TICKS, player)
    }

    private suspend fun ProtectedAccess.afterBattle() {
        // Closing their talk doesn't leave the player behind.
        commitOnClose({ if (onPlatform(player.coords)) telejump(collision.nearestWalkable(APE_ATOLL, 3)) }) {
            talk(null, "Talking to Garkor after killing the Jungle Demon")
            talk(null, "Talking to Zooknock (3)")
            travel(APE_ATOLL)
        }
    }

    private fun onPlatform(at: CoordGrid): Boolean = at.level == 1 && at.x in PLATFORM_X && at.z in PLATFORM_Z

    private fun inOldArena(at: CoordGrid): Boolean = at.level == 0 && at.x in OLD_ARENA_X && at.z in OLD_ARENA_Z

    /** Hooks for this quest: "Otherwise:" is the fallback condition; fills the Wiki's gendered pairs. */
    private class MmHooks(
        private val conds: Map<String, () -> Boolean>,
        private val options: Map<String, suspend () -> Unit>,
        private val boxes: Map<String, suspend () -> Boolean>,
        private val female: Boolean,
    ) : QuestDialogueHooks {
        override fun condition(text: String): Boolean = conds[text]?.invoke() ?: (text == OTHERWISE)

        override suspend fun Dialogue.onOption(label: String) {
            options[label]?.invoke()
        }

        override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke() ?: false

        override fun rewrite(text: String): String =
            text
                .replace("[He is/She is/They are]", if (female) "She is" else "He is")
                .replace("[he's/she's/they've]", if (female) "she's" else "he's")
    }

    companion object {
        /** Ardougne Zoo's monkey pen (cache map: railings at x 2599/2607, z 3275/3283). */
        val PEN_X = 2600..2606
        val PEN_Z = 3276..3282
        val PEN_INSIDE = CoordGrid(2605, 3279, 0)
        /** Beside the minder's post (2608,3278), outside the east railing. */
        val PEN_EXIT = CoordGrid(2608, 3280, 0)
        const val PEN_CHECK_TICKS = 2
        private val logger = InlineLogger()

        // Real OSRS values (Quest Helper MonkeyMadnessI; endstate 9). Ryan unstarted: no migration.
        const val STARTED = 1 // The shipyard: G.L.O. Caranock.
        const val TRIP = 2 // Narnode's orders, Daero, the hangar puzzle, Waydar, Lumdo (mm_gnomes varbits).
        const val ATOLL = 3 // Lumdo rows you over: Garkor, the amulet, the talisman, the greegree.
        const val DISGUISED = 4 // Garkor (mm_garkor 3), Kruk, Awowogei, the zoo monkey.
        const val SIGIL = 5 // The 10th squad sigil and the Jungle Demon.
        const val DEMON_SLAIN = 6 // Back to King Narnode.
        const val REPORTED = 7 // Narnode heard the report and saw the sigil; the reward is next.
        const val COMPLETE = 9

        /* mm1_progress bits */
        private const val DECLINED = 1
        private const val FOREMAN_MET = 1 shl 1
        private const val HANGAR_INTRO = 1 shl 2
        private const val DAERO_POST = 1 shl 3
        private const val LUMDO_REFUSED = 1 shl 4
        private const val LUMDO_ORDERED = 1 shl 5
        private const val JAILED = 1 shl 6
        private const val GARKOR_MET = 1 shl 7
        private const val ZOOK_MET = 1 shl 8
        private const val ZOOK_BRIEFED = 1 shl 9
        private const val MOULD_GIVEN = 1 shl 10
        private const val DENTURES_GIVEN = 1 shl 11
        private const val GOLD_GIVEN = 1 shl 12
        private const val CHILD_MET = 1 shl 13
        private const val CHILD_UNCLE = 1 shl 14
        private const val BANANAS_GIVEN = 1 shl 15
        private const val TALISMAN_TAKEN = 1 shl 16
        private const val CHILD_CRYING = 1 shl 17
        private const val TALISMAN_GIVEN = 1 shl 18
        private const val GREEGREE_MADE = 1 shl 19
        private const val PLAN_HEARD = 1 shl 20
        private const val KRUK_DONE = 1 shl 21
        private const val AWOWOGEI_ASKED = 1 shl 22
        private const val MONKEY_DELIVERED = 1 shl 23
        private const val DEMON_DEAD = 1 shl 24
        private const val TRAINED = 1 shl 25
        private const val ELDER_TOLD = 1 shl 30
        private const val REMAINS_SHIFT = 26
        private const val REMAINS_MASK = 0xF

        /* mm_gnomes varbit values that show the Travel children. */
        private const val DAERO_TRAVEL = 4
        private const val WAYDAR_TRAVEL = 1
        private const val LUMDO_TRAVEL = 3

        /* mm_gnomes varbit values Quest Helper reads (sub-progress within TRIP and DISGUISED). */
        private const val NARNODE_ORDERS = 7
        private const val DAERO_PUZZLE = 5
        private const val DAERO_SOLVED = 6
        private const val DAERO_POST_PUZZLE = 7
        private const val GARKOR_DISGUISE = 3

        private const val REWARD_COINS = 10_000
        private const val REWARD_DIAMONDS = 3
        private const val TRAINING_HIGH_XP = 35_000.0
        private const val TRAINING_LOW_XP = 20_000.0
        private const val BANANAS = 5
        private const val MAX_BANANAS = 20
        private const val TRAVEL_TICKS = 3
        private const val PICK_TICKS = 2
        private const val DEMON_TICKS = 1000
        private const val DEMON_KEY = "mm1_jungle_demon"
        /** Authored: tiles between the player and him when the sigil brings them there. */
        private const val DEMON_GAP = 5
        private const val DROP_TICKS = 200
        private const val UNDERGROUND_Z = 9000
        private const val CRASH_ISLAND_X = 2850
        private const val BLOCKED = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
        private const val OTHERWISE = "Otherwise:"
        private const val SEAL_BOX = "Narnode hands you a copy of the Royal Seal."
        private const val ORDERS_BOX = "Narnode hands you some handwritten orders."
        private const val SIGIL_SHOWN_BOX = "You show King Narnode your sigil."
        private const val BLINDFOLD_BOX = "You wear the blindfold Daero hands you."
        private const val KNOCKED_OUT_BOX = "You have been hit by poisoned arrows and knocked out!"
        private const val TALISMAN_BOX = "The monkey child gives you some kind of talisman."

        private val HANGAR_ARRIVAL = CoordGrid(2392, 9888, 0)
        private val GRAND_TREE_DAERO = CoordGrid(2483, 3487, 1)
        private val CRASH_ISLAND = CoordGrid(2893, 2725, 0)
        private val GLIDER_HOME = CoordGrid(2393, 3465, 0)
        private val APE_ATOLL = CoordGrid(2801, 2706, 0)
        /** The bamboo gate (2719..2722, 2766): the two tiles of path that lead to it, and the fence's own tiles. */
        private val GATE_PATH = 2720..2721
        private val BEFORE_GATE = CoordGrid(2720, 2765, 0)
        private val INSIDE_FENCE = (2718..2722).map { CoordGrid(it, 2766, 0) }.toSet()
        private val JAIL_CELL = CoordGrid(2771, 2793, 0)
        private val THRONE_ROOM = CoordGrid(2802, 2763, 0)
        /**
         * Authored tile, beside the rope up (cache map and Quest Helper leaveTempleDungeon: 2808,9201).
         * Quest Helper puts the crack (2805,9199) "just under where you entered".
         */
        val TEMPLE_DUNGEON = CoordGrid(2807, 9201, 0)
        /** Quest Helper's path tile at the trapdoor (2807,2785): the floor between it and the ladder. */
        val TEMPLE_TRAPDOOR_SIDE = CoordGrid(2806, 2785, 0)
        private val MOULD_CAVERN = CoordGrid(2769, 9165, 0)
        /** On the platform (Wiki "Banana plantation (Ape Atoll)": 2716,9188), south of the statue; the tile is ours. */
        private val PLANTATION = CoordGrid(2715, 9172, 1)
        /** The platform with its four bridges and the ledge around it. */
        private val PLATFORM_X = 2689..2745
        private val PLATFORM_Z = 9157..9213
        private val OLD_ARENA_X = 2413..2420
        private val OLD_ARENA_Z = 9907..9914
        private val GRAND_TREE_COURTYARD = CoordGrid(2465, 3484, 0)

        val MONKEY_MADNESS_I =
            QuestDef(
                name = "Monkey Madness I",
                varp = { MmVarps.quest },
                complete = COMPLETE,
                questPoints = 3,
                rewards =
                    listOf(
                        "10,000 Coins",
                        "3 Diamonds",
                        "35,000/20,000 combat XP from Daero",
                        "Ability to wield the Dragon scimitar",
                    ),
                scrollObj = { MmObjs.sigil },
                listRow = "quest_monkeymadness1",
                completionVars =
                    listOf(
                        // Travel to Ape Atoll (Daero, Waydar, Lumdo) is set mid-quest.
                        CompletionVar({ MmVarBits.daero }, DAERO_TRAVEL),
                        CompletionVar({ MmVarBits.waydar }, WAYDAR_TRAVEL),
                        CompletionVar({ MmVarBits.lumdo }, LUMDO_TRAVEL),
                    ),
            )
    }
}

/** Monkey remains Zooknock accepts, and the greegree each makes. */
internal enum class MonkeyRemains(val obj: () -> ObjType, val greegree: () -> ObjType) {
    Monkey({ MmObjs.monkey_bones }, { MmObjs.karamjan_greegree }),
    Corpse({ MmObjs.monkey_corpse }, { MmObjs.karamjan_greegree }),
    SmallNinja({ MmObjs.small_ninja_bones }, { MmObjs.small_ninja_greegree }),
    MediumNinja({ MmObjs.medium_ninja_bones }, { MmObjs.medium_ninja_greegree }),
    Gorilla({ MmObjs.gorilla_bones }, { MmObjs.gorilla_greegree }),
    BeardedGorilla({ MmObjs.bearded_gorilla_bones }, { MmObjs.bearded_gorilla_greegree }),
    SmallZombie({ MmObjs.small_zombie_bones }, { MmObjs.small_zombie_greegree }),
    LargeZombie({ MmObjs.large_zombie_bones }, { MmObjs.large_zombie_greegree }),
    AncientSkull({ MmObjs.ancient_skull }, { MmObjs.ancient_greegree }),
}

// Every cache ref Monkey Madness I uses (re-check after cache updates).

internal object MmTimers : TimerReferences() {
    val zoo_pen = find("mm_zoo_pen")
}

internal object MmNpcs : NpcReferences() {
    val narnode_talk = find("grandtree_narnode_1op")
    val kings = listOf(find("grandtree_narnode_1op"), find("grandtree_narnode_2ops"))
    val foreman = find("grandtree_foreman")
    val shipyard_worker = find("shipyardworker1")
    val caranock = find("mm_caranock")
    val daero = find("mm_daero")
    val daero_talk = find("mm_daero_1op")
    val waydar = find("mm_waydar")
    val waydar_talk = find("mm_waydar_1op")
    val lumdo = find("mm_lumdo")
    val lumdo_talk = find("mm_lumdo_1op")
    val lumo_talk = find("mm_lumo_aa")
    val bunkdo_talk = find("mm_bunkdo_aa")
    val carado_talk = find("mm_carado_aa")
    val karam = find("mm_karam")
    val karam_talk = find("mm_karam_aa1")
    val garkor = find("mm_garkor")
    val garkor_talk = find("mm_garkor_aa")
    val zooknock = find("mm_zooknock")
    val zooknock_talk = find("mm_zooknock_aa")
    val waymottin = find("mm_waymottin")
    val waymottin_talk = find("mm_waymottin_aa")
    val bunkwicket = find("mm_bunkwicket")
    val bunkwicket_talk = find("mm_bunkwicket_aa")
    val kruk = find("mm_kruk_multi")
    val kruk_talk = find("mm_kruk")
    val elder_guard = find("mm_elder_guard_1")
    val awowogei = find("mm_awowogei_cutscene")
    val uwogo = find("mm_uwogo")
    val muruwoi = find("mm_murowoi")
    val monkey_child = find("mm_monkey_child")
    val monkey_minder = find("mm_monkey_minder")
    val zoo_monkey = find("mm_zoo_monkey")
    val demon = find("mm_demon")
    val daga = find("mm_daga")
}

/** Looked at every tick: whether he stands or comes (specs/jungle_demon.toml). [maxRange] is ours: from where he starts, all of the platform. */
internal object JungleDemonEditor : NpcEditor() {
    init {
        edit(MmNpcs.demon) {
            timer = 1
            maxRange = 40
        }
    }
}

internal object MmLocs : LocReferences() {
    val panel = find("bunker_controlpanal")
    val spare_controls = find("mm_reinitialisation_crate")
    val denture_crate = find("mm_denture_crate")
    val mould_crate = find("mm_monkey_amulet_mould_crate")
    val crate_over_hole = find("mm_crate_over_hole")
    val banana_trees =
        listOf(
            find("mm_bananatreefull"),
            find("mm_bananatreefour"),
            find("mm_bananatreethree"),
            find("mm_bananatreetwo"),
            find("mm_bananatreeone"),
        )
    val gates = listOf(find("mm_bamboo_largedoor"), find("mm_bamboo_largedoor_left"))
    val jail_door = find("mm_jail_door")
    val jail_door_gnomes = find("mm_jail_door_unpickable")
    val temple_trapdoor = find("mm_temple_trapdoor_open")
    val temple_trapdoor_closed = find("mm_temple_trapdoor")
    val temple_rope = find("mm_climbing_rope_bottom_temple")
    val throne = find("mm_throne")
    val flame_walls = listOf(find("mm_iban_firewall_straight"), find("mm_iban_firewall_diagonal"))
}

internal object MmObjs : ObjReferences() {
    val coins = find("coins")
    val diamond = find("diamond")
    val gold_bar = find("gold_bar")
    val ball_of_wool = find("ball_of_wool")
    val banana = find("banana")
    val seal = find("mm_gnome_royal_seal")
    val orders = find("mm_narnode_orders")
    val spare_controls = find("mm_reinitialisation_hint")
    val dentures = find("mm_monkey_dentures")
    val mould = find("mm_monkey_amulet_mould")
    val enchanted_bar = find("mm_enchanted_gold_bar")
    val amulet_unstrung = find("mm_amulet_of_monkey_speak_without_string")
    val amulet = find("mm_amulet_of_monkey_speak")
    val talisman = find("mm_monkey_talisman")
    val monkey = find("mm_monkey_in_backpack")
    val sigil = find("mm_sigil")
    val monkey_bones = find("mm_normal_monkey_bones")
    val monkey_corpse = find("tbwt_monkey_corpse")
    val small_ninja_bones = find("mm_small_ninja_monkey_bones")
    val medium_ninja_bones = find("mm_medium_ninja_monkey_bones")
    val gorilla_bones = find("mm_normal_gorilla_monkey_bones")
    val bearded_gorilla_bones = find("mm_bearded_gorilla_monkey_bones")
    val small_zombie_bones = find("mm_small_zombie_monkey_bones")
    val large_zombie_bones = find("mm_large_zombie_monkey_bones")
    val ancient_skull = find("mm_ancient_monkey_skull")
    val karamjan_greegree = find("mm_monkey_greegree_for_normal_monkey")
    val small_ninja_greegree = find("mm_monkey_greegree_for_small_ninja_monkey")
    val medium_ninja_greegree = find("mm_monkey_greegree_for_medium_ninja_monkey")
    val gorilla_greegree = find("mm_monkey_greegree_for_normal_gorilla")
    val bearded_gorilla_greegree = find("mm_monkey_greegree_for_bearded_gorilla")
    val small_zombie_greegree = find("mm_monkey_greegree_for_small_zombie_monkey")
    val large_zombie_greegree = find("mm_monkey_greegree_for_large_zombie_monkey")
    val ancient_greegree = find("mm_monkey_greegree_for_ancient_monkey_skull")

    /** Objs Zooknock takes by hand (remains are bound separately). */
    val handIns = listOf(mould, dentures, gold_bar, talisman)
}

internal object MmVarps : VarpReferences() {
    val quest = find("mm_main")

    /** Server varp (65811): see [MonkeyMadnessI]. */
    val progress = find("mm1_progress")
}

internal object MmVarBits : VarBitReferences() {
    val narnode = find("mm_narnode")
    val daero = find("mm_daero")
    val waydar = find("mm_waydar")
    val lumdo = find("mm_lumdo")
    val garkor = find("mm_garkor")
}

internal object MmVarpBuilds : VarpBuilder() {
    init {
        build("mm1_progress")
    }
}
