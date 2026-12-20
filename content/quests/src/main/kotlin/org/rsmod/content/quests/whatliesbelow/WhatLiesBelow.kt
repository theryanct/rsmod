package org.rsmod.content.quests.whatliesbelow

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.QuestDrops
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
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

/**
 * What Lies Below (OSRS Wiki). The quest var is the cache's `surok_quest` varbit (varp 992 bits
 * 0-7, the quest list's cs2 4024 reads it; end state 150, 1 QP). Requirements: Rune Mysteries and
 * 35 Runecraft (base level) to start.
 * - Rat Burgiss (crossroads south of Varrock) gives an empty folder; the Outlaws west of the
 *   Grand Exchange drop Rat's papers only while you collect them (5 in all: carried + in the
 *   folder). Pages go into the folder (cache varbit `surok_foldercheck` counts them).
 * - Rat sends a letter to Surok Magis (Varrock Palace library), who burns it and hands over a wand
 *   and Sin'keth's diary. Use the wand on the Chaos Altar with 15 chaos runes for the infused wand
 *   (a (chaos altar, wand) use-on bind; the Runecraft module only binds Craft-rune and its
 *   talisman/tiara use-ons on the altar, so this is a separate key, not a second bind).
 * - The safe route: Anna Jones (west of the Earth altar) gives a bronze pickaxe; excavate the statue
 *   of Saradomin (42 Mining, `surok_tunnelcheck` flips the statue to "Open statue"), enter it, and
 *   the Tunnel of Chaos portal leads to the Chaos Altar. The bookcases in the library hold
 *   Dagon'hai history.
 * - Surok takes the infused wand and a bowl and gives you a letter for Rat; Rat reveals the VPSG and
 *   sends you to Zaff, who gives the beacon ring and instructions (`surok_vis` 1: Surok wears his
 *   Dagon'hai robes). Arrest Surok: King Roald (the `surok_king` fighter) attacks; bring him under
 *   5 hitpoints and Operate the beacon ring to summon Zaff, who frees the king and seals Surok.
 * - Report to Rat: 8,000 Runecraft and 2,000 Defence xp, the beacon ring, the Chaos Altar shortcut.
 *
 * Stages: 10 folder, 20 letter for Surok, 25 letter delivered (wand refused), 30 wand, 40 infused,
 * 50 Surok's letter, 60 see Zaff, 70 ring, 75 ring used too soon, 80 fighting the king, 90 Surok
 * defeated, 150 complete.
 *
 * Simplified (Authored, not Wiki): the fight isn't instanced (the king spawns beside you in the
 * library, can't be killed: hits stop at 1 hitpoint); the darkness/cutscene effects are message
 * boxes; the ring works from the inventory (no worn Operate); the Tunnel of Chaos portal arrives
 * next to the Chaos Altar on the temple's ground floor (the maze ladders aren't modelled), and the
 * chaos-side Surok portal returns to the tunnel; Zaff's battlestaff stock isn't locked behind the
 * quest; the letters, diary, history book and Zaff's instructions can't be read; the diary/tome
 * Dagon'hai kudos isn't modelled. The generated dialogue had two option groups nested under their
 * "Select an option" line (Anna Jones); they were dedented so the menus show. Rat's "Shall I get
 * them back for you?" ended in "above" (back to the same menu, so the quick guide's start path
 * never reached the start prompt); its branch now carries the "Start the What Lies Below quest?"
 * prompt copied from "That's awful!". Leaving the Chaos Altar by the temple's own exit portal
 * goes to the Wilderness ruins (Runecraft), so the shortcut is one way: bring a Varrock teleport.
 * Rat, Surok, Anna, the outlaws, Zaff and King Roald were already spawned (no spawns added).
 */
