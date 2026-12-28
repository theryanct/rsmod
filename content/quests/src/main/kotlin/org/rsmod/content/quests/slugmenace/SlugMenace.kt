package org.rsmod.content.quests.slugmenace

import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.takeAll
import org.rsmod.content.quests.recruitmentdrive.TempleKnightArmoury
import org.rsmod.content.quests.seaslug.SeaSlug
import org.rsmod.content.quests.seaslug.SeaSlug.Companion.SEA_SLUG
import org.rsmod.content.quests.wanted.Wanted.Companion.WANTED
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.obj.Obj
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

/**
 * The Slug Menace (OSRS Wiki). The quest var is the cache's `slug2_main` varbit (varp `quest_slug2`
 * bits 0-7, the one cs2 4024's quest list reads; dbrow `quest_slugmenace` end state 14). 1 QP,
 * 3,500 Crafting / Runecraft / Thieving xp. Requires Wanted! and Sea Slug; Runecraft 30 and Slayer
 * 30 to start (the Wiki's start requirements), Crafting 30 to shape the runes and Thieving 30 for
 * the Mayor's desk.
 *
 * Stages are Quest Helper's (TheSlugMenace.java steps 0-12; the cache dbrow's end state 14, 13 is
 * never set), laid on the cache multinpc ranges (Jeb gains Travel from 2, Maledict is possessed from
 * 8, O'Niall's stage-2 form from 9 and gone from 13, Hobb's stage-3 form 12-13): 0, 1 Tiffy gave the
 * mission (Commorb v2), 2 O'Niall briefed, 3 reported back (search the shrine), 4 door scanned
 * (transcription), 5 Jorral translated, 6 Savant told of Mother Mallum, 7 told O'Niall, 8 Maledict
 * possessed (transient), 9 Maledict wants his pages, 10 Savant explained the glue (QH goMakePaste),
 * 11 Bailey made the glue (QH glueTogether: glue the page `slug2_fixed_page`, shape and empower the
 * runes, use all five on the doors `slug2_used_runes` = 31, kill the Slug Prince - the fight is
 * stage 11 with all runes used), 12 Prince dead (QH reportBackToTiffy), 14 complete.
 *
 * Cache sub-varbits: `slug2_npc_track1/2/3` (Holgart / Hobb / Maledict talked to at stage 2, as QH's
 * talkedToHobb = TRACK2, talkedToMaledict = TRACK3; the
 * cache's Fishing Platform Holgart/Jeb multinpc keys on track1), `slug2_npc_alltrack` (all three),
 * `slug2_savant_scan` (Savant wants a scan of Hobb), `slug2_scan_mayor` (scanned), `slug2_doorbit`
 * (the shrine's false wall pushed open; the multiloc), `slug2_doorscan`, `slug2_savant_gotinfo`
 * (glue), `slug2_tornpages` (O'Niall gave the fragments), `slug2_fixed_page`, `slug2_used_*_rune`
 * (+ `slug2_used_runes`, bits 19-23 over the five, 31 = all), `slug2_queen_door` (1 = the Mother
 * Mallum scene played), `slug2_haveslug` (the dead sea slug picked up at 3-4 and Savant's call; QH's
 * pickedUpSlug).
 *
 * The cave behind the shrine's false wall (2701,9688) is the cache's template copy at 2320,5104
 * (Passage 2322,5104, shortcut 2331,5096, Imposing Doors 2348,5093).
 *
 * Simplifications (Authored, not Wiki):
 * - No cutscenes: Maledict's possession plays Hobb's one line first; the Prince is spawned in front
 *   of the Imposing Doors (cache combat stats; not melee-only, no prayer drain); the Mother Mallum
 *   scene plays on the next Contact (or Open on the doors) after the kill, then you land in
 *   Falador Park.
 * - Savant's "scan the Mayor" call is an Authored line right after Hobb's first talk; the door
 *   scan is offered when you try the doors. Her dead sea slug call plays on Contact while you
 *   carry it. Jorral doesn't check for the slug.
 * - The torn-page puzzle (interface 460) is skipped: sea slug glue on a fragment (all three held,
 *   with the Commorb) makes Page 3 at once.
 * - Shaping and empowering chances are ours: Crafting / Runecraft level + 40 percent (max 95).
 *   The Wiki has no water rune line, so that box is Authored. The desk drawer opens on a Thieving
 *   roll.
 * - Lost items: Tiffy replaces a lost Commorb v2 (and a destroyed Commorb before the start), the
 *   desk and Ezekial hand Pages 1 and 2 out again until the doors open, and a possessed O'Niall
 *   hands back a lost glued Page 3 (Authored line). Ezekial's "fishing supplies" option doesn't
 *   open his shop (use Shop).
 * - The Fishing Platform trip back is Sea Slug's Holgart (Jeb doesn't ride back). No cave lobsters.
 * - Tiffy's "Can I buy some armour?" opens the Initiate armoury here; after the quest his menu
 *   (TempleKnightArmoury) sells Proselyte. His Gaze/respawn options here do nothing.
 */
