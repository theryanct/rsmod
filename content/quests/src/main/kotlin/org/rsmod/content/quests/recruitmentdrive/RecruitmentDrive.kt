package org.rsmod.content.quests.recruitmentdrive

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.shops.Shops
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocApLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recruitment Drive (OSRS Wiki). The quest var is the cache's `rd_main` varbit (varp
 * `recruitmentdrive` bits 0-2, the one cs2 4024's quest list switch reads; db end state 2):
 * 0 not started, 1 started (Sir Amik put your name forward), 2 complete. 1 QP; 1,000.5 Prayer,
 * Herblore and Agility xp, 3,000 coins and an initiate sallet.
 *
 * - Sir Amik Varze (White Knights' Castle) starts it once Black Knights' Fortress and Druidic
 *   Ritual are done. His Talk-to belongs to Black Knights' Fortress (QuestTalk default).
 * - Sir Tiffy Cashien (Falador Park) checks for an empty inventory and no worn items, then takes
 *   you to the training grounds (2439-2490, 4935-4982): seven rooms, one per observer npc. You must
 *   pass five in a row, picked at random, and Sir Kuam Ferentse's (Sir Leye) is always one of them.
 *   Failing a room (or using a room's entrance portal) sends you back to the park and clears the
 *   run. Rooms solved this run are the cache `rd_room<N>_complete` varbits (room numbers follow the
 *   cache's `rd_observer_room_<N>` npcs and `rd_portal_room<N>_*` locs).
 *   1 Sir Spishyus: fox, chicken and grain over the precarious bridge (`rd_fox/chick/grainleft`
 *     and `...right` drive the multilocs: left 0 there, 1 gone, 2 eaten; right 1 there, 3 eaten).
 *   2 Lady Table: `rd_room_order` 1-12 shows a shuffled set of 11 statues (one missing); after 10
 *     seconds it goes to 0 (all twelve, re-ordered) and you touch the statue that came back.
 *   3 Sir Kuam Ferentse: beat Sir Leye; the final blow must not come from a blade.
 *   4 Sir Tinley: patience.
 *   5 Sir Ren Itchood: acrostic riddles; the first letters of each clue open the combination door.
 *   6 Miss Cheevers: the chemistry room (spade + cupric sulfate + liquid for the stone door; a
 *     plaster key mould, tin and cupric ore powder and the burner for the bronze key).
 *   7 Ms. Hynn Terprett: one of five riddles.
 *
 * Simplifications (Authored, not Wiki):
 * - Sir Tinley: after his clue the player is held still for 8 seconds (a delay), then passes; the
 *   test can't be failed by clicking.
 * - Lady Table: the 10 seconds are a delay (the player can't act until the lights dim).
 * - Sir Ren Itchood's combination door takes the word as typed text (string input), not the
 *   `rd_combolock` letter-wheel interface.
 * - Sir Spishyus: the fox, chicken and grain aren't worn objs; picking one up hides it, crossing the
 *   bridge puts it down on the far side, and picking up another puts the held one down. Whatever is
 *   left alone together on the side you leave is eaten at once.
 * - Miss Cheevers: which shelf holds which chemical, the crates (any gives the cake tin) and the
 *   chest (bronze wire) are guesses; wrong combinations just do nothing; the alchemical notes can't
 *   be read. "Nothing interesting happens." is the standard engine message, not transcript text.
 * - Sir Leye's blade check runs on his death; the failure is given when you next talk to Sir Kuam or
 *   try his door.
 * - Sir Tiffy's armour shop and the Falador respawn option are not done (the sallet is given).
 * - Room orders are random per room (the next room is picked when you leave one); progress isn't
 *   restored after logging out inside the grounds (use the entrance portal and start again).
 */
class RecruitmentDrive
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val rng: GameRandom,
    private val xpMods: XpModifiers,
    private val spawns: TempSpawns,
    private val shops: Shops,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(RecruitmentDrive::class.java, "recruitment_drive")
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Sir Tiffy Cashien" to npcTypes[RdNpcs.tiffy],
            "Sir Spishyus" to npcTypes[RdNpcs.spishyus],
            "Lady Table" to npcTypes[RdNpcs.table],
            "Sir Kuam Ferentse" to npcTypes[RdNpcs.kuam],
            "Sir Leye" to npcTypes[RdNpcs.leye],
            "Sir Tinley" to npcTypes[RdNpcs.tinley],
            "Sir Ren Itchood" to npcTypes[RdNpcs.ren],
            "Miss Cheevers" to npcTypes[RdNpcs.cheevers],
            "Ms. Hynn Terprett" to npcTypes[RdNpcs.hynn],
        )
    }

    /* Per-player, in-memory state for the current run (cleared whenever a run starts or ends). */
    private val bladeFinish = HashSet<Player>()
    private val tableMissing = HashMap<Player, Int>()
    private val renSecondClue = HashSet<Player>()
    private val talks = HashMap<Player, Int>()

    override fun ScriptContext.startup() {
        // A relog in Sir Kuam's room (Sir Leye left with the old session): he is back on login.
        onPlayerLogin { if (inKuamFight(player)) spawnLeye(player) }
        with(QuestTalk) {
            register(npcTypes, RdNpcs.amik, RECRUITMENT_DRIVE, wants = { wantsAmik() }) { talkAmik(it) }
            // Sir Tiffy's default conversation (Wanted! registers him while it wants the player).
            default(npcTypes, RdNpcs.tiffy) { talkTiffy(it) }
            register(npcTypes, RdNpcs.spishyus, RECRUITMENT_DRIVE, wants = { true }) { talkSpishyus() }
            register(npcTypes, RdNpcs.table, RECRUITMENT_DRIVE, wants = { true }) { talkTable() }
            register(npcTypes, RdNpcs.kuam, RECRUITMENT_DRIVE, wants = { true }) { talkKuam() }
            register(npcTypes, RdNpcs.leye, RECRUITMENT_DRIVE, wants = { true }) { talkLeye() }
            register(npcTypes, RdNpcs.tinley, RECRUITMENT_DRIVE, wants = { true }) { talkTinley() }
            register(npcTypes, RdNpcs.ren, RECRUITMENT_DRIVE, wants = { true }) { talkRen() }
            register(npcTypes, RdNpcs.cheevers, RECRUITMENT_DRIVE, wants = { true }) { talkCheevers() }
            register(npcTypes, RdNpcs.hynn, RECRUITMENT_DRIVE, wants = { true }) { talkHynn() }
        }

        for (room in ROOMS) {
            bindLoc(RdLocs.entrances[room - 1], "Use") { quit() }
            bindLoc(RdLocs.exits[room - 1], "Use") { leaveRoom(room) }
            bindLoc(RdLocs.exit_doors[room - 1], "Open") { leaveRoom(room) }
        }

        // Room 1: Sir Spishyus.
        bindLoc(RdLocs.fox, "Pick-up") { pickUp(FOX, it) }
        bindLoc(RdLocs.chicken, "Pick-up") { pickUp(CHICKEN, it) }
        bindLoc(RdLocs.grain, "Pick-up") { pickUp(GRAIN, it) }
        bindLoc(RdLocs.bridge_left, "Cross") { crossBridge(toRight = true) }
        bindLoc(RdLocs.bridge_right, "Cross") { crossBridge(toRight = false) }

        // Room 2: Lady Table's statues (the multiloc children carry the Touch op).
        for (statue in RdLocs.statues) {
            bindLoc(statue, "Touch") { touchStatue(statue) }
        }

        // Room 6: Miss Cheevers.
        bindLoc(RdLocs.bookshelf_knife, "Search") { searchFor(RdObjs.knife) }
        bindLoc(RdLocs.bookshelf_notes, "Search") { searchFor(RdObjs.notes) }
        bindLoc(RdLocs.bookshelf_1, "Search") { searchNothing() }
        bindLoc(RdLocs.bookshelf_4, "Search") { searchNothing() }
        for ((shelf, chemical) in RdLocs.shelves.zip(SHELF_CHEMICALS)) {
            bindLoc(shelf, "Search") { searchShelf(chemical) }
        }
        for (crate in RdLocs.crates) {
            bindLoc(crate, "Search") { searchCrate() }
            // Reach sweep SEE-NOT-REACH (rd_large_crates 2477,4943): searchable across the stack.
            onLocApLabel(locTypes, crate, "Search") { searchCrate() }
        }
        bindLoc(RdLocs.chest, "Open") { searchFor(RdObjs.wire) }
        bindLoc(RdLocs.stone_door_basic, "Study") { studyStoneDoor() }
        bindLoc(RdLocs.stone_door_spade, "Pull-spade") { pullSpade() }
        bindLoc(RdLocs.stone_door_opened, "Walk-through") { walkThroughStoneDoor() }
        onOpLocU(RdLocs.burner, RdObjs.spade) { burnHandle() }
        onOpLocU(RdLocs.stone_door_basic, RdObjs.spade_no_handle) { fitSpade() }
        onOpLocU(RdLocs.stone_door_spade, RdObjs.cupric_sulphate) { pourSulphate() }
        onOpLocU(RdLocs.stone_door_spade, RdObjs.liquid) { pourLiquidOnDoor() }
        onOpHeldU(RdObjs.tin, RdObjs.liquid) { fillTin(RdObjs.tin, water = true) }
        onOpHeldU(RdObjs.tin, RdObjs.gypsum) { fillTin(RdObjs.tin, water = false) }
        onOpHeldU(RdObjs.tin_full, RdObjs.liquid) { fillTin(RdObjs.tin_full, water = true) }
        onOpHeldU(RdObjs.tin_full, RdObjs.gypsum) { fillTin(RdObjs.tin_full, water = false) }
        onOpLocU(RdLocs.key, RdObjs.tin_full) { pressKey() }
        onOpHeldU(RdObjs.mould, RdObjs.tin_powder) { addPowder(RdObjs.mould, RdObjs.tin_powder, RdObjs.mould_tin) }
        onOpHeldU(RdObjs.mould, RdObjs.copper_powder) {
            addPowder(RdObjs.mould, RdObjs.copper_powder, RdObjs.mould_copper)
        }
        onOpHeldU(RdObjs.mould_tin, RdObjs.copper_powder) {
            addPowder(RdObjs.mould_tin, RdObjs.copper_powder, RdObjs.mould_unheated)
        }
        onOpHeldU(RdObjs.mould_copper, RdObjs.tin_powder) {
            addPowder(RdObjs.mould_copper, RdObjs.tin_powder, RdObjs.mould_unheated)
        }
        onOpLocU(RdLocs.burner, RdObjs.mould_unheated) { heatMould() }
        for (tool in listOf(RdObjs.knife, RdObjs.chisel, RdObjs.wire)) {
            onOpHeldU(RdObjs.mould_complete, tool) { breakMould() }
        }
        onOpLocU(RdLocs.exit_doors[CHEEVERS - 1], RdObjs.key) { unlockCheeversDoor() }

    }

    /** Binds [loc]'s [label] op unless another script already handles it (a duplicate crashes boot). */
    private fun ScriptContext.bindLoc(
        loc: LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val op = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isLocOpBound(loc, op)) return
        onLocOpLabel(locTypes, loc, label, action)
    }

    private val ProtectedAccess.stage: Int
        get() = player.questState(RECRUITMENT_DRIVE)

    private suspend fun ProtectedAccess.section(title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        runQuestSection(null, dialogue, title, hooks, speakers)
    }

    private fun ProtectedAccess.solved(room: Int): Boolean = vars[RdVarbits.room_complete[room - 1]] == 1

    private fun ProtectedAccess.solvedCount(): Int = ROOMS.count { solved(it) }

    private fun ProtectedAccess.solve(room: Int) {
        vars[RdVarbits.room_complete[room - 1]] = 1
    }

    /** One of the observers' Wiki lines, said by [speaker] with no npc to face. */
    private suspend fun ProtectedAccess.say(speaker: String, text: String) {
        val type = speakers.getValue(speaker)
        startDialogue { chatNpcSpecific(speaker, type, neutral, text.replace("{player}", player.displayName)) }
    }

    /* Sir Amik Varze */

    private fun ProtectedAccess.wantsAmik(): Boolean =
        player.isQuestComplete(BLACK_KNIGHTS_FORTRESS) && !player.isQuestComplete(RECRUITMENT_DRIVE)

    private suspend fun ProtectedAccess.talkAmik(npc: Npc) {
        if (stage >= STARTED) {
            runQuestSection(npc, dialogue, "Talking to Sir Amik Varze again")
            return
        }
        val eligible = player.isQuestComplete(DRUIDIC_RITUAL)
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player does not meet the requirements:" to { !eligible }),
                options = mapOf("Yes." to { if (eligible && stage == 0) player.setQuestState(RECRUITMENT_DRIVE, STARTED) }),
            )
        runQuestSection(npc, dialogue, "Talking to Sir Amik Varze", hooks)
    }

    /* Sir Tiffy Cashien */

    private suspend fun ProtectedAccess.talkTiffy(npc: Npc) {
        if (player.isQuestComplete(RECRUITMENT_DRIVE)) {
            with(TempleKnightArmoury) { tiffyMenu(npc, shops) }
            return
        }
        if (stage < STARTED) {
            // Authored line (not Wiki).
            startDialogue(npc) { chatNpc(neutral, "What ho! Lovely day for it, what?") }
            return
        }
        val empty = inv.isEmpty() && worn.isEmpty()
        var go = false
        var declined = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have an empty inventory or has equipped items:" to { !empty },
                        "If the player has an empty inventory and no equipped items:" to { empty },
                    ),
                options =
                    mapOf("Yes, let's go!" to { go = true }, "No, I've changed my mind." to { declined = true }),
            )
        if (vars[RdVarbits.spoke_to_tiffy] == 0) {
            runQuestSection(npc, dialogue, FIRST_TIFFY, hooks)
        } else {
            runQuestSection(npc, dialogue, "Talking to Sir Tiffy Cashien after attempting the tests once", hooks)
            when {
                go -> runQuestBranch(npc, dialogue, FIRST_TIFFY, "Yes, let's go!", hooks)
                declined -> runQuestBranch(npc, dialogue, FIRST_TIFFY, "No, I've changed my mind.", hooks)
            }
        }
        if (go && empty && inv.isEmpty() && worn.isEmpty()) {
            startTests()
        }
    }

    private suspend fun ProtectedAccess.startTests() {
        resetRun()
        vars[RdVarbits.spoke_to_tiffy] = 1
        enterRoom(rng.pick(ROOMS))
    }

    /* Moving between rooms */

    private suspend fun ProtectedAccess.enterRoom(room: Int) {
        clearTestItems()
        resetRoomVisuals()
        despawnLeye(player)
        telejump(ARRIVALS.getValue(room))
        delay(1)
        when (room) {
            SPISHYUS -> section(ENTER_SPISHYUS)
            TABLE -> runStatues()
            KUAM -> enterKuam()
            TINLEY -> section(ENTER_TINLEY)
            REN -> {
                vars[RdVarbits.ren_word] = rng.of(1, REN_WORDS.size)
                renSecondClue -= player
                renClue()
            }
            CHEEVERS -> {
                objRepo.add(RdObjs.spade, SPADE_TILE, ROOM_ITEM_TICKS, player)
                section(ENTER_CHEEVERS)
            }
            HYNN -> {
                vars[RdVarbits.hynn_riddle] = rng.of(1, HYNN_RIDDLES)
                askRiddle()
            }
        }
    }

    /** A room's exit door or portal: on to the next room once [room] is solved. */
    private suspend fun ProtectedAccess.leaveRoom(room: Int) {
        if (stage != STARTED) return
        if (room == KUAM && player in bladeFinish) {
            failKuam()
            return
        }
        if (!solved(room)) {
            when (room) {
                REN -> combinationDoor()
                else -> mes("The door is locked.") // Authored (not Wiki).
            }
            return
        }
        val done = solvedCount()
        if (done >= ROOMS_TO_PASS) {
            finish()
            return
        }
        val left = ROOMS.filter { !solved(it) }
        val next = if (done == ROOMS_TO_PASS - 1 && !solved(KUAM)) KUAM else rng.pick(left)
        enterRoom(next)
    }

    /** A room's entrance portal: back to Falador, progress cleared. */
    private suspend fun ProtectedAccess.quit() {
        endRun()
        telejump(PARK)
        delay(1)
        mes("You leave the training grounds and return to Falador.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.fail() {
        endRun()
        telejump(PARK)
        delay(1)
        section("Upon failing a test")
    }

    private suspend fun ProtectedAccess.finish() {
        endRun()
        telejump(PARK)
        delay(1)
        // The respawn line is left out: the Falador respawn option isn't built.
        val hooks = SimpleQuestHooks(boxes = mapOf(RESPAWN_BOX to { true }))
        // The reward is given once, also when the chat is closed before its end.
        commitOnClose({ reward() }) { section("Finishing up", hooks) }
    }

    private fun ProtectedAccess.reward() {
        if (player.isQuestComplete(RECRUITMENT_DRIVE)) return
        for (stat in listOf(stats.prayer, stats.herblore, stats.agility)) {
            statAdvance(stat, REWARD_XP * xpMods.get(player, stat))
        }
        invAddOrDrop(objRepo, RdObjs.coins, REWARD_COINS)
        invAddOrDrop(objRepo, RdObjs.sallet)
        completeQuest(RECRUITMENT_DRIVE)
    }

    private fun ProtectedAccess.endRun() {
        clearTestItems()
        resetRun()
    }

    /** Clears every room varbit and this script's in-memory state for the player. */
    private fun ProtectedAccess.resetRun() {
        for (varbit in RdVarbits.room_complete) vars[varbit] = 0
        vars[RdVarbits.ren_word] = 0
        vars[RdVarbits.hynn_riddle] = 0
        resetRoomVisuals()
        despawnLeye(player)
        bladeFinish -= player
        tableMissing -= player
        renSecondClue -= player
        talks -= player
    }

    /** Room 1 creatures, the statues and the chemistry room back to their starting state. */
    private fun ProtectedAccess.resetRoomVisuals() {
        for (varbit in RdVarbits.room_visuals) vars[varbit] = 0
    }

    /** Takes away everything a room hands out (the run starts with nothing carried or worn). */
    private fun ProtectedAccess.clearTestItems() {
        for (obj in RdObjs.test_items) {
            val held = invTotal(inv, obj)
            if (held > 0) invDel(inv, obj, held)
            val wearing = invTotal(worn, obj)
            if (wearing > 0) invDel(worn, obj, wearing)
        }
    }

    private suspend fun ProtectedAccess.excellent(speaker: String) {
        say(speaker, EXCELLENT)
    }

    /* Room 1: Sir Spishyus */

    private suspend fun ProtectedAccess.talkSpishyus() {
        if (solved(SPISHYUS)) {
            excellent("Sir Spishyus")
            return
        }
        val count = talks.getOrDefault(player, 0)
        talks[player] = count + 1
        section(if (count % 2 == 0) "Talking to Sir Spishyus once" else "Talking to Sir Spishyus a second time")
    }

    private fun ProtectedAccess.onLeft(item: Int): Boolean = vars[RdVarbits.left[item]] == LEFT_HERE

    private fun ProtectedAccess.onRight(item: Int): Boolean = vars[RdVarbits.right[item]] == RIGHT_HERE

    private fun ProtectedAccess.carried(): Int? =
        CREATURES.firstOrNull { vars[RdVarbits.left[it]] == LEFT_GONE && vars[RdVarbits.right[it]] == RIGHT_GONE }

    private fun ProtectedAccess.putDown(item: Int, right: Boolean) {
        if (right) vars[RdVarbits.right[item]] = RIGHT_HERE else vars[RdVarbits.left[item]] = LEFT_HERE
        mes("You put down the ${CREATURE_NAMES[item]}.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pickUp(item: Int, loc: BoundLocInfo) {
        if (stage != STARTED || solved(SPISHYUS)) return
        val right = loc.id == RdLocs.multi_right[item].id
        if (if (right) !onRight(item) else !onLeft(item)) return
        carried()?.let { putDown(it, right) }
        if (right) vars[RdVarbits.right[item]] = RIGHT_GONE else vars[RdVarbits.left[item]] = LEFT_GONE
        mes("You pick up the ${CREATURE_NAMES[item]}.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.crossBridge(toRight: Boolean) {
        if (stage != STARTED) return
        val held = carried()
        // Authored line (not Wiki).
        mes(if (held != null) "You carefully cross the bridge with the ${CREATURE_NAMES[held]}." else "You cross the bridge.")
        telejump(if (toRight) BRIDGE_WEST_LANDING else BRIDGE_EAST_LANDING)
        delay(1)
        if (solved(SPISHYUS)) return
        if (held != null) putDown(held, toRight)
        // Whatever is left alone on the side you just left.
        val leftBehind = CREATURES.filter { if (toRight) onLeft(it) else onRight(it) }
        val eaten =
            when {
                FOX in leftBehind && CHICKEN in leftBehind -> CHICKEN
                CHICKEN in leftBehind && GRAIN in leftBehind -> GRAIN
                else -> null
            }
        if (eaten != null) {
            if (eaten == CHICKEN) {
                if (toRight) vars[RdVarbits.left[CHICKEN]] = LEFT_GONE else vars[RdVarbits.right[CHICKEN]] = RIGHT_GONE
                if (toRight) vars[RdVarbits.left[FOX]] = LEFT_EATEN else vars[RdVarbits.right[FOX]] = RIGHT_EATEN
            } else {
                if (toRight) vars[RdVarbits.left[GRAIN]] = LEFT_EATEN else vars[RdVarbits.right[GRAIN]] = RIGHT_EATEN
            }
            // Authored line (not Wiki).
            mes(if (eaten == CHICKEN) "The fox eats the chicken!" else "The chicken eats the grain!")
            delay(2)
            section("Talking to Sir Spishyus after failing the challenge")
            fail()
            return
        }
        if (CREATURES.all { onRight(it) }) {
            solve(SPISHYUS)
            mes("You hear the door unlock.") // Authored (not Wiki).
        }
    }

    /* Room 2: Lady Table */

    private suspend fun ProtectedAccess.runStatues() {
        val layout = rng.of(1, STATUE_LAYOUTS)
        tableMissing -= player
        vars[RdVarbits.room_order] = layout
        section(ENTER_TABLE)
        delay(TABLE_WAIT_TICKS)
        vars[RdVarbits.room_order] = 0
        tableMissing[player] = RdLocs.missing_statue[layout - 1].id
        section("After waiting 10 seconds")
    }

    private suspend fun ProtectedAccess.talkTable() {
        when {
            solved(TABLE) -> excellent("Lady Table")
            player in tableMissing -> section("Talking to Lady Table after the statues have shuffled")
            stage == STARTED -> runStatues()
        }
    }

    private suspend fun ProtectedAccess.touchStatue(statue: LocType) {
        val missing = tableMissing[player] ?: return
        if (solved(TABLE)) return
        val correct = statue.id == missing
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("If the statue is correct:" to { correct }, "If the statue is incorrect:" to { !correct }),
            )
        // The right statue solves the room at once: a chat closed on her answer still counts it.
        if (correct) {
            tableMissing -= player
            solve(TABLE)
        }
        section("Touching a statue", hooks)
        tableMissing -= player
        if (!correct) fail()
    }

    /* Room 3: Sir Kuam Ferentse and Sir Leye */

    private suspend fun ProtectedAccess.enterKuam() {
        for ((obj, tile) in RdObjs.kuam_weapons.zip(WEAPON_TILES)) {
            objRepo.add(obj, tile, ROOM_ITEM_TICKS, player)
        }
        val hooks = SimpleQuestHooks(actions = mapOf("(Sir Leye spawns.)" to { spawnLeye(player) }))
        section(ENTER_KUAM, hooks)
    }

    /**
     * Sir Leye is a personal temp spawn (QUEST BLOCK 2): one per player, credited to its owner and
     * despawned on logout, so a relog mid-fight leaves no stray Leye; Kuam spawns a fresh one.
     */
    private fun spawnLeye(player: Player) {
        spawns.spawn(player, LEYE_KEY, RdNpcs.leye, LEYE_SPOT, LEYE_TICKS, attack = true, onKilled = ::leyeKilled)
    }

    private fun inKuamFight(player: Player): Boolean =
        player.questState(RECRUITMENT_DRIVE) == STARTED &&
            player.vars[RdVarbits.room_complete[KUAM - 1]] == 0 &&
            player !in bladeFinish &&
            player.coords.level == KUAM_ROOM.level &&
            player.coords.chebyshevDistance(KUAM_ROOM) <= KUAM_ROOM_RADIUS

    private fun despawnLeye(player: Player) {
        spawns.despawn(player, LEYE_KEY)
    }

    private fun leyeKilled(player: Player) {
        if (player.questState(RECRUITMENT_DRIVE) != STARTED) return
        val weapon = player.righthand
        if (weapon == null || weapon.isType(RdObjs.warhammer)) {
            VarPlayerIntMapSetter.set(player, RdVarbits.room_complete[KUAM - 1], 1)
            player.mes("Sir Leye falls. Speak to Sir Kuam Ferentse.") // Authored (not Wiki).
        } else {
            bladeFinish += player
            player.mes("No blade may defeat Sir Leye... Speak to Sir Kuam Ferentse.") // Authored (not Wiki).
        }
    }

    private suspend fun ProtectedAccess.talkKuam() {
        when {
            player in bladeFinish -> failKuam()
            solved(KUAM) -> {
                val done = solvedCount()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player has completed 1-3 rooms:" to { done < ROOMS_TO_PASS - 1 },
                                "If the player has completed 4 rooms:" to { done == ROOMS_TO_PASS - 1 },
                                "If the player has completed 5 rooms:" to { done >= ROOMS_TO_PASS },
                            )
                    )
                section("Defeating Sir Leye", hooks)
            }
            stage == STARTED -> {
                val hooks = SimpleQuestHooks(actions = mapOf("(Sir Leye spawns.)" to { spawnLeye(player) }))
                section(ENTER_KUAM, hooks)
            }
        }
    }

    private suspend fun ProtectedAccess.failKuam() {
        // The observers' failure line (OSRS Wiki, Sir Spishyus/Sir Tinley/Lady Table), here from Sir Kuam.
        say("Sir Kuam Ferentse", FAILED)
        fail()
    }

    private suspend fun ProtectedAccess.talkLeye() {
        section("Talking to Sir Leye")
    }

    /* Room 4: Sir Tinley */

    private suspend fun ProtectedAccess.talkTinley() {
        if (solved(TINLEY)) {
            excellent("Sir Tinley")
            return
        }
        if (stage != STARTED) return
        section("Talking to Sir Tinley")
        delay(TINLEY_WAIT_TICKS)
        solve(TINLEY)
        section("After completing the challenge")
    }

    /* Room 5: Sir Ren Itchood */

    private suspend fun ProtectedAccess.talkRen() {
        if (solved(REN)) {
            // His pass line (OSRS Wiki, "Entering the Combination Lock Door").
            say("Sir Ren Itchood", REN_PASSED)
            return
        }
        if (stage != STARTED) return
        renClue()
    }

    private fun ProtectedAccess.renWord(): Int {
        if (vars[RdVarbits.ren_word] == 0) vars[RdVarbits.ren_word] = rng.of(1, REN_WORDS.size)
        return vars[RdVarbits.ren_word]
    }

    private suspend fun ProtectedAccess.renClue() {
        val word = renWord()
        val conditions = REN_CONDITIONS.withIndex().associate { (i, text) -> text to { word == i + 1 } }
        val hooks =
            SimpleQuestHooks(
                conditions = conditions,
                options = mapOf("Can I have a different clue?" to { renSecondClue += player }),
            )
        if (player in renSecondClue) {
            section("Talking to Sir Ren Itchood after getting the second clue", hooks)
        } else {
            section(ENTER_REN, hooks)
        }
    }

    private suspend fun ProtectedAccess.combinationDoor() {
        val word = REN_WORDS[renWord() - 1]
        val typed = stringDialog("Enter the combination:").trim().uppercase() // Authored prompt.
        if (typed.isEmpty()) return
        val correct = typed == word
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("If the answer is correct:" to { correct }, "If the answer is incorrect:" to { !correct }),
            )
        // The right word solves the room at once: a chat closed on his answer still lets the door open.
        if (correct) solve(REN)
        section("Entering the Combination Lock Door", hooks)
        if (!correct) fail()
    }

    /* Room 6: Miss Cheevers */

    private suspend fun ProtectedAccess.talkCheevers() {
        if (solved(CHEEVERS)) {
            excellent("Miss Cheevers")
            return
        }
        val count = talks.getOrDefault(player, 0)
        talks[player] = count + 1
        section(if (count % 2 == 0) "Talking to Miss Cheevers once" else "Talking to Miss Cheevers a second time")
    }

    private fun ProtectedAccess.give(obj: ObjType): Boolean {
        if (inv.freeSpace() == 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return false
        }
        invAdd(inv, obj)
        return true
    }

    private fun ProtectedAccess.searchNothing() {
        mes("You search but find nothing of interest.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.searchFor(obj: ObjType) {
        if (stage != STARTED || carries(obj)) {
            searchNothing()
            return
        }
        // Authored line (not Wiki).
        if (give(obj)) mes("You find something useful.")
    }

    private fun ProtectedAccess.searchShelf(chemical: Int) {
        if (stage != STARTED) return
        val (obj, got) = CHEMICALS[chemical]
        val varbit = RdVarbits.got[got]
        if (vars[varbit] == 0) {
            if (give(obj())) {
                vars[varbit] = 1
                mes("You find a vial on the shelf.") // Authored (not Wiki).
            }
            return
        }
        // The liquid shelf has a couple of spares (rd_spare_water).
        if (chemical == LIQUID && !carries(RdObjs.liquid) && vars[RdVarbits.spare_water] < SPARE_LIQUID) {
            if (give(RdObjs.liquid)) {
                vars[RdVarbits.spare_water] = vars[RdVarbits.spare_water] + 1
                mes("You find another vial of liquid.") // Authored (not Wiki).
            }
            return
        }
        searchNothing()
    }

    private fun ProtectedAccess.hasAnyTin(): Boolean = RdObjs.tins.any { carries(it) }

    private fun ProtectedAccess.searchCrate() {
        if (stage != STARTED || hasAnyTin()) {
            searchNothing()
            return
        }
        // Authored line (not Wiki).
        if (give(RdObjs.tin)) mes("You find an empty tin in the crate.")
    }

    private fun ProtectedAccess.studyStoneDoor() {
        mes("The stone door has a hole where its handle should be.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.burnHandle() {
        invReplace(inv, RdObjs.spade, 1, RdObjs.spade_no_handle)
        mes("The heat of the burner burns the wooden handle off the spade.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.fitSpade() {
        if (vars[RdVarbits.stone_door] != DOOR_CLOSED) return
        invDel(inv, RdObjs.spade_no_handle)
        vars[RdVarbits.stone_door] = DOOR_SPADE
        mes("You slide the spade into the hole in the door.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pullSpade() {
        val state = vars[RdVarbits.stone_door]
        if (state != DOOR_SPADE && state != DOOR_SULPHATE) return
        if (!give(RdObjs.spade_no_handle)) return
        vars[RdVarbits.stone_door] = DOOR_CLOSED
        mes("You pull the spade back out of the door.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pourSulphate() {
        if (vars[RdVarbits.stone_door] != DOOR_SPADE) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, RdObjs.cupric_sulphate)
        vars[RdVarbits.stone_door] = DOOR_SULPHATE
        mes("You pour the cupric sulfate over the spade in the door.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pourLiquidOnDoor() {
        if (vars[RdVarbits.stone_door] != DOOR_SULPHATE) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, RdObjs.liquid)
        vars[RdVarbits.stone_door] = DOOR_OPEN
        // Authored line (not Wiki).
        mes("The metal spade expands and jams in the hole. You can now open the door.")
    }

    private suspend fun ProtectedAccess.walkThroughStoneDoor() {
        telejump(if (coords.x <= STONE_DOOR_X) STONE_DOOR_EAST else STONE_DOOR_WEST)
        delay(1)
    }

    private fun ProtectedAccess.fillTin(tin: ObjType, water: Boolean) {
        val flag = if (water) RdVarbits.water_in_tin else RdVarbits.gypsum_in_tin
        if (vars[flag] == 1) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, if (water) RdObjs.liquid else RdObjs.gypsum)
        if (tin.id != RdObjs.tin_full.id) invReplace(inv, tin, 1, RdObjs.tin_full)
        vars[flag] = 1
        // Authored lines (not Wiki).
        val full = vars[RdVarbits.water_in_tin] == 1 && vars[RdVarbits.gypsum_in_tin] == 1
        mes(if (full) "The tin fills with a lumpy white liquid." else "You pour it into the tin.")
    }

    private fun ProtectedAccess.pressKey() {
        if (vars[RdVarbits.water_in_tin] != 1 || vars[RdVarbits.gypsum_in_tin] != 1) {
            mes("Nothing interesting happens.")
            return
        }
        invReplace(inv, RdObjs.tin_full, 1, RdObjs.mould)
        vars[RdVarbits.water_in_tin] = 0
        vars[RdVarbits.gypsum_in_tin] = 0
        mes("You press the key into the tin, leaving its imprint in the plaster.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.addPowder(tin: ObjType, powder: ObjType, result: ObjType) {
        invDel(inv, powder)
        invReplace(inv, tin, 1, result)
        mes("You pour the powder into the key mould.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.heatMould() {
        invReplace(inv, RdObjs.mould_unheated, 1, RdObjs.mould_complete)
        mes("The powders melt together into a bronze key.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.breakMould() {
        invReplace(inv, RdObjs.mould_complete, 1, RdObjs.key)
        mes("You prise the bronze key out of the tin.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.unlockCheeversDoor() {
        if (stage != STARTED) return
        invDel(inv, RdObjs.key)
        solve(CHEEVERS)
        mes("You unlock the door.") // Authored (not Wiki).
        leaveRoom(CHEEVERS)
    }

    /* Room 7: Ms. Hynn Terprett */

    private suspend fun ProtectedAccess.talkHynn() {
        if (solved(HYNN)) {
            excellent("Ms. Hynn Terprett")
            return
        }
        if (stage != STARTED) return
        askRiddle()
    }

    private suspend fun ProtectedAccess.askRiddle() {
        if (vars[RdVarbits.hynn_riddle] == 0) vars[RdVarbits.hynn_riddle] = rng.of(1, HYNN_RIDDLES)
        val riddle = vars[RdVarbits.hynn_riddle]
        var answer: Boolean? = null
        val conditions = HYNN_CONDITIONS.withIndex().associate { (i, text) -> text to { riddle == i + 1 } }
        // The right pick solves the room at once: a chat closed after it still counts.
        val options =
            HYNN_OPTIONS.mapValues { (_, right) ->
                suspend {
                    answer = right
                    if (right) solve(HYNN)
                }
            }
        section(ENTER_HYNN, SimpleQuestHooks(conditions = conditions, options = options))
        if (riddle == FINGERS_RIDDLE || riddle == DAUGHTER_RIDDLE) {
            val count = countDialog("Enter your answer:") // Authored prompt.
            answer = count == (if (riddle == FINGERS_RIDDLE) FINGERS_ANSWER else DAUGHTER_ANSWER)
        }
        val correct = answer ?: return
        if (correct) {
            // Solved before her answer: a chat closed on it still counts.
            solve(HYNN)
            say("Ms. Hynn Terprett", EXCELLENT)
        } else {
            say("Ms. Hynn Terprett", FAILED)
            fail()
        }
    }

    companion object {
        const val STARTED = 1
        const val COMPLETE = 2

        private const val SPISHYUS = 1
        private const val TABLE = 2
        private const val KUAM = 3
        private const val TINLEY = 4
        private const val REN = 5
        private const val CHEEVERS = 6
        private const val HYNN = 7
        private val ROOMS = (1..7).toList()
        private const val ROOMS_TO_PASS = 5

        private const val FIRST_TIFFY = "Talking to Sir Tiffy Cashien after starting the quest"
        // Repeated Wiki headings get " (n)" in transcript order: Ren, Hynn, Table, Tinley, Cheevers, Spishyus.
        private const val ENTER_REN = "Entering the room"
        private const val ENTER_HYNN = "Entering the room (2)"
        private const val ENTER_TABLE = "Entering the room (3)"
        private const val ENTER_TINLEY = "Entering the room (4)"
        private const val ENTER_CHEEVERS = "Entering the room (5)"
        private const val ENTER_SPISHYUS = "Entering the room (6)"
        private const val ENTER_KUAM = "Entering the Room"
        private const val RESPAWN_BOX =
            "Your respawn point has been left alone, but you can now speak to Sir Tiffy to change it to Falador."

        /** OSRS Wiki transcript lines shared by the observers. */
        private const val EXCELLENT = "Excellent work, {player}. Please step through the portal to meet your next challenge."
        private const val FAILED =
            "No... I am very sorry. Apparently you are not up to the challenge. I will return you where you came " +
                "from, better luck in the future."
        private const val REN_PASSED =
            "Your wit is sharp, your brains quite clear; You solved my puzzle with no fear. At puzzles I rank you " +
                "quite the best, now enter the portal for your next test."

        /* Room 1 */
        private const val FOX = 0
        private const val CHICKEN = 1
        private const val GRAIN = 2
        private val CREATURES = listOf(FOX, CHICKEN, GRAIN)
        private val CREATURE_NAMES = listOf("fox", "chicken", "grain")
        private const val LEFT_HERE = 0
        private const val LEFT_GONE = 1
        private const val LEFT_EATEN = 2
        private const val RIGHT_GONE = 0
        private const val RIGHT_HERE = 1
        private const val RIGHT_EATEN = 3
        /** Landings either side of the bridge (rd_bridge_right 2477,4972 west, rd_bridge_left 2483 east). */
        private val BRIDGE_WEST_LANDING = CoordGrid(2476, 4972, 0)
        private val BRIDGE_EAST_LANDING = CoordGrid(2484, 4972, 0)

        /* Room 2 */
        private const val STATUE_LAYOUTS = 12
        private const val TABLE_WAIT_TICKS = 16

        /* Room 3 */
        private const val LEYE_TICKS = 500
        private const val LEYE_KEY = "rd_leye"
        /** Sir Kuam's room: around the arrival tile (the next rooms are 15+ tiles off). */
        private val KUAM_ROOM = CoordGrid(2457, 4964, 0)
        private const val KUAM_ROOM_RADIUS = 7
        private const val ROOM_ITEM_TICKS = 1000
        private val LEYE_SPOT = CoordGrid(2460, 4963, 0)
        /** On Sir Kuam's two tables (rd_wooden_table 2458,4967 and 2460,4967, 2x1 each). */
        private val WEAPON_TILES =
            listOf(CoordGrid(2458, 4967, 0), CoordGrid(2459, 4967, 0), CoordGrid(2460, 4967, 0), CoordGrid(2461, 4967, 0))

        /* Room 4 */
        private const val TINLEY_WAIT_TICKS = 13

        /* Room 5: the acrostic answers, in the transcript's "word N" order. */
        private val REN_WORDS = listOf("BITE", "TIME", "FISH", "MEAT", "LAST", "RAIN")
        private val REN_CONDITIONS =
            listOf(
                "If the answer is word 1:",
                "If the answer is word 2:",
                "If the answer is word 3:",
                "If the answer is word 4:",
                "If the answer is word 5:",
                "If the answer is word 6:",
            )

        /* Room 6 */
        /** Miss Cheevers' table (rd_wooden_table 2472,4941), where the metal spade lies. */
        private val SPADE_TILE = CoordGrid(2472, 4941, 0)
        private const val STONE_DOOR_X = 2477
        private val STONE_DOOR_WEST = CoordGrid(2476, 4940, 0)
        private val STONE_DOOR_EAST = CoordGrid(2478, 4940, 0)
        private const val DOOR_CLOSED = 0
        private const val DOOR_SPADE = 1
        private const val DOOR_SULPHATE = 2
        private const val DOOR_OPEN = 3
        private const val LIQUID = 1
        private const val SPARE_LIQUID = 2

        /** Chemicals by index with their `rd_got_*` varbit index (see [RdVarbits.got]). */
        private val CHEMICALS: List<Pair<() -> ObjType, Int>> =
            listOf(
                { RdObjs.cupric_sulphate } to 2,
                { RdObjs.liquid } to 1,
                { RdObjs.gypsum } to 3,
                { RdObjs.acetic_acid } to 0,
                { RdObjs.salt } to 4,
                { RdObjs.nitrous_oxide } to 5,
                { RdObjs.tin_powder } to 6,
                { RdObjs.copper_powder } to 7,
            )

        /**
         * Chemical index per shelf, in [RdLocs.shelves] order (rd_shelves_chemicals_1-4 north,
         * 5-8 south). Authored: the Wiki only says the liquid is on the south shelves.
         */
        private val SHELF_CHEMICALS = listOf(4, 5, 6, 7, 0, 1, 2, 3)

        /* Room 7 */
        private const val HYNN_RIDDLES = 5
        private val HYNN_CONDITIONS =
            listOf(
                "If the player has riddle 1:",
                "If the player has riddle 2:",
                "If the player has riddle 3:",
                "If the player has riddle 4:",
                "If the player has riddle 5:",
            )
        private const val FINGERS_RIDDLE = 1
        private const val DAUGHTER_RIDDLE = 2
        private const val FINGERS_ANSWER = 0
        private const val DAUGHTER_ANSWER = 10
        /** Ms. Hynn Terprett's multiple-choice answers (Wiki transcript labels) and which are right. */
        private val HYNN_OPTIONS =
            mapOf(
                "The number of false statements here is one" to false,
                "The number of false statements here is two" to false,
                "The number of false statements here is three." to true,
                "The number of false statements here is four." to false,
                "The lake of acid." to false,
                "The large fire." to false,
                "The wolves." to true,
                "The castle walls." to false,
                "Bucket A (32 degrees)" to true,
                "Bucket B (33 degrees)" to false,
                "Bucket C (34 degrees)" to false,
                "Bucket D (35 degrees)" to false,
            )

        /** Authored arrival tiles, one step inside each room's entrance portal (Ryan-test). */
        private val ARRIVALS =
            mapOf(
                SPISHYUS to CoordGrid(2489, 4972, 0),
                TABLE to CoordGrid(2459, 4979, 0),
                KUAM to CoordGrid(2456, 4964, 0),
                TINLEY to CoordGrid(2472, 4956, 0),
                REN to CoordGrid(2440, 4956, 0),
                CHEEVERS to CoordGrid(2468, 4940, 0),
                HYNN to CoordGrid(2451, 4936, 0),
            )

        /** Beside Sir Tiffy's bench in Falador Park (he sits at 2997,3373; Ryan-test). */
        private val PARK = CoordGrid(2997, 3375, 0)

        private const val REWARD_XP = 1000.5
        private const val REWARD_COINS = 3000

        val RECRUITMENT_DRIVE =
            QuestDef(
                name = "Recruitment Drive",
                varbit = { RdVarbits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "1,000 Prayer XP",
                        "1,000 Herblore XP",
                        "1,000 Agility XP",
                        "3,000 coins",
                        "Initiate sallet",
                    ),
                scrollObj = { RdObjs.sallet },
            )
    }
}

// Every cache ref Recruitment Drive uses (re-check after cache updates).

internal object RdNpcs : NpcReferences() {
    val amik = find("sir_amik_varze")
    val tiffy = find("rd_teleporter_guy")
    val spishyus = find("rd_observer_room_1")
    val table = find("rd_observer_room_2")
    val kuam = find("rd_observer_room_3")
    val leye = find("rd_combat_npc_room_3")
    val tinley = find("rd_observer_room_4")
    val ren = find("rd_observer_room_5")
    val cheevers = find("rd_observer_room_6")
    val hynn = find("rd_observer_room_7")
}

internal object RdLocs : LocReferences() {
    /** Portals back to Falador (one per room, cache room order). */
    val entrances = (1..7).map { find("rd_portal_room${it}_entrance") }
    val exits = (1..7).map { find("rd_portal_room${it}_exit") }
    val exit_doors = (1..7).map { find("rd_room${it}_exitdoor") }

    /* Room 1: multiloc children (Pick-up), the bases tell the side apart. */
    val fox = find("rd_fox_normal")
    val chicken = find("rd_chicken_normal")
    val grain = find("rd_sack_full")
    val multi_right =
        listOf(find("rd_room2_fox_multi_right"), find("rd_room2_chicken_multi_right"), find("rd_room2_grain_multi_right"))
    val bridge_left = find("rd_bridge_left")
    val bridge_right = find("rd_bridge_right")

    /* Room 2: the twelve statue types (children of rd_statue_multi_1-12). */
    val statue_1g = find("rd_1g")
    val statue_1s = find("rd_1s")
    val statue_1b = find("rd_1b")
    val statue_2g = find("rd_2g")
    val statue_2s = find("rd_2s")
    val statue_2b = find("rd_2b")
    val statue_3g = find("rd_3g")
    val statue_3s = find("rd_3s")
    val statue_3b = find("rd_3b")
    val statue_4g = find("rd_4g")
    val statue_4s = find("rd_4s")
    val statue_4b = find("rd_4b")
    val statues
        get() =
            listOf(
                statue_1g, statue_1s, statue_1b, statue_2g, statue_2s, statue_2b,
                statue_3g, statue_3s, statue_3b, statue_4g, statue_4s, statue_4b,
            )

    /** The statue type hidden in each `rd_room_order` layout 1-12 (from the multiloc tables). */
    val missing_statue
        get() =
            listOf(
                statue_2b, statue_2s, statue_2g, statue_1b, statue_1s, statue_1g,
                statue_4g, statue_4s, statue_4b, statue_3b, statue_3s, statue_3g,
            )

    /* Room 6 */
    /** South-west bookcase (2468,4937). */
    val bookshelf_knife = find("rd_bookshelf_old_tall3")
    val bookshelf_notes = find("rd_bookshelf_old_tall2")
    val bookshelf_1 = find("rd_bookshelf_old_tall")
    val bookshelf_4 = find("rd_bookshelf_old_tall4")
    val shelves = (1..8).map { find("rd_shelves_chemicals_$it") }
    val crates = listOf(find("rd_large_crate"), find("rd_large_crates"), find("rd_small_crates"))
    val chest = find("rd_chest_closed")
    val burner = find("rd_wooden_table_bunsen_burner")
    /** Children of rd_stone_door (rd_room6_stone_door: 0 basic, 1-2 spade, 3 opened). */
    val stone_door_basic = find("rd_stone_door_basic")
    val stone_door_spade = find("rd_stone_door_spade")
    val stone_door_opened = find("rd_stone_door_opened")
    val key = find("rd_key_chained")
}

internal object RdObjs : ObjReferences() {
    val coins = find("coins")
    /** Initiate sallet. */
    val sallet = find("basic_tk_helm")

    val sword = find("steel_sword")
    val claws = find("steel_claws")
    val battleaxe = find("steel_battleaxe")
    val warhammer = find("steel_warhammer")
    val kuam_weapons
        get() = listOf(sword, claws, battleaxe, warhammer)

    val cupric_sulphate = find("rd_cupric_sulphate")
    val acetic_acid = find("rd_acetic_acid")
    val gypsum = find("rd_gypsum")
    val salt = find("rd_sodium_chloride")
    val nitrous_oxide = find("rd_nitorus_oxide")
    val liquid = find("rd_dihydrogen_monoxide")
    val tin_powder = find("rd_tin_ore_powder")
    val copper_powder = find("rd_copper_ore_powder")
    val key = find("rd_puzzleroom_key")
    val spade = find("rd_metal_spade")
    val spade_no_handle = find("rd_metal_spade_no_handle")
    val notes = find("rd_chem_book")
    val tin = find("rd_tin")
    val tin_full = find("rd_tinfull")
    val mould = find("rd_keymould")
    val mould_tin = find("rd_full_keymould_tin")
    val mould_copper = find("rd_full_keymould_copper")
    val mould_unheated = find("rd_full_keymould_unheated")
    val mould_complete = find("rd_full_keymould_complete")
    val chisel = find("rd_chisel")
    val wire = find("rd_wire")
    val knife = find("rd_knife")

    val tins
        get() = listOf(tin, tin_full, mould, mould_tin, mould_copper, mould_unheated, mould_complete)

    /** Everything a room can hand out; taken away whenever you change room or leave. */
    val test_items
        get() =
            kuam_weapons +
                tins +
                listOf(
                    cupric_sulphate, acetic_acid, gypsum, salt, nitrous_oxide, liquid, tin_powder,
                    copper_powder, key, spade, spade_no_handle, notes, chisel, wire, knife,
                )
}

internal object RdVarbits : VarBitReferences() {
    /** The quest varbit (varp recruitmentdrive bits 0-2; cs2 4024's quest list switch). */
    val main = find("rd_main")
    val room_order = find("rd_room_order")
    val room_complete = (1..7).map { find("rd_room${it}_complete") }
    val spoke_to_tiffy = find("rd_spoke_to_tiffy")

    /** Sir Ren Itchood's answer word (1-6) for this run. */
    val ren_word = find("rd_templock_1")

    /** Ms. Hynn Terprett's riddle (1-5) for this run. */
    val hynn_riddle = find("rd_templock_2")

    /** Fox, chicken, grain (index order FOX, CHICKEN, GRAIN). */
    val left = listOf(find("rd_foxleft"), find("rd_chickleft"), find("rd_grainleft"))
    val right = listOf(find("rd_foxright"), find("rd_chickright"), find("rd_grainright"))

    /** rd_got_* in order vinegar, water, copsulph, gypsum, salt, n2o, tin (ore powder), copore. */
    val got =
        listOf(
            find("rd_got_vinegar"),
            find("rd_got_water"),
            find("rd_got_copsulph"),
            find("rd_got_gypsum"),
            find("rd_got_salt"),
            find("rd_got_n2o"),
            find("rd_got_tin"),
            find("rd_got_copore"),
        )
    val spare_water = find("rd_spare_water")
    val stone_door = find("rd_room6_stone_door")
    val water_in_tin = find("rd_water_in_tin")
    val gypsum_in_tin = find("rd_gypsum_in_tin")

    /** Varbits a room shows or tracks that reset with every room and run. */
    val room_visuals: List<VarBitType>
        get() =
            left + right + got +
                listOf(room_order, spare_water, stone_door, water_in_tin, gypsum_in_tin)
}