class WhatLiesBelow
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val playerList: PlayerList,
    private val collision: CollisionFlagMap,
    private val shops: Shops,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
    private val drops: QuestDrops,
    private val fight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(WhatLiesBelow::class.java, "what_lies_below") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Rat Burgiss" to npcTypes[WlbNpcs.rat],
            "Surok Magis" to npcTypes[WlbNpcs.surok_robed],
            "Zaff" to npcTypes[WlbNpcs.zaff],
            "Anna Jones" to npcTypes[WlbNpcs.anna],
            "King Roald" to npcTypes[WlbNpcs.roald],
        )
    }

    // The king each player fights (spawned at "Bring it on!") is a QUEST BLOCK 2 TempSpawn (per uid,
    // despawned on logout): after a relog Surok's "Bring it on!" spawns a fresh one, and the ring finds
    // it by uid (skilling sweep: a Player-keyed map orphaned the king).

    /** Kings that already gave the "summon Zaff" hint. */
    private val hinted = HashSet<Npc>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, WlbNpcs.rat, WHAT_LIES_BELOW, wants = { true }) { talkRat(it) }
            register(npcTypes, WlbNpcs.surok, WHAT_LIES_BELOW, wants = { true }) { talkSurok(it) }
            register(npcTypes, WlbNpcs.anna, WHAT_LIES_BELOW, wants = { true }) { talkAnna(it) }
            register(npcTypes, WlbNpcs.roald, WHAT_LIES_BELOW, wants = { wantsRoald() }) { talkRoald(it) }
            register(npcTypes, WlbNpcs.zaff, WHAT_LIES_BELOW, wants = { wantsZaff() }) { talkZaff(it) }
            default(npcTypes, WlbNpcs.zaff) { zaffGreeting(it) }
        }

        // Pages and the folder.
        onOpHeldU(WlbObjs.paper, WlbObjs.folder_empty) { addPage() }
        onOpHeldU(WlbObjs.paper, WlbObjs.folder_used) { addPage() }
        for (obj in listOf(WlbObjs.folder_empty, WlbObjs.folder_used, WlbObjs.folder_full, WlbObjs.paper)) {
            onHeldOpLabel(objTypes, obj, "Read") { readDocument(obj) }
        }
        // QUEST BLOCK 6: an outlaw drops one of the five papers while you still need them.
        drops.register(
            WlbNpcs.outlaws,
            WlbObjs.paper,
            eligible = { it.questState(WHAT_LIES_BELOW) == STARTED && it.pagesFound() < PAGES },
            ticks = DROP_TICKS,
        )

        // Items used on the npcs.
        onOpNpcU(WlbNpcs.rat, WlbObjs.paper) { useOnRat(WlbObjs.paper, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.folder_empty) { useOnRat(WlbObjs.folder_empty, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.folder_used) { useOnRat(WlbObjs.folder_used, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.folder_full) { talkRat(it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.wand_infused) { useOnRat(WlbObjs.wand_infused, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.diary) { useOnRat(WlbObjs.diary, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.instructions) { useOnRat(WlbObjs.instructions, it.npc) }
        onOpNpcU(WlbNpcs.rat, WlbObjs.ring) { useOnRat(WlbObjs.ring, it.npc) }
        onOpNpcU(WlbNpcs.surok, WlbObjs.wand) { useOnSurok(WlbObjs.wand, it.npc) }
        onOpNpcU(WlbNpcs.surok, WlbObjs.diary) { useOnSurok(WlbObjs.diary, it.npc) }
        onOpNpcU(WlbNpcs.surok, WlbObjs.instructions) { useOnSurok(WlbObjs.instructions, it.npc) }
        onOpNpcU(WlbNpcs.surok, WlbObjs.ring) { useOnSurok(WlbObjs.ring, it.npc) }

        // The wand at the Chaos Altar: a (loc, obj) key of its own (Runecraft binds other objs).
        val altarKey = EventBus.composeLongKey(WlbLocs.chaos_altar.id, WlbObjs.wand.id)
        if (!eventBus.isClaimed(LocUEvents.Op::class.java, altarKey)) {
            onOpLocU(WlbLocs.chaos_altar, WlbObjs.wand) { infuseWand() }
        }

        // The statue of Saradomin and the Tunnel of Chaos.
        bindLoc(WlbLocs.statue_dig, "Excavate") { excavate() }
        bindLoc(WlbLocs.statue_open, "Enter") { telejump(collision.nearestWalkable(TUNNEL_START, 2)) }
        bindLoc(WlbLocs.tunnel_steps, "Climb") { telejump(collision.nearestWalkable(STATUE_OUTSIDE, 3)) }
        bindLoc(WlbLocs.tunnel_portal, "Use") { useTunnelPortal() }
        bindLoc(WlbLocs.altar_portal, "Use") { telejump(collision.nearestWalkable(TUNNEL_PORTAL_SIDE, 2)) }
        for (bookcase in WlbLocs.bookcases) bindLoc(bookcase, "Search") { searchBookcase() }

        // The beacon ring and the fight.
        onHeldOpLabel(objTypes, WlbObjs.ring, "Operate") { operateRing() }
        onModifyNpcHit(WlbNpcs.king) {
            if (npc.hitpoints - hit.damage < WEAK_HP && hinted.add(npc)) {
                val uid = hit.sourceUid
                if (hit.isFromPlayer && uid != null) {
                    PlayerUid(uid).resolve(playerList)?.mes("Now would be a good time to summon Zaff!")
                }
            }
        }
        onEvent<NpcAttackHitEvent> { kingBark(this) }
        // Nothing kills him: only Zaff ends the fight.
        fight.start(this, "king_roald", lastBlow = { _, _ -> false })
        // QUEST BLOCK 4: every Talk-to hand-in also works as Use-item-on-npc.
        with(HandIns) {
            useOnTalk(WlbNpcs.rat, WlbObjs.letter_surok)
            useOnTalk(WlbNpcs.surok, WlbObjs.letter_rat)
        }
    }

    /** Binds [loc]'s [label] op unless another script already handles it (boot-safe). */
    private fun ScriptContext.bindLoc(loc: LocType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label) { action() }
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(WHAT_LIES_BELOW)

    private val ProtectedAccess.done: Boolean
        get() = player.isQuestComplete(WHAT_LIES_BELOW)

    private fun ProtectedAccess.setStage(to: Int) {
        player.setQuestState(WHAT_LIES_BELOW, to)
    }

    private fun ProtectedAccess.setVar(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(bank, obj) > 0 || invTotal(worn, obj) > 0

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /** Runs only the nodes under the condition/option/action labelled [text] in [title]. */
    private suspend fun ProtectedAccess.branch(
        npc: Npc?,
        title: String,
        text: String,
        hooks: SimpleQuestHooks = SimpleQuestHooks(),
    ) {
        val nodes = nodesUnder(dialogue.section(title), text) ?: error("\"$title\" has no \"$text\".")
        val runner = QuestDialogueRunner(hooks, speakers)
        if (npc != null) startDialogue(npc) { runner.run(this, nodes) } else startDialogue { runner.run(this, nodes) }
    }

    private fun nodesUnder(nodes: List<Node>, text: String): List<Node>? {
        for (node in nodes) {
            val label =
                when (node) {
                    is Node.Cond -> node.text
                    is Node.Option -> node.label
                    is Node.Action -> node.tag
                    else -> null
                }
            if (label == text) return node.children
            nodesUnder(node.children, text)?.let { return it }
        }
        return null
    }

    /* Rat Burgiss */

    private suspend fun ProtectedAccess.talkRat(npc: Npc) {
        when {
            done -> section(npc, "Talking to Rat Burgiss (3)")
            stage == 0 -> startQuest(npc)
            stage == STARTED -> talkRatFolder(npc)
            stage == LETTER -> talkRatLetter(npc)
            stage < SUROK_LETTER -> section(npc, "Talking to Rat Burgiss after handing the letter to Surok Magis")
            stage == SUROK_LETTER ->
                if (carries(WlbObjs.letter_surok)) giveSuroksLetter(npc)
                else section(npc, "Talking to Rat Burgiss after handing the letter to Surok Magis")
            stage == SEE_ZAFF -> section(npc, "Talking to Rat Burgiss again (3)")
            stage < DEFEATED -> ratOrders(npc, used = null)
            else -> finishQuest(npc)
        }
    }

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        if (!player.isQuestComplete(RUNE_MYSTERIES)) {
            // Authored line (not Wiki): the quest requirement.
            mes("You need to have completed Rune Mysteries to help Rat Burgiss.")
            return
        }
        val skilled = statBase(stats.runecrafting) >= RUNECRAFT_REQUIRED
        val space = !inv.isFull()
        var started = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have 35 Runecraft:" to { !skilled },
                        "If the player has 35 Runecraft:" to { skilled },
                        "If the player has inventory space:" to { space },
                        "If the player does not have inventory space:" to { !space },
                    ),
                options = mapOf("Yes." to { started = true }),
            )
        section(npc, "Before the quest is started", hooks)
        if (!started || !skilled) return
        setStage(STARTED)
        setVar(WlbVarBits.foldercheck, 0)
        if (space) invAddOrDrop(objRepo, WlbObjs.folder_empty)
    }

    private fun ProtectedAccess.hasFolder(): Boolean =
        carries(WlbObjs.folder_empty) || carries(WlbObjs.folder_used) || carries(WlbObjs.folder_full)

    private suspend fun ProtectedAccess.talkRatFolder(npc: Npc) {
        if (carries(WlbObjs.folder_full)) {
            handInFolder(npc)
            return
        }
        val folder = hasFolder()
        if (!folder && inv.isFull()) {
            // Authored line (not Wiki): no room for a replacement folder.
            startDialogue(npc) { chatNpc(neutral, "You haven't got room for a folder. Talk to me when you do.") }
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player did not have inventory space for the folder:" to { !folder },
                        "If the player has the folder and talks to Rat Burgiss again:" to { folder },
                    )
            )
        section(npc, "Talking to Rat Burgiss again", hooks)
        if (!folder && !hasFolder()) {
            // A replacement folder starts empty (the pages in a lost one drop again).
            setVar(WlbVarBits.foldercheck, 0)
            invAddOrDrop(objRepo, WlbObjs.folder_empty)
        }
    }

    private suspend fun ProtectedAccess.handInFolder(npc: Npc) {
        section(npc, "Handing the completed folder over to Rat")
        if (!carries(WlbObjs.folder_full)) return
        invDel(inv, WlbObjs.folder_full)
        invAddOrDrop(objRepo, WlbObjs.letter_rat)
        setStage(LETTER)
    }

    private suspend fun ProtectedAccess.talkRatLetter(npc: Npc) {
        if (carries(WlbObjs.letter_rat)) {
            // Rat's line from handing over the folder (Wiki text, reused as a reminder).
            startDialogue(npc) {
                chatNpc(
                    neutral,
                    "Take it to a wizard named Surok Magis who resides in the Varrock Place Library. I'll " +
                        "see about some sort of reward for your work when I get myself sorted out here.",
                )
            }
            return
        }
        val full = inv.isFull()
        if (full) {
            branch(npc, "Talking to Rat Burgiss again (2)", "If the player does not have inventory space:")
            return
        }
        section(npc, "Talking to Rat Burgiss again (2)", SimpleQuestHooks(conditions = mapOf("If the player loses the letter to Surok:" to { true })))
        if (!carries(WlbObjs.letter_rat)) invAddOrDrop(objRepo, WlbObjs.letter_rat)
    }

    private suspend fun ProtectedAccess.giveSuroksLetter(npc: Npc) {
        var given = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes! I have a letter for you." to { given = true },
                        "Yes, and you have some explaining to do!" to { given = true },
                    )
            )
        section(npc, "Giving the letter to Rat Burgiss", hooks)
        if (given && carries(WlbObjs.letter_surok)) {
            invDel(inv, WlbObjs.letter_surok)
            setStage(SEE_ZAFF)
        }
    }

    /** The honorary member scene; [used] is the obj used on Rat (instructions / ring), if any. */
    private suspend fun ProtectedAccess.ratOrders(npc: Npc, used: ObjType?) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player uses Zaff's instructions on Rat Burgiss:" to { used == WlbObjs.instructions },
                        "If the player uses the ring on Rat Burgiss:" to { used == WlbObjs.ring },
                        "If the player talks to Rat Burgiss without using the instructions or ring:" to { used == null },
                    )
            )
        section(npc, "Talking to Rat Burgiss", hooks)
    }

    private suspend fun ProtectedAccess.finishQuest(npc: Npc) {
        var accepted = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Yes, give me the experience." to { accepted = true }),
                // The Wiki's reward-scroll template; the scroll itself follows.
                boxes = mapOf("Congratulations, you've completed a quest:What Lies Below" to { true }),
            )
        section(npc, "Talking to Rat Burgiss (2)", hooks)
        if (!accepted || done) return
        statAdvance(stats.runecrafting, RUNECRAFT_XP * xpMods.get(player, stats.runecrafting))
        statAdvance(stats.defence, DEFENCE_XP * xpMods.get(player, stats.defence))
        if (!owns(WlbObjs.ring)) invAddOrDrop(objRepo, WlbObjs.ring)
        completeQuest(WHAT_LIES_BELOW)
    }

    private suspend fun ProtectedAccess.useOnRat(obj: ObjType, npc: Npc) {
        when (obj) {
            WlbObjs.paper ->
                branch(npc, "Using the folder and pages on Rat Burgiss", "If the player uses one of Rat's papers on Rat Burgiss:")
            WlbObjs.folder_used ->
                branch(npc, "Using the folder and pages on Rat Burgiss", "If the player uses a used folder on Rat Burgiss:")
            WlbObjs.folder_empty ->
                branch(npc, "Talking to Rat Burgiss again", "If the player uses the empty folder on Rat Burgiss:")
            WlbObjs.wand_infused ->
                branch(npc, "Talking to Rat Burgiss with the infused wand/diary", "If the player uses the infused wand on Rat Burgiss:")
            WlbObjs.diary ->
                branch(npc, "Talking to Rat Burgiss with the infused wand/diary", "If the player uses the diary on Rat Burgiss:")
            else ->
                if (stage in RING..TOO_SOON) ratOrders(npc, used = obj)
                else mes("Nothing interesting happens.") // Authored (not Wiki).
        }
    }

    /* The papers */

    private fun Player.pagesFound(): Int {
        val inFolder = vars[WlbVarBits.foldercheck]
        val full = if (inv.any { it?.id == WlbObjs.folder_full.id }) PAGES else 0
        val loose = inv.sumOf { obj -> obj?.takeIf { o -> o.id == WlbObjs.paper.id }?.count ?: 0 }
        return maxOf(inFolder, full) + loose
    }

    private suspend fun ProtectedAccess.addPage() {
        val pages = player.vars[WlbVarBits.foldercheck]
        if (!carries(WlbObjs.paper) || pages >= PAGES) return
        invDel(inv, WlbObjs.paper)
        val now = pages + 1
        setVar(WlbVarBits.foldercheck, now)
        invDel(inv, if (carries(WlbObjs.folder_empty)) WlbObjs.folder_empty else WlbObjs.folder_used)
        if (now >= PAGES) {
            invAddOrDrop(objRepo, WlbObjs.folder_full)
            branch(null, "Using the pages on the folder", "If the player uses the last paper on the used folder:")
        } else {
            invAddOrDrop(objRepo, WlbObjs.folder_used)
            val left = PAGES - now
            val hooks =
                SimpleQuestHooks(
                    rewrites = { it.replace("[1-4]", "$left").replace("page[s]", if (left == 1) "page" else "pages") }
                )
            branch(null, "Using the pages on the folder", "If the player uses one of the papers on the empty folder:", hooks)
        }
    }

    private suspend fun ProtectedAccess.readDocument(obj: ObjType) {
        val text =
            if (obj == WlbObjs.folder_empty) "If the player reads the empty folder:"
            else "If the player reads one of the pages or reads the used folder:"
        branch(null, "Reading the documents", text)
    }

    /* Surok Magis */

    private suspend fun ProtectedAccess.talkSurok(npc: Npc) {
        val king = spawns.active(player, KING_KEY)
        when {
            done || stage >= DEFEATED -> section(npc, "Talking to Surok")
            stage < LETTER ->
                // Authored (not Wiki): Surok has no time for strangers.
                startDialogue(npc) { chatNpc(neutral, "Be off with you! I'm busy studying here!") }
            stage == LETTER -> deliverLetter(npc)
            stage == LETTER_GIVEN -> offerSecret(npc)
            stage == WAND || stage == INFUSED -> talkSurokWand(npc)
            stage == SUROK_LETTER -> talkSurokLetter(npc)
            stage == SEE_ZAFF -> {
                section(npc, "Confronting Surok Magis")
                telejump(collision.nearestWalkable(PALACE_OUTSIDE, 3))
            }
            stage == FIGHT && king != null && king.isSlotAssigned -> {
                branch(npc, "While fighting King Roald", "If the player attempts to talk to Surok during the fight:")
                king.opPlayer2(player, aiInteractions) // The king keeps fighting (Authored).
            }
            else -> arrestSurok(npc)
        }
    }

    private suspend fun ProtectedAccess.deliverLetter(npc: Npc) {
        val letter = carries(WlbObjs.letter_rat)
        var accepted = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the letter:" to { !letter },
                        "If the player has the letter:" to { letter },
                    ),
                options = mapOf("Go on, then!" to { accepted = true }, "Is it a BIG secret?" to { accepted = true }),
            )
        section(npc, "Talking to Surok Magis", hooks)
        if (!letter || !carries(WlbObjs.letter_rat)) return
        invDel(inv, WlbObjs.letter_rat)
        setStage(LETTER_GIVEN)
        if (accepted) giveWandAndDiary()
    }

    /** After turning Surok down: his offer again, from "However, I could let you in on...". */
    private suspend fun ProtectedAccess.offerSecret(npc: Npc) {
        val nodes = dialogue.section("Talking to Surok Magis")
        val from = nodes.indexOfFirst { it is Node.Select } - 1
        var accepted = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Go on, then!" to { accepted = true }, "Is it a BIG secret?" to { accepted = true })
            )
        val runner = QuestDialogueRunner(hooks, speakers)
        startDialogue(npc) { runner.run(this, nodes.subList(from.coerceAtLeast(0), nodes.size)) }
        if (accepted) giveWandAndDiary()
    }

    private fun ProtectedAccess.giveWandAndDiary() {
        if (!owns(WlbObjs.wand)) invAddOrDrop(objRepo, WlbObjs.wand)
        if (!carries(WlbObjs.diary)) invAddOrDrop(objRepo, WlbObjs.diary)
        setStage(WAND)
    }

    private suspend fun ProtectedAccess.talkSurokWand(npc: Npc) {
        if (carries(WlbObjs.wand_infused)) {
            if (carries(WlbObjs.wand)) {
                branch(npc, "Missing items", "If the player infuses the wand but has a regular wand in their inventory:")
            } else {
                deliverItems(npc)
            }
            return
        }
        if (stage == INFUSED && !owns(WlbObjs.wand_infused)) {
            branch(npc, "Missing items", "If the player loses the imbued wand or uses an empty bowl with the imbued wand in their bank:")
            if (!owns(WlbObjs.wand)) invAddOrDrop(objRepo, WlbObjs.wand)
            setStage(WAND)
            return
        }
        val wandHeld = carries(WlbObjs.wand)
        val wandBanked = !wandHeld && invTotal(bank, WlbObjs.wand) > 0
        val diaryHeld = carries(WlbObjs.diary)
        val space = !inv.isFull()
        var lostWand = false
        var lostDiary = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the wand is still in the player's inventory:" to { wandHeld },
                        "If the wand is in the player's bank:" to { wandBanked },
                        "If the player has no inventory space:" to { !space },
                        "If the player has inventory space:" to { space },
                        "If the diary is still in the player's inventory:" to { diaryHeld },
                        "If the player does not have the diary in their inventory:" to { !diaryHeld },
                    ),
                options =
                    mapOf(
                        "I lost the wand!" to { lostWand = true },
                        "Can I have another one?" to { lostDiary = true },
                    ),
            )
        section(npc, "Talking to Surok Magis again", hooks)
        if (lostWand && !owns(WlbObjs.wand) && !owns(WlbObjs.wand_infused) && !inv.isFull()) {
            invAddOrDrop(objRepo, WlbObjs.wand)
        }
        if (lostDiary && !carries(WlbObjs.diary) && !inv.isFull()) invAddOrDrop(objRepo, WlbObjs.diary)
    }

    private suspend fun ProtectedAccess.deliverItems(npc: Npc) {
        val bowl = carries(WlbObjs.bowl)
        var delivered = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have a bowl in their inventory:" to { !bowl },
                        "If the player has a bowl in their inventory:" to { bowl },
                    ),
                options = mapOf("I have the things you wanted!" to { delivered = bowl }),
            )
        section(npc, "Delivering the items", hooks)
        if (!delivered || !carries(WlbObjs.bowl) || !carries(WlbObjs.wand_infused)) return
        invDel(inv, WlbObjs.bowl)
        invDel(inv, WlbObjs.wand_infused)
        invAddOrDrop(objRepo, WlbObjs.letter_surok)
        setStage(SUROK_LETTER)
    }

    private suspend fun ProtectedAccess.talkSurokLetter(npc: Npc) {
        if (carries(WlbObjs.letter_surok)) {
            // Surok's line from handing over the letter (Wiki text, reused as a reminder).
            startDialogue(npc) { chatNpc(neutral, "Yes, yes, yes. Now off you go!") }
            return
        }
        val space = !inv.isFull()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player destroys the letter without reading it:" to { true },
                        "If the player has inventory space:" to { space },
                        "If the player has no inventory space:" to { !space },
                    )
            )
        section(npc, "Talking to Surok Magis again (2)", hooks)
        if (space && !carries(WlbObjs.letter_surok)) invAddOrDrop(objRepo, WlbObjs.letter_surok)
    }

    private suspend fun ProtectedAccess.useOnSurok(obj: ObjType, npc: Npc) {
        when (obj) {
            WlbObjs.wand -> branch(npc, "Using the wand or diary on Surok Magis", "If the player uses the wand on Surok:")
            WlbObjs.diary -> branch(npc, "Using the wand or diary on Surok Magis", "If the player uses the diary on Surok:")
            WlbObjs.instructions ->
                branch(npc, "Interacting with Zaff's instructions", "If the player uses Zaff's instructions on Surok:")
            else -> branch(npc, "Operating the ring", "If the player attempts to use the ring on Surok:")
        }
    }

    /* The arrest and the fight */

    private suspend fun ProtectedAccess.arrestSurok(npc: Npc) {
        var fight = false
        val hooks = SimpleQuestHooks(options = mapOf("Bring it on!" to { fight = true }))
        section(npc, "Confronting Surok Magis (2)", hooks)
        if (!fight) return
        setStage(FIGHT)
        spawns.despawn(player, KING_KEY)
        spawns.spawn(player, KING_KEY, WlbNpcs.king, collision.nearestWalkable(KING_SPOT, 3), KING_TICKS, attack = true)
    }

    private fun kingBark(event: NpcAttackHitEvent) {
        if (event.npc.type.id != WlbNpcs.king.id || rng.of(BARK_CHANCE) != 0) return
        val barks = ArrayList(BARKS)
        if (event.target.isQuestComplete(SHIELD_OF_ARRAV)) barks += ARRAV_BARKS
        event.npc.say(rng.pick(barks))
    }

    private fun ProtectedAccess.dismissKing() {
        val king = spawns.active(player, KING_KEY) ?: return
        hinted.remove(king)
        spawns.despawn(player, KING_KEY)
    }

    private suspend fun ProtectedAccess.operateRing() {
        val king = spawns.active(player, KING_KEY)
        when {
            done || stage >= DEFEATED ->
                branch(null, "After Surok has been defeated", "If the player attempts to use the operate function on the ring on Surok, away from Varrock, or anyone else from the quest:")
            stage == FIGHT && king != null && king.isSlotAssigned -> summonZaff(king)
            stage < RING -> mes("Nothing interesting happens.") // Authored (not Wiki).
            else -> testRing()
        }
    }

    private suspend fun ProtectedAccess.testRing() {
        val here = player.coords
        val text =
            when {
                here.z >= UNDERGROUND_Z || here.chebyshevDistance(VARROCK) > RING_RANGE ->
                    "If the player is 100 blocks away from Varrock or is underground:"
                here.chebyshevDistance(ZAFF_SHOP) <= ZAFF_NEAR ->
                    "If the player operates the ring whilst 9 tiles or less of Zaff's shop:"
                else -> "If the player operates the ring whilst 10 tiles or more away from Zaff's shop:"
            }
        branch(null, "Operating the ring", text)
    }

    /** The king goes first: every attack of his closes an open dialogue, and the stage would never be reached. */
    private suspend fun ProtectedAccess.summonZaff(king: Npc) {
        val strong = king.hitpoints >= WEAK_HP
        dismissKing()
        setStage(if (strong) TOO_SOON else DEFEATED)
        if (strong) {
            branch(null, "While fighting King Roald", "If the player activates the ring while King Roald is at or above 5 hitpoints:")
            telejump(collision.nearestWalkable(ZAFF_SHOP_INSIDE, 3))
            return
        }
        branch(null, "While fighting King Roald", "If the player activates the ring when King Roald is below 5 hitpoints:")
    }

    /* Zaff and King Roald */

    private fun ProtectedAccess.wantsZaff(): Boolean = !done && stage in SEE_ZAFF..DEFEATED

    private suspend fun ProtectedAccess.talkZaff(npc: Npc) {
        when (stage) {
            SEE_ZAFF -> zaffPlan(npc)
            DEFEATED -> zaffSection(npc, "Talking to Zaff (2)")
            TOO_SOON -> {
                var asked = false
                zaffSection(
                    npc,
                    "Talking to Zaff if the player operates the ring too soon",
                    options = mapOf("Why did you teleport us?" to { asked = true }),
                )
                if (asked) setStage(RING)
            }
            else -> zaffAgain(npc)
        }
    }

    /** Runs a Zaff section; its "Yes, please!" opens his shop afterwards. */
    private suspend fun ProtectedAccess.zaffSection(
        npc: Npc,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
    ) {
        var shop = false
        val shopOption: suspend () -> Unit = { shop = true }
        val hooks = SimpleQuestHooks(conditions = conditions, options = options + ("Yes, please!" to shopOption))
        section(npc, title, hooks)
        if (shop) openZaffShop()
    }

    private suspend fun ProtectedAccess.zaffPlan(npc: Npc) {
        val space = inv.freeSpace() >= 2
        var told = false
        zaffSection(
            npc,
            "Talking to Zaff",
            conditions =
                mapOf(
                    "If the player does not have two free inventory spaces:" to { !space },
                    "If the player has at least two inventory spaces free:" to { space },
                ),
            options = mapOf("Rat Burgiss sent me!" to { told = true }),
        )
        if (!told || inv.freeSpace() < 2) return
        if (!owns(WlbObjs.ring)) invAddOrDrop(objRepo, WlbObjs.ring)
        if (!carries(WlbObjs.instructions)) invAddOrDrop(objRepo, WlbObjs.instructions)
        setVar(WlbVarBits.surok_vis, 1)
        setStage(RING)
    }

    private suspend fun ProtectedAccess.zaffAgain(npc: Npc) {
        val ring = carries(WlbObjs.ring) || invTotal(worn, WlbObjs.ring) > 0
        val notes = carries(WlbObjs.instructions)
        val free = inv.freeSpace()
        var wantRing = false
        var wantNotes = false
        zaffSection(
            npc,
            "Talking to Zaff again",
            conditions =
                mapOf(
                    "If the player already has a ring in their inventory:" to { ring },
                    "If the player destroyed their ring:" to { !ring },
                    "If the player has no inventory space:" to { free == 0 },
                    "If the player has inventory space:" to { free > 0 },
                    "If the player already has the instructions in their inventory:" to { notes },
                    "If the player destroyed the instructions and has no inventory space:" to { !notes && free == 0 },
                    "If the player destroyed the instructions and has one free inventory space:" to { !notes && free > 0 },
                ),
            options =
                mapOf(
                    "Can I have another ring?" to { wantRing = true },
                    "Can I have the instructions again?" to { wantNotes = true },
                ),
        )
        if (wantRing && !ring && !inv.isFull()) invAddOrDrop(objRepo, WlbObjs.ring)
        if (wantNotes && !notes && !inv.isFull()) invAddOrDrop(objRepo, WlbObjs.instructions)
    }

    /** Zaff outside the quest: his greeting (Wiki line) and shop. */
    private suspend fun ProtectedAccess.zaffGreeting(npc: Npc) {
        var shop = false
        startDialogue(npc) {
            chatNpc(neutral, "Would you like to buy or sell some staffs? Or is there something else you need?")
            shop = choice2("Yes, please!", true, "No, thank you.", false)
            chatPlayer(neutral, if (shop) "Yes, please!" else "No, thank you.")
        }
        if (shop) openZaffShop()
    }

    private fun ProtectedAccess.openZaffShop() {
        shops.open(player, ZAFF_SHOP_TITLE, WlbInvs.staffshop, ZAFF_BUY, ZAFF_SELL, ZAFF_CHANGE)
    }

    private fun ProtectedAccess.wantsRoald(): Boolean = stage == SUROK_LETTER && carries(WlbObjs.letter_surok)

    private suspend fun ProtectedAccess.talkRoald(npc: Npc) {
        section(npc, "Talking to King Roald with Surok's letter in their inventory")
    }

    /* Anna Jones, the statue and the tunnel */

    private fun ProtectedAccess.hasPickaxe(): Boolean =
        carries(WlbObjs.bronze_pickaxe) || invTotal(worn, WlbObjs.bronze_pickaxe) > 0

    private fun ProtectedAccess.knowsTunnel(): Boolean = done || stage >= WAND

    private suspend fun ProtectedAccess.talkAnna(npc: Npc) {
        when {
            player.vars[WlbVarBits.tunnelcheck] == 1 ->
                branch(npc, "Excavating the statue after talking to Anna Jones", "If the player talks to Anna Jones before entering the tunnel:")
            !knowsTunnel() ->
                // Authored (not Wiki): she isn't expecting you yet.
                startDialogue(npc) { chatNpc(neutral, "Hello there. I'm rather busy with my research, I'm afraid.") }
            else -> {
                val pickaxe = hasPickaxe()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not have a bronze pickaxe:" to { !pickaxe },
                                "If the player has a bronze pickaxe in their inventory:" to { pickaxe },
                            )
                    )
                section(npc, "Talking to Anna Jones before digging the statue of Saradomin", hooks)
                if (!pickaxe && !hasPickaxe()) invAddOrDrop(objRepo, WlbObjs.bronze_pickaxe)
            }
        }
    }

    private suspend fun ProtectedAccess.excavate() {
        if (!knowsTunnel()) {
            mes("You can't see any way to dig into the statue.") // Authored (not Wiki).
            return
        }
        if (!hasPickaxe()) {
            section(null, "Attempting to dig the statue of Saradomin before talking to Anna Jones")
            return
        }
        val skilled = statBase(stats.mining) >= MINING_REQUIRED
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have level 42 Mining:" to { !skilled },
                        "If the player has at least level 42 Mining:" to { skilled },
                    ),
                rewrites = { it.replace("TThe tunnel", "The tunnel") },
            )
        section(null, "Excavating the statue after talking to Anna Jones", hooks)
        if (skilled) setVar(WlbVarBits.tunnelcheck, 1)
    }

    private fun ProtectedAccess.useTunnelPortal() {
        setVar(WlbVarBits.portal, 1)
        telejump(collision.nearestWalkable(CHAOS_ALTAR_SIDE, 4))
    }

    private suspend fun ProtectedAccess.searchBookcase() {
        if (!knowsTunnel() || owns(WlbObjs.tome)) {
            mes("You search the bookcase but find nothing of interest.") // Authored (not Wiki).
            return
        }
        // Authored (not Wiki): the tome Surok mentioned.
        invAddOrDrop(objRepo, WlbObjs.tome)
        mes("You find a book called Dagon'hai history.")
    }

    /* The Chaos Altar */

    private suspend fun ProtectedAccess.infuseWand() {
        if (stage < WAND) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        if (!carries(WlbObjs.chaos_rune, CHAOS_RUNES)) {
            branch(null, "Imbuing the wand at the Chaos Altar", "If the player attempts to use the wand on the altar without 15 chaos runes:")
            return
        }
        invDel(inv, WlbObjs.chaos_rune, CHAOS_RUNES)
        invDel(inv, WlbObjs.wand)
        invAddOrDrop(objRepo, WlbObjs.wand_infused)
        if (stage == WAND) setStage(INFUSED)
        branch(null, "Imbuing the wand at the Chaos Altar", "If the player uses the wand on the altar with 15 chaos runes in their inventory:")
    }

    companion object {
        private const val KING_KEY = "wlb_king"
        const val STARTED = 10
        // Real OSRS values (Quest Helper WhatLiesBelow; endstate 150): 110 ring ready, 115 fighting,
        // 120 summoned too soon (QH's one Surok step). Ryan unstarted: no migration.
        const val LETTER = 25
        const val LETTER_GIVEN = 30
        const val WAND = 50
        const val INFUSED = 55
        const val SUROK_LETTER = 60
        const val SEE_ZAFF = 80
        const val RING = 110
        const val FIGHT = 115
        const val TOO_SOON = 120
        const val DEFEATED = 140
        const val COMPLETE = 150

        private const val RUNECRAFT_REQUIRED = 35
        private const val MINING_REQUIRED = 42
        private const val PAGES = 5
        private const val CHAOS_RUNES = 15
        private const val DROP_TICKS = 200
        private const val KING_TICKS = 500
        private const val WEAK_HP = 5
        private const val BARK_CHANCE = 4
        private const val RUNECRAFT_XP = 8000.0
        private const val DEFENCE_XP = 2000.0

        /** Beacon ring ranges (Wiki: 9 tiles of Zaff's shop, 100 from Varrock, not underground). */
        private const val ZAFF_NEAR = 9
        private const val RING_RANGE = 100
        private const val UNDERGROUND_Z = 4000

        /** Zaff's Superior Staffs! (generic shop `staffshop`: 100% buy, 55% sell, 2% change). */
        private const val ZAFF_SHOP_TITLE = "Zaff's Superior Staffs!"
        private const val ZAFF_BUY = 100.0
        private const val ZAFF_SELL = 55.0
        private const val ZAFF_CHANGE = 2.0

        /** King Roald's fight lines (Wiki "While fighting King Roald"). */
        private val BARKS = listOf("I will smite you, cur!", "Have at you!", "Take that, knave!", "Back, minion of evil!")
        private val ARRAV_BARKS = listOf("A member of the Phoenix Gang!", "Your gang isn't here now!")

        /** Zaff's spawn (generic shops) and Varrock square, for the ring's range checks. */
        private val ZAFF_SHOP = CoordGrid(3203, 3434, 0)
        private val VARROCK = CoordGrid(3213, 3428, 0)

        /** Authored arrival tiles (Ryan-test); each snaps to the nearest walkable tile. */
        private val KING_SPOT = CoordGrid(3212, 3494, 0)
        private val PALACE_OUTSIDE = CoordGrid(3212, 3473, 0)
        private val ZAFF_SHOP_INSIDE = CoordGrid(3204, 3433, 0)
        private val TUNNEL_START = CoordGrid(3179, 5191, 0)
        private val STATUE_OUTSIDE = CoordGrid(3283, 3466, 0)
        private val CHAOS_ALTAR_SIDE = CoordGrid(2270, 4844, 0)
        private val TUNNEL_PORTAL_SIDE = CoordGrid(3152, 5231, 0)

        val WHAT_LIES_BELOW =
            QuestDef(
                name = "What Lies Below",
                varbit = { WlbVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "8,000 Runecraft XP",
                        "2,000 Defence XP",
                        "Beacon ring",
                        "A shortcut to the Chaos Altar",
                    ),
                scrollObj = { WlbObjs.ring },
            )
    }
}