class SlugMenace
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
    private val spawns: TempSpawns,
    private val shops: Shops,
    private val princeFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(SlugMenace::class.java, "slug_menace") }

    /** Voices heard without their npc: Savant through the Commorb, Mother Mallum. */
    private val voices: Map<String, NpcType> by lazy {
        mapOf("Savant" to npcTypes[SlugNpcs.savant], "Mother Mallum" to npcTypes[SlugNpcs.queen])
    }

    /** At the Imposing Doors Hobb speaks too. */
    private val doorVoices: Map<String, NpcType> by lazy {
        voices + ("Mayor Hobb" to npcTypes[SlugNpcs.hobb_stage3])
    }

    private val cutsceneVoices: Map<String, NpcType> by lazy {
        voices + ("Mayor Hobb" to npcTypes[SlugNpcs.hobb_cutscene])
    }

    override fun ScriptContext.startup() {
        // He fights from spec slug_prince (hurt by melee only) and still goes when his FIGHT_TICKS are up.
        princeFight.start(this, "slug_prince", leaves = true)
        with(QuestTalk) {
            register(npcTypes, SlugNpcs.tiffy, SLUG_MENACE, wants = { wantsTiffy() }) { talkTiffy(it) }
            register(npcTypes, SlugNpcs.jorral, SLUG_MENACE, wants = { stage == DOOR_SCANNED }) { talkJorral(it) }
            for (holgart in SlugNpcs.holgart_land) {
                register(npcTypes, holgart, SLUG_MENACE, wants = { stage in MET_ONIALL until COMPLETE }) {
                    talkHolgart(it)
                }
            }
            register(npcTypes, SlugNpcs.bailey, SLUG_MENACE, wants = { wantsBailey() }) { talkBailey(it) }
            register(npcTypes, SlugNpcs.lovecraft, SLUG_MENACE, wants = { wantsLovecraft() }) { talkLovecraft(it) }
            default(npcTypes, SlugNpcs.lovecraft) { section(it, "Talking to Ezekial Lovecraft", speakers = emptyMap()) }
            for (oniall in SlugNpcs.oniall) default(npcTypes, oniall) { talkOniall(it) }
            for (hobb in SlugNpcs.hobb) default(npcTypes, hobb) { talkHobb(it) }
            for (maledict in SlugNpcs.maledict) default(npcTypes, maledict) { talkMaledict(it) }
            default(npcTypes, SlugNpcs.jeb_stage1) { section(it, "Talking to Jeb") }
            default(npcTypes, SlugNpcs.jeb_stage2) { talkJeb(it) }
            for (villager in SlugNpcs.villagers_normal) {
                default(npcTypes, villager) { talkVillager(it, "Talking to a normal Witchaven villager") }
            }
            for (villager in SlugNpcs.villagers_possessed) {
                default(npcTypes, villager) {
                    val title =
                        if (stage >= MALLUM_KNOWN) "Talking to a Witchaven villager after learning about Mother Mallum"
                        else "Talking to a possessed Witchaven villager"
                    talkVillager(it, title)
                }
            }
        }
        if (!isNpcOpBound(npcTypes[SlugNpcs.jeb_stage2], JEB_TRAVEL_OP)) {
            onNpcOpLabel(npcTypes, SlugNpcs.jeb_stage2, "Travel") { travelJeb(it) }
        }

        bindLoc(SlugLocs.desk, "Search") { searchDesk() }
        bindLoc(SlugLocs.wall_closed, "Push") { pushWall(it) }
        bindLoc(SlugLocs.wall_open, "Enter") { enterWall() }
        bindLoc(SlugLocs.passage, "Enter") { telejump(ROOM_RETURN) }
        bindLoc(SlugLocs.shortcut, "Climb-through") { shortcut() }
        bindLoc(SlugLocs.doors, "Open") { openDoors() }

        onHeldOpLabel(objTypes, SlugObjs.orb, "Scan") { scan() }
        onHeldOpLabel(objTypes, SlugObjs.orb, "Contact") { contact() }
        onHeldOpLabel(objTypes, SlugObjs.orb, "Playback") { playback() }

        for (rune in RUNES) {
            onHeldOpLabel(objTypes, rune.page(), "Shape-${rune.label}") { shape(rune) }
            onOpLocU(rune.altar(), rune.blank()) { empower(rune) }
            onOpLocU(SlugLocs.doors, rune.rune()) { useRune(rune) }
        }
        for (fragment in SlugObjs.fragments) {
            onOpHeldU(SlugObjs.swamp_paste, fragment) { pasteOnFragment() }
            onOpHeldU(SlugObjs.glue, fragment) { glueFragments() }
        }
        onOpObj3(SlugObjs.dead_slug) { takeDeadSlug(it.obj) }
        // A relog mid-fight in the chamber (the Prince left with the old session): he is back on login.
        onPlayerLogin { if (inPrinceFight(player)) spawnPrince(player) }
        // QUEST BLOCK 4: every Talk-to hand-in also works as Use-item-on-npc.
        with(HandIns) {
            useOnTalk(SlugNpcs.bailey, SlugObjs.dead_slug)
            useOnTalk(SlugNpcs.jorral, SlugObjs.transcript)
            useOnTalk(SlugNpcs.tiffy, SlugObjs.old_orb)
        }
    }

    /** Binds [type]'s op labelled [label] unless another script already owns it. */
    private fun ScriptContext.bindLoc(
        type: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val op = locTypes[type].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(type, op)) return
        onLocOpLabel(locTypes, type, label, action)
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(SLUG_MENACE)

    private fun ProtectedAccess.setStage(value: Int) {
        player.setQuestState(SLUG_MENACE, value)
    }

    private fun ProtectedAccess.advance(to: Int) {
        if (stage < to) setStage(to)
    }

    private fun ProtectedAccess.hasAnywhere(obj: ObjType): Boolean = carries(obj) || invTotal(bank, obj) > 0

    private fun ProtectedAccess.female(): Boolean = player.appearance.bodyType != constants.bodytype_a

    private fun ProtectedAccess.slugHooks(
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, () -> Unit> = emptyMap(),
        boxes: Map<String, suspend Dialogue.() -> Boolean> = emptyMap(),
    ): SlugHooks = SlugHooks(female(), conditions, options, boxes)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        hooks: SlugHooks = slugHooks(),
        speakers: Map<String, NpcType> = voices,
    ) {
        play(npc, dialogue.section(title), hooks, speakers)
    }

    private suspend fun ProtectedAccess.play(
        npc: Npc?,
        nodes: List<Node>,
        hooks: SlugHooks = slugHooks(),
        speakers: Map<String, NpcType> = voices,
    ) {
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        }
    }

    /** A section's lines before its first menu. */
    private fun preface(title: String): List<Node> =
        dialogue.section(title).takeWhile { it !is Node.Select && it !is Node.Option }

    /** A section's menu (from its first select/option on); its answers end in "above". */
    private fun menu(nodes: List<Node>): List<Node> =
        nodes.dropWhile { it !is Node.Select && it !is Node.Option }

    private val oniallMenu: List<Node> by lazy { menu(dialogue.section("Talking to Col. O'Niall")) }
    private val hobbMenu: List<Node> by lazy { menu(dialogue.branch("Talking to Mayor Hobb (2)", "I'm here to relax.")) }
    private val maledictMenu: List<Node> by lazy { menu(dialogue.section("Talking to Brother Maledict (2)")) }

    /* Sir Tiffy Cashien (Falador Park) */

    private fun ProtectedAccess.wantsTiffy(): Boolean =
        player.isQuestComplete(WANTED) && !player.isQuestComplete(SLUG_MENACE)

    private fun ProtectedAccess.eligible(): Boolean =
        player.isQuestComplete(SEA_SLUG) &&
            statBase(stats.runecrafting) >= REQUIRED_LEVEL &&
            statBase(stats.slayer) >= REQUIRED_LEVEL

    private suspend fun ProtectedAccess.talkTiffy(npc: Npc) {
        // A lost Commorb v2 is replaced; so is Wanted!'s Commorb if it was destroyed before the start
        // (the Wiki's start needs one carried): Tiffy hands over a v2.
        val lostV2 = stage in STARTED until COMPLETE && !hasAnywhere(SlugObjs.orb)
        val noOrb = stage == 0 && eligible() && !hasAnywhere(SlugObjs.orb) && !hasAnywhere(SlugObjs.old_orb)
        if (lostV2 || noOrb) {
            val space = inv.hasFreeSpace()
            val hooks = slugHooks(conditions = mapOf(NO_SPACE to { !space }, SPACE to { space }))
            section(npc, "Talking to Sir Tiffy Cashien after losing the commorb", hooks)
            if (!space) return
            if (!hasAnywhere(SlugObjs.orb)) invAddOrDrop(objRepo, SlugObjs.orb)
            // Wiki: "Continues with standard dialogue." (at 0 that's the quest start).
        }
        // "Can I buy some armour?": the Initiate Temple Knight Armoury (Proselyte comes with the quest).
        var armour = false
        val menu = slugHooks(options = mapOf(BUY_ARMOUR to { armour = true }))
        when {
            stage == 0 && !eligible() -> section(npc, "Talking to Sir Tiffy Cashien without the requirements", menu)
            stage == 0 -> armour = startQuest(npc)
            stage == PRINCE_DEAD -> finish(npc)
            else -> section(npc, "Talking to Sir Tiffy Cashien after starting the quest", menu)
        }
        if (armour) with(TempleKnightArmoury) { open(shops, proselyte = false) }
    }

    private fun ProtectedAccess.hasAnyOrb(): Boolean = carries(SlugObjs.old_orb) || carries(SlugObjs.orb)

    /** True if the player asked to buy armour. */
    private suspend fun ProtectedAccess.startQuest(npc: Npc): Boolean {
        var armour = false
        val hooks =
            slugHooks(
                conditions =
                    mapOf(
                        "If the player does not have the commorb:" to { !hasAnyOrb() },
                        "If the player has the commorb:" to { hasAnyOrb() },
                    ),
                options =
                    mapOf(
                        "Yes." to {
                            // Wiki: the Commorb must be carried to start; Tiffy upgrades it to v2.
                            if (stage == 0 && hasAnyOrb()) {
                                if (carries(SlugObjs.old_orb)) {
                                    invDel(inv, SlugObjs.old_orb, 1)
                                    invAdd(inv, SlugObjs.orb)
                                }
                                setStage(STARTED)
                            }
                        },
                        BUY_ARMOUR to { armour = true },
                    ),
            )
        section(npc, "Talking to Sir Tiffy Cashien to start the quest", hooks)
        return armour
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        // The transcript's first line ("Free up some inventory space first") belongs to no branch:
        // start from the "Slug Menace." answer.
        play(npc, dialogue.branch("Talking to Sir Tiffy Cashien after killing the slug prince", "Slug Menace."))
        if (stage != PRINCE_DEAD) return
        for (stat in listOf(stats.crafting, stats.runecrafting, stats.thieving)) {
            statAdvance(stat, REWARD_XP * xpMods.get(player, stat))
        }
        completeQuest(SLUG_MENACE)
    }

    /* Col. O'Niall (Witchaven pier) */

    private fun ProtectedAccess.investigated(): Boolean =
        vars[SlugVarbits.track_all] == ALL_TRACKED && vars[SlugVarbits.scan_mayor] > 0

    private suspend fun ProtectedAccess.talkOniall(npc: Npc) {
        if (stage in STARTED until PRINCE_DEAD && !hasAnywhere(SlugObjs.orb)) {
            invAddOrDrop(objRepo, SlugObjs.orb)
            play(npc, preface("Talking to Col. O'Niall after losing the commorb") + oniallMenu)
            return
        }
        when {
            stage == 0 -> {
                val word = if (female()) "girl" else "boy"
                // Wiki line (his goodbye in "Talking to Col. O'Niall").
                startDialogue(npc) { chatNpc(neutral, "Stay sharp $word.") }
            }
            stage == STARTED -> {
                setStage(MET_ONIALL)
                section(npc, "Talking to Col. O'Niall")
            }
            stage == MET_ONIALL ->
                when {
                    investigated() -> {
                        setStage(SHRINE)
                        play(npc, preface("Talking to Col. O'Niall after talking to Mayor Hobb") + oniallMenu)
                    }
                    vars[SlugVarbits.track_all] > 0 ->
                        play(npc, preface("Talking to Col. O'Niall before getting all the information") + oniallMenu)
                    else ->
                        play(npc, preface("Talking to Col. O'Niall again before getting any information") + oniallMenu)
                }
            stage == MALLUM_KNOWN -> {
                setStage(TOLD_ONIALL)
                section(npc, "Talking to Col. O'Niall after learning about Mother Mallum")
            }
            stage >= PAGES && missingFragments().isNotEmpty() -> giveFragments(npc)
            beforeFight() && stage == GLUE_MADE && vars[SlugVarbits.fixed_page] == 1 && !hasAnywhere(SlugObjs.page3) -> {
                // Authored (not Wiki): a lost glued page is handed back.
                startDialogue(npc) { chatNpc(neutral, "Careless. Here, take the page. It is already mended.") }
                invAddOrDrop(objRepo, SlugObjs.page3)
            }
            stage >= PAGES ->
                startDialogue(npc) { chatNpc(neutral, "You have what you need. Go.") } // Authored (not Wiki).
            else -> play(npc, preface("Talking to Col. O'Niall again") + oniallMenu)
        }
    }

    private fun ProtectedAccess.missingFragments(): List<ObjType> {
        if (vars[SlugVarbits.fixed_page] == 1 || hasAnywhere(SlugObjs.page3)) return emptyList()
        return SlugObjs.fragments.filter { !hasAnywhere(it) }
    }

    private suspend fun ProtectedAccess.giveFragments(npc: Npc) {
        val missing = missingFragments()
        val room = inv.freeSpace() >= missing.size
        section(npc, "Talking to Col. O'Niall while looking for the final page", slugHooks(mapOf(NO_SPACE to { !room })))
        if (!room) return
        for (fragment in missing) invAdd(inv, fragment)
        vars[SlugVarbits.tornpages] = 1
    }

    /* Mayor Hobb, Brother Maledict, Holgart, Jeb (Witchaven) */

    private suspend fun ProtectedAccess.talkHobb(npc: Npc) {
        when {
            stage < MET_ONIALL -> section(npc, "Talking to Mayor Hobb", speakers = emptyMap())
            stage == MET_ONIALL && vars[SlugVarbits.track2] == 0 -> {
                // Both set up front: walking away mid-talk must not lose Savant's scan request.
                vars[SlugVarbits.track2] = 1
                vars[SlugVarbits.savant_scan] = 1
                section(npc, "Talking to Mayor Hobb (2)", speakers = emptyMap())
                askForScan()
            }
            else -> {
                play(npc, preface("Talking to Mayor Hobb again") + hobbMenu, speakers = emptyMap())
                if (stage == MET_ONIALL) askForScan()
            }
        }
    }

    private suspend fun ProtectedAccess.askForScan() {
        if (vars[SlugVarbits.scan_mayor] != 0) return
        vars[SlugVarbits.savant_scan] = 1
        startDialogue {
            // Authored (not Wiki): the transcript has only the scan's result.
            chatNpcSpecific("Savant", voices.getValue("Savant"), neutral, "${player.displayName}, hang on. Can you scan the Mayor with your CommOrb for me?")
        }
    }

    private suspend fun ProtectedAccess.talkMaledict(npc: Npc) {
        when {
            stage < MET_ONIALL -> section(npc, "Talking to Brother Maledict", speakers = emptyMap())
            stage == MET_ONIALL && vars[SlugVarbits.track3] == 0 -> {
                vars[SlugVarbits.track3] = 1
                section(npc, "Talking to Brother Maledict (2)", speakers = emptyMap())
            }
            stage < TOLD_ONIALL ->
                play(npc, preface("Talking to Brother Maledict again") + maledictMenu, speakers = emptyMap())
            stage < PAGES -> {
                setStage(MALEDICT_TAKEN)
                section(null, "During the cutscene where Maledict is possessed", speakers = cutsceneVoices)
                setStage(PAGES)
                section(npc, "Talking to Maledict after learning about Mother Mallum", speakers = emptyMap())
            }
            else -> section(npc, "Talking to Brother Maledict again (2)", speakers = emptyMap())
        }
    }

    private suspend fun ProtectedAccess.talkHolgart(npc: Npc) {
        if (vars[SlugVarbits.track1] == 0) {
            vars[SlugVarbits.track1] = 1
            section(npc, "Talking to Holgart", speakers = emptyMap())
        } else {
            section(npc, "Talking to Holgart again", speakers = emptyMap())
        }
    }

    private suspend fun ProtectedAccess.talkJeb(npc: Npc) {
        if (vars[SlugVarbits.track1] == 0 || player.isQuestComplete(SLUG_MENACE)) {
            section(npc, "Talking to Jeb")
            return
        }
        var sail = false
        val hooks = slugHooks(boxes = mapOf(ARRIVE_PLATFORM to box { sail = true; false }))
        section(npc, "Talking to Jeb after Holgart says to ask him about a boat", hooks)
        if (sail) telejump(PLATFORM)
    }

    private suspend fun ProtectedAccess.travelJeb(npc: Npc) {
        if (vars[SlugVarbits.track1] == 0 || player.isQuestComplete(SLUG_MENACE)) {
            section(npc, "Talking to Jeb")
            return
        }
        startDialogue { mesbox(ARRIVE_PLATFORM) }
        telejump(PLATFORM)
    }

    /* The Fishing Platform: Bailey (Sea Slug's by default) */

    private fun ProtectedAccess.wantsBailey(): Boolean =
        when (stage) {
            in MET_ONIALL..PAGES -> true
            GLUE_KNOWN -> !hasAnywhere(SlugObjs.glue)
            // A lost glue before the page is glued (QH 11 starts with the glue in hand).
            GLUE_MADE -> !hasAnywhere(SlugObjs.glue) && vars[SlugVarbits.fixed_page] == 0
            else -> false
        }

    private suspend fun ProtectedAccess.talkBailey(npc: Npc) {
        when {
            stage < PAGES -> section(npc, "Talking to Bailey at the Fishing platform", speakers = emptyMap())
            stage == PAGES -> section(npc, "Talking to Bailey before learning about the glue", speakers = emptyMap())
            else -> {
                val slug = carries(SlugObjs.dead_slug)
                val hooks = slugHooks(mapOf("If the player has no sea slug:" to { !slug }))
                section(npc, "Talking to Bailey after learning about the glue", hooks, emptyMap())
                if (slug && carries(SlugObjs.dead_slug) && wantsBailey()) {
                    invDel(inv, SlugObjs.dead_slug, 1)
                    invAddOrDrop(objRepo, SlugObjs.glue)
                    // QH: 11 (useGlueOnFragment) once Bailey's glue is made.
                    advance(GLUE_MADE)
                }
            }
        }
    }

    /* Ezekial Lovecraft (fishing shop) */

    private fun ProtectedAccess.wantsLovecraft(): Boolean =
        beforeFight() && !hasAnywhere(SlugObjs.page2)

    private suspend fun ProtectedAccess.talkLovecraft(npc: Npc) {
        val space = inv.hasFreeSpace()
        val hooks = slugHooks(mapOf(NO_SPACE to { !space }))
        section(npc, "Talking to Ezekial Lovecraft after Brother Maledict asks about the pages", hooks, emptyMap())
        if (space && !hasAnywhere(SlugObjs.page2)) invAddOrDrop(objRepo, SlugObjs.page2)
    }

    /* Jorral (the outpost) */

    private suspend fun ProtectedAccess.talkJorral(npc: Npc) {
        val has = carries(SlugObjs.transcript)
        val hooks = slugHooks(mapOf("If the player is not holding the door transcription:" to { !has }))
        play(npc, dialogue.branch("Talking to Jorral", "Translations"), hooks)
        if (!has || stage != DOOR_SCANNED || !carries(SlugObjs.transcript)) return
        invDel(inv, SlugObjs.transcript, 1)
        setStage(TRANSLATED)
        afterJorral()
    }

    private suspend fun ProtectedAccess.afterJorral() {
        section(null, "After talking to Jorral")
        advance(MALLUM_KNOWN)
    }

    /* Witchaven villagers: the lead-in, then one of the Wiki's answers at random. */

    private suspend fun ProtectedAccess.talkVillager(npc: Npc, title: String) {
        val nodes = dialogue.section(title)
        val lead = nodes.takeWhile { it !is Node.Option }
        val answers = nodes.filterIsInstance<Node.Option>()
        play(npc, lead + rng.pick(answers).children, speakers = emptyMap())
    }

    /* The Mayor's study desk */

    private suspend fun ProtectedAccess.searchDesk() {
        if (!beforeFight() || hasAnywhere(SlugObjs.page1)) {
            section(null, "Opening Hobb's desk again")
            return
        }
        val thieving = statBase(stats.thieving)
        if (thieving < REQUIRED_LEVEL) {
            mes("You need a Thieving level of $REQUIRED_LEVEL to open this drawer.") // Authored (not Wiki).
            return
        }
        if (rng.of(1, 100) > chance(thieving)) {
            mes("You fail to open the locked drawer.") // Authored (not Wiki).
            return
        }
        val space = inv.hasFreeSpace()
        section(null, "Opening Hobb's desk", slugHooks(mapOf(NO_SPACE to { !space })))
        if (space) invAdd(inv, SlugObjs.page1)
    }

    /* The shrine (Witchaven Dungeon) */

    private suspend fun ProtectedAccess.pushWall(wall: BoundLocInfo) {
        // The template copy's wall (2320,5104) faces a void room: it just leads into the cave.
        if (wall.coords.x < SHRINE_X) {
            telejump(CAVE_ARRIVE)
            return
        }
        if (stage < SHRINE) {
            section(null, "Attempting to push the wall before talking about the shrine")
            return
        }
        vars[SlugVarbits.doorbit] = 1
        val orb = carries(SlugObjs.orb)
        section(null, "Pushing the wall", slugHooks(mapOf("If the player doesn't have the Commorb v2:" to { !orb })))
    }

    private suspend fun ProtectedAccess.enterWall() {
        if (stage in SHRINE until COMPLETE && !carries(SlugObjs.orb)) {
            section(null, "Attempting to enter the open wall without the commorb")
            return
        }
        telejump(CAVE_ARRIVE)
    }

    private suspend fun ProtectedAccess.shortcut() {
        if (rng.of(1, SHORTCUT_FAIL_ONE_IN) == 1) {
            section(null, "Failing the agility shortcut")
            return
        }
        telejump(if (player.coords.x <= SHORTCUT_X) SHORTCUT_EAST else SHORTCUT_WEST)
    }

    /* The Imposing Doors */

    private fun ProtectedAccess.nearDoors(): Boolean {
        val c = player.coords
        return c.level == DOORS.level && c.chebyshevDistance(DOORS) <= SCAN_RANGE
    }

    private suspend fun ProtectedAccess.openDoors() {
        if (!carries(SlugObjs.orb) && stage in SHRINE until COMPLETE) {
            val title = if (stage == SHRINE) "Approaching door without commorb" else "Opening the door without the commorb"
            section(null, title)
            return
        }
        when {
            inFight() -> {
                section(null, "Reentering the fight", speakers = doorVoices)
                spawnPrince()
            }
            stage == PRINCE_DEAD && vars[SlugVarbits.queen_door] == 0 -> mallumScene()
            else -> {
                burn()
                if (stage == SHRINE && vars[SlugVarbits.doorscan] == 0) {
                    section(null, "Scanning the commorb near the door")
                }
            }
        }
    }

    private suspend fun ProtectedAccess.burn() {
        section(null, "Attempting to open the door")
        val hp = stat(stats.hitpoints)
        if (hp > 1) queueHit(1, HitType.Typeless, DOOR_DAMAGE.coerceAtMost(hp - 1))
    }

    private suspend fun ProtectedAccess.useRune(rune: RuneKind) {
        if (!carries(SlugObjs.orb)) {
            section(null, "Opening the door without the commorb")
            return
        }
        if (inFight()) {
            section(null, "Reentering the fight", speakers = doorVoices)
            spawnPrince()
            return
        }
        if (stage != GLUE_MADE || vars[SlugVarbits.fixed_page] != 1 || vars[rune.used()] == 1) {
            burn()
            return
        }
        invDel(inv, rune.rune(), 1)
        vars[rune.used()] = 1
        if (vars[SlugVarbits.used_runes] != ALL_RUNES) {
            mes("The rune sinks into the door's glyphs.") // Authored (not Wiki).
            return
        }
        // QH: the fight stays at 11 (glueTogether's killSlugPrince on usedAllRunes).
        section(null, "Opening the door with the runes and commorb", speakers = doorVoices)
        spawnPrince()
    }

    /**
     * The Prince is a personal temp spawn (QUEST BLOCK 2): one per player, credited to its owner,
     * despawned on logout. A relog inside his chamber mid-fight brings him straight back (login),
     * as Recruitment Drive's Sir Leye; one who left re-enters through the doors (Open or a rune).
     */
    private fun ProtectedAccess.spawnPrince() {
        spawnPrince(player)
    }

    private fun spawnPrince(player: Player) {
        spawns.spawn(player, PRINCE_KEY, SlugNpcs.prince, PRINCE_SPAWN, FIGHT_TICKS, attack = true, onKilled = ::princeKilled)
    }

    private fun inFight(player: Player): Boolean =
        player.questState(SLUG_MENACE) == GLUE_MADE && player.vars[SlugVarbits.used_runes] == ALL_RUNES

    private fun ProtectedAccess.inFight(): Boolean = inFight(player)

    /** Pages 1-3 are still needed (re-issued if lost): from Maledict's ask until all runes are used. */
    private fun ProtectedAccess.beforeFight(): Boolean =
        stage in PAGES..GLUE_MADE && vars[SlugVarbits.used_runes] != ALL_RUNES

    private fun inPrinceFight(player: Player): Boolean =
        inFight(player) &&
            player.coords.level == PRINCE_SPAWN.level &&
            player.coords.chebyshevDistance(PRINCE_SPAWN) <= PRINCE_ROOM_RADIUS

    private fun princeKilled(player: Player) {
        if (!inFight(player)) return
        player.setQuestState(SLUG_MENACE, PRINCE_DEAD)
        player.mes("The Slug Prince is dead. Savant is calling you on your CommOrb.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.mallumScene() {
        vars[SlugVarbits.queen_door] = 1
        section(null, "After killing the slug prince", speakers = doorVoices)
        // Wiki: Savant's emergency teleport lands you in Falador Park.
        telejump(PARK)
    }

    /* The dead sea slug by the Imposing Doors */

    private suspend fun ProtectedAccess.takeDeadSlug(obj: Obj) {
        if (inv.isFull()) {
            mes(Constants.dm_take_invspace) // The default Take's messages (ObjTakePlugin).
            return
        }
        if (!objRepo.del(obj)) {
            mes(Constants.dm_take_taken)
            return
        }
        invAdd(inv, SlugObjs.dead_slug)
        if (stage !in SHRINE..DOOR_SCANNED || vars[SlugVarbits.haveslug] == 1) return
        // QH stage 4's pickedUpSlug; Savant's call ("I've detected a sea slug on you") needs the orb.
        vars[SlugVarbits.haveslug] = 1
        if (carries(SlugObjs.orb)) section(null, "Picking up the dead sea slug")
    }

    /* Commorb v2 */

    private suspend fun ProtectedAccess.contact() {
        when (stage) {
            MET_ONIALL -> section(null, "Contacting Savant after talking to Col. O'Niall")
            SHRINE -> section(null, "Contacting commorb before scanning the shrine")
            DOOR_SCANNED -> section(null, "Contacting the commorb after scanning the doors")
            TRANSLATED -> afterJorral()
            in MALLUM_KNOWN..GLUE_MADE -> section(null, "Contacting the commorb after learning about Mother Mallum")
            PRINCE_DEAD ->
                if (vars[SlugVarbits.queen_door] == 0) {
                    mallumScene()
                } else {
                    section(null, "Contacting the commorb after learning about Mother Mallum")
                }
            else -> section(null, "Contact with commorb v2")
        }
    }

    private suspend fun ProtectedAccess.scan() {
        val needsTranscript = stage == SHRINE || (stage == DOOR_SCANNED && !hasAnywhere(SlugObjs.transcript))
        when {
            stage == MET_ONIALL && vars[SlugVarbits.savant_scan] == 1 && vars[SlugVarbits.scan_mayor] == 0 -> {
                val c = player.coords
                if (c.level == HOBB.level && c.chebyshevDistance(HOBB) <= SCAN_RANGE) {
                    vars[SlugVarbits.scan_mayor] = 1
                    section(null, "Scanning Mayor Hobb")
                } else {
                    section(null, "Scanning when out of range")
                }
            }
            needsTranscript && !nearDoors() -> section(null, "Scanning the commorb in the wrong place")
            needsTranscript -> {
                val space = inv.hasFreeSpace()
                section(null, "Scanning commorb near the door", slugHooks(mapOf(NO_SPACE to { !space })))
                if (!space) return
                invAdd(inv, SlugObjs.transcript)
                vars[SlugVarbits.doorscan] = 1
                advance(DOOR_SCANNED)
            }
            else -> section(null, "Scanning when out of range")
        }
    }

    private suspend fun ProtectedAccess.playback() {
        if (stage == DOOR_SCANNED && !hasAnywhere(SlugObjs.transcript)) {
            val space = inv.hasFreeSpace()
            val hooks =
                slugHooks(
                    conditions = mapOf(NO_SPACE to { !space }),
                    options =
                        mapOf(
                            "Receive Glyph Transcription" to {
                                if (space && !hasAnywhere(SlugObjs.transcript)) invAdd(inv, SlugObjs.transcript)
                            },
                        ),
                )
            section(null, "Contacting commorb after losing door transcription", hooks)
            return
        }
        val possessed = stage >= PAGES
        val hooks =
            slugHooks(
                mapOf(
                    "Before Col. O'Niall is possessed" to { !possessed },
                    "After Col. O'Niall is possessed" to { possessed },
                ),
            )
        section(null, "Playback with commorb v2", hooks)
    }

    /* The pages */

    private suspend fun ProtectedAccess.pasteOnFragment() {
        if (!carries(SlugObjs.orb)) {
            // Authored (not Wiki): the Wiki's "without the Commorb" section is empty.
            mes("You'd better have your CommOrb with you before you try that.")
            return
        }
        section(null, "Using swamp paste on the pages")
        vars[SlugVarbits.savant_gotinfo] = 1
        if (stage == PAGES) setStage(GLUE_KNOWN)
    }

    private suspend fun ProtectedAccess.glueFragments() {
        if (!carries(SlugObjs.orb)) {
            mes("You'd better have your CommOrb with you before you try that.") // Authored (not Wiki).
            return
        }
        if (SlugObjs.fragments.any { !carries(it) }) {
            mes("You need all three fragments to glue the page back together.") // Authored (not Wiki).
            return
        }
        takeAll(SlugObjs.glue to 1, *SlugObjs.fragments.map { it to 1 }.toTypedArray())
        invAdd(inv, SlugObjs.page3)
        vars[SlugVarbits.fixed_page] = 1
        advance(GLUE_MADE)
        // Authored (not Wiki): the puzzle interface is skipped.
        startDialogue { mesbox("You carefully glue the three fragments together into a single page.") }
    }

    /* Crafting the runes */

    private fun chance(level: Int): Int = (level + CHANCE_BASE).coerceAtMost(CHANCE_MAX)

    private fun ProtectedAccess.essence(): ObjType? =
        when {
            carries(SlugObjs.essence) -> SlugObjs.essence
            carries(SlugObjs.pure_essence) -> SlugObjs.pure_essence
            else -> null
        }

    private suspend fun ProtectedAccess.shape(rune: RuneKind) {
        val crafting = statBase(stats.crafting)
        if (crafting < REQUIRED_LEVEL) {
            mes("You need a Crafting level of $REQUIRED_LEVEL to shape the rune.") // Authored (not Wiki).
            return
        }
        val chisel = carries(SlugObjs.chisel)
        val essence = essence()
        val tried = chisel && essence != null
        val shaped = tried && rng.of(1, 100) <= chance(crafting)
        if (essence != null && tried) invDel(inv, essence, 1)
        if (shaped) invAdd(inv, rune.blank())
        val hooks =
            slugHooks(
                mapOf(
                    "If the player has no chisel:" to { !chisel },
                    "If the player has no rune essence:" to { chisel && essence == null },
                    "If the shaping is not successful:" to { tried && !shaped },
                    "If the shaping is successful:" to { shaped },
                ),
            )
        section(null, "Shaping a rune", hooks)
    }

    private suspend fun ProtectedAccess.empower(rune: RuneKind) {
        invDel(inv, rune.blank(), 1)
        if (rng.of(1, 100) > chance(statBase(stats.runecrafting))) {
            section(null, "Failing to enchant a rune")
            return
        }
        invAdd(inv, rune.rune())
        val title = rune.enchantSection
        if (title != null) {
            section(null, title)
        } else {
            // Authored (not Wiki): the Wiki lists no water rune line.
            startDialogue { mesbox("You manage to empower the required water rune.") }
        }
    }

    /** One of the five door runes: its page op, blank, empowered rune, altar and used varbit. */
    private class RuneKind(
        val label: String,
        val page: () -> ObjType,
        val blank: () -> ObjType,
        val rune: () -> ObjType,
        val altar: () -> LocType,
        val used: () -> VarBitType,
        val enchantSection: String?,
    )

    companion object {
        const val BUY_ARMOUR = "Can I buy some armour?"
        const val STARTED = 1
        const val MET_ONIALL = 2
        const val SHRINE = 3
        const val DOOR_SCANNED = 4
        const val TRANSLATED = 5
        const val MALLUM_KNOWN = 6
        const val TOLD_ONIALL = 7
        const val MALEDICT_TAKEN = 8
        const val PAGES = 9
        const val GLUE_KNOWN = 10
        /** QH 11: the glue in hand through the Slug Prince's death (see [SlugMenace]'s stage notes). */
        const val GLUE_MADE = 11
        const val PRINCE_DEAD = 12
        const val COMPLETE = 14

        private const val REQUIRED_LEVEL = 30
        private const val REWARD_XP = 3500.0
        private const val ALL_TRACKED = 7
        private const val ALL_RUNES = 31
        private const val DOOR_DAMAGE = 5
        private const val SCAN_RANGE = 8
        private const val FIGHT_TICKS = 500
        private const val PRINCE_KEY = "slug_prince"
        private const val CHANCE_BASE = 40
        private const val CHANCE_MAX = 95
        private const val SHORTCUT_FAIL_ONE_IN = 10
        private const val JEB_TRAVEL_OP = 3

        private const val NO_SPACE = "If the player has no inventory space:"
        private const val SPACE = "If the player has inventory space:"
        private const val ARRIVE_PLATFORM = "You arrive at the fishing platform."

        /** Mayor Hobb's spawn (world-spawns 0_42_51_23_28). */
        private val HOBB = CoordGrid(2711, 3292, 0)

        /** The shrine's false wall is at 2701,9688; anything west of here is the cave copy. */
        private const val SHRINE_X = 2600
        private val ROOM_RETURN = CoordGrid(2700, 9688, 0)
        private val CAVE_ARRIVE = CoordGrid(2323, 5104, 0)
        private const val SHORTCUT_X = 2331
        private val SHORTCUT_WEST = CoordGrid(2330, 5096, 0)
        private val SHORTCUT_EAST = CoordGrid(2333, 5096, 0)
        private val DOORS = CoordGrid(2348, 5093, 0)
        private val PRINCE_SPAWN = CoordGrid(2349, 5097, 0)
        /** The Prince's chamber around [PRINCE_SPAWN] (a relog here brings him back). */
        private const val PRINCE_ROOM_RADIUS = 12

        private val PLATFORM = SeaSlug.PLATFORM

        /** Beside Sir Tiffy's bench in Falador Park (Recruitment Drive's PARK). */
        private val PARK = CoordGrid(2997, 3375, 0)

        private val RUNES =
            listOf(
                RuneKind("Air", { SlugObjs.page1 }, { SlugObjs.blank_air }, { SlugObjs.rune_air }, { SlugLocs.air_altar },
                    { SlugVarbits.used_air }, "Enchanting the air rune"),
                RuneKind("Earth", { SlugObjs.page1 }, { SlugObjs.blank_earth }, { SlugObjs.rune_earth }, { SlugLocs.earth_altar },
                    { SlugVarbits.used_earth }, "Enchanting the earth rune"),
                RuneKind("Fire", { SlugObjs.page2 }, { SlugObjs.blank_fire }, { SlugObjs.rune_fire }, { SlugLocs.fire_altar },
                    { SlugVarbits.used_fire }, "Enchanting the fire rune"),
                RuneKind("Water", { SlugObjs.page2 }, { SlugObjs.blank_water }, { SlugObjs.rune_water }, { SlugLocs.water_altar },
                    { SlugVarbits.used_water }, null),
                RuneKind("Mind", { SlugObjs.page3 }, { SlugObjs.blank_mind }, { SlugObjs.rune_mind }, { SlugLocs.mind_altar },
                    { SlugVarbits.used_mind }, "Enchanting the mind rune"),
            )

        val SLUG_MENACE =
            QuestDef(
                name = "The Slug Menace",
                varbit = { SlugVarbits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "3,500 Crafting XP",
                        "3,500 Runecraft XP",
                        "3,500 Thieving XP",
                        "Promotion to Proselyte",
                    ),
                scrollObj = { SlugObjs.orb },
                listRow = "quest_slugmenace",
            )
    }
}

/**
 * Transcript hooks: exact-text [conditions], [options] side effects, [boxes] handled in the
 * dialogue, and the Wiki's non-standard gendered words ("[fellow/mistress]", "[old boy|young
 * mistress]") picked by body type.
 */
internal class SlugHooks(
    private val female: Boolean,
    private val conditions: Map<String, () -> Boolean>,
    private val options: Map<String, () -> Unit>,
    private val boxes: Map<String, suspend Dialogue.() -> Boolean>,
) : QuestDialogueHooks {
    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        options[label]?.invoke()
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke(this) ?: false

    override fun rewrite(text: String): String {
        var out = text
        for ((key, pair) in SLASHED) out = out.replace(key, if (female) pair.second else pair.first)
        return PIPED.replace(out) { if (female) it.groupValues[2] else it.groupValues[1] }
    }

    private companion object {
        val SLASHED =
            mapOf(
                "[boy/gal/bean]" to ("boy" to "gal"),
                "[fellow/mistress]" to ("fellow" to "mistress"),
                "[man/gal]" to ("man" to "gal"),
            )
        val PIPED = Regex("""\[([^\[\]|/]+)\|([^\[\]|/]+)]""")
    }
}

/* Pins a box hook's receiver/suspend type before it goes into a map. */
private fun box(action: suspend Dialogue.() -> Boolean): suspend Dialogue.() -> Boolean = action