// Every cache ref What Lies Below uses (re-check after cache updates).

internal object WlbNpcs : NpcReferences() {
    val rat = find("surok_rat")
    /** Multinpc on `surok_vis`: 0 surok_surok_type1 (robes off), 1 surok_surok_type2 (Dagon'hai robes). */
    val surok = find("surok_surok")
    val surok_robed = find("surok_surok_type2")
    val anna = find("surok_annajones")
    val king = find("surok_king")
    val roald = find("king_roald")
    val zaff = find("zaff")
    val outlaws =
        listOf(
            find("surok_outlaw1"),
            find("surok_outlaw2"),
            find("surok_outlaw3"),
            find("surok_outlaw4"),
            find("surok_outlaw5"),
            find("surok_outlaw6"),
            find("surok_outlaw7"),
            find("surok_outlaw8"),
            find("surok_outlaw9"),
            find("surok_outlaw10"),
        )
}

internal object WlbLocs : LocReferences() {
    val chaos_altar = find("chaos_altar")
    /** `surok_statuebase` (3283,3468) variants on `surok_tunnelcheck`. */
    val statue_dig = find("surok_statuebase1")
    val statue_open = find("surok_statuebase2")
    val tunnel_steps = find("surok_tunnel_steps")
    val tunnel_portal = find("surok_entrance_portal")
    /** The chaos-side Surok portal (maze level 1). */
    val altar_portal = find("surok_exit_portal_multi")
    val bookcases = listOf(find("surok_bookcase"), find("surok_bookcase2"))
}

internal object WlbObjs : ObjReferences() {
    val folder_empty = find("surok_rat_emptyfolder")
    val folder_used = find("surok_rat_halffolder")
    val folder_full = find("surok_rat_fullfolder")
    val paper = find("surok_paper")
    val letter_rat = find("surok_letter1")
    val letter_surok = find("surok_letter2")
    val diary = find("surok_diary")
    val tome = find("surok_tome")
    val wand = find("surok_metalwand")
    val wand_infused = find("surok_glowingwand")
    val instructions = find("surok_instructions")
    val ring = find("surok_ring")
    val bowl = find("bowl_empty")
    val chaos_rune = find("chaosrune")
    val bronze_pickaxe = find("bronze_pickaxe")
}

internal object WlbVarBits : VarBitReferences() {
    val quest = find("surok_quest")
    val tunnelcheck = find("surok_tunnelcheck")
    val foldercheck = find("surok_foldercheck")
    val portal = find("surok_portal")
    val surok_vis = find("surok_vis")
}

internal object WlbInvs : InvReferences() {
    val staffshop = find("staffshop")
}