// Every cache ref The Slug Menace uses (re-check after cache updates).

internal object SlugNpcs : NpcReferences() {
    val tiffy = find("rd_teleporter_guy")
    val savant = find("wanted_savant")
    val jorral = find("makinghistory_jorral")
    val bailey = find("bailey")
    val lovecraft = find("slug2_lovecraft")

    /* The holgartland multinpc's children (Sea Slug owns their default Talk-to). */
    val holgart_land = listOf(find("holgartlandnotravel"), find("holgartlandtravel"))

    /* Children of the slug2_oniall / slug2_hobb / slug2_maledict / slug2_jeb multinpcs. */
    val oniall = listOf(find("slug2_oniall_stage1"), find("slug2_oniall_stage2"))
    val hobb = listOf(find("slug2_hobb_stage2"), find("slug2_hobb_stage3"))
    val hobb_stage3 = find("slug2_hobb_stage3")
    val hobb_cutscene = find("slug2_hobb_cutscene")
    val maledict = listOf(find("slug2_maledict_stage1"), find("slug2_maledict_stage2"))
    val jeb_stage1 = find("slug2_jeb_stage1")
    val jeb_stage2 = find("slug2_jeb_stage2")

    /* Children of the slug2_villager<N>_stage1_multi / _stage2_multi multinpcs (normal, then possessed). */
    val villagers_normal =
        listOf(find("slug2_villager1_stage1"), find("slug2_villager2_stage1"), find("slug2_villager3_stage1"))
    val villagers_possessed =
        listOf(find("slug2_villager1_stage2"), find("slug2_villager2_stage2"), find("slug2_villager3_stage2"))

    val prince = find("slug2_the_slug_prince")
    val queen = find("slug2_the_slug_queen")
}

internal object SlugLocs : LocReferences() {
    val desk = find("slug2_mayors_desk")

    /* Children of the slug2_hidden_entrance multiloc (slug2_doorbit). */
    val wall_closed = find("slug2_dungeon_door_close")
    val wall_open = find("slug2_dungeon_door_open")
    val passage = find("slug2_cave_entrance")
    val shortcut = find("slug2_cave_wall_shortcut")
    val doors = find("slug2_cave_doors_closed")
    val air_altar = find("air_altar")
    val earth_altar = find("earth_altar")
    val fire_altar = find("fire_altar")
    val water_altar = find("water_altar")
    val mind_altar = find("mind_altar")
}

internal object SlugObjs : ObjReferences() {
    /** Commorb v2. */
    val orb = find("slug2_crystal_ball")
    /** Commorb (Wanted!). */
    val old_orb = find("wanted_crystal_ball")
    val transcript = find("slug2_transcript")
    val dead_slug = find("slug2_seaslug_young")
    val glue = find("slug2_slug_paste")
    val swamp_paste = find("swamppaste")
    val page1 = find("slug2_page1")
    val page2 = find("slug2_page2")
    val page3 = find("slug2_page3")
    val fragments = listOf(find("slug2_page4a"), find("slug2_page4b"), find("slug2_page4c"))
    val chisel = find("chisel")
    val essence = find("blankrune")
    val pure_essence = find("blankrune_high")
    val blank_air = find("slug2_rune_air_blank")
    val blank_earth = find("slug2_rune_earth_blank")
    val blank_fire = find("slug2_rune_fire_blank")
    val blank_water = find("slug2_rune_water_blank")
    val blank_mind = find("slug2_rune_mind_blank")
    val rune_air = find("slug2_rune_air")
    val rune_earth = find("slug2_rune_earth")
    val rune_fire = find("slug2_rune_fire")
    val rune_water = find("slug2_rune_water")
    val rune_mind = find("slug2_rune_mind")
}

internal object SlugVarbits : VarBitReferences() {
    /** The quest varbit (varp quest_slug2 bits 0-7; cs2 4024's quest list). */
    val main = find("slug2_main")
    val fixed_page = find("slug2_fixed_page")
    val savant_gotinfo = find("slug2_savant_gotinfo")
    val savant_scan = find("slug2_savant_scan")
    val track1 = find("slug2_npc_track1")
    val track2 = find("slug2_npc_track2")
    val track3 = find("slug2_npc_track3")
    val track_all = find("slug2_npc_alltrack")
    val doorbit = find("slug2_doorbit")
    val tornpages = find("slug2_tornpages")
    val doorscan = find("slug2_doorscan")
    val scan_mayor = find("slug2_scan_mayor")
    val used_earth = find("slug2_used_earth_rune")
    val used_air = find("slug2_used_air_rune")
    val used_fire = find("slug2_used_fire_rune")
    val used_water = find("slug2_used_water_rune")
    val used_mind = find("slug2_used_mind_rune")
    val used_runes = find("slug2_used_runes")
    val haveslug = find("slug2_haveslug")
    val queen_door = find("slug2_queen_door")
}
