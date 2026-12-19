package org.rsmod.content.quests.betweenarock

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestLocU
import org.rsmod.content.quests.framework.QuestStateMigrations
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.crafting.FurnaceHooks
import org.rsmod.content.skills.mining.scripts.MiningOreOverrides
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Between a Rock... (OSRS Wiki). Cache quest varbit `dwarfrock_quest` (end state 110, the dbrow);
 * Dondakan's multi only switches to his pickaxe-less self at 110, so the stages are ours:
 * - 10 Dondakan wants to know more about his rock; the Keldagrim librarian points at the engineer.
 * - 20 the Dwarven Engineer (Keldagrim palace) sends you to Rolad at the Ice Mountain camp.
 * - 30 Rolad lost his three book pages in the Dwarven Mine: scorpions (page 1), the mine carts (page
 *   2), any rock mined there (page 3). 40 he rebinds the book (Dwarven lore); 50 read it.
 * - 60 Dondakan has tried every hard metal; show him gold (ore or bar: `dwarfrock_gold_cannonball`),
 *   then make a golden cannonball (gold bar on a furnace with an ammo mould) and give it to him.
 *   70 it went through the rock (`dwarfrock_fired_gold_cannonball`): he wants to shoot you in.
 * - 80 the schematics (Dondakan's, the engineer's, Khorvak's in the White Wolf Mountain tunnel for a
 *   dwarven stout or a rant, and the base schematic torn from the book's last page) and a gold
 *   helmet (3 gold bars on an anvil, 50 Smithing). 90 schematics assembled; fired into the rock
 *   (RockMine: 8 minutes, the Arzinian Avatar). 100 avatar defeated; Dondakan's reward: 5,000
 *   Defence, Mining and Smithing XP, a rune pickaxe, and the mine (110).
 *
 * Simplified: the schematic overlay puzzle (no interface position/rotation API yet): Assemble with
 * all four pieces assembles them; page drops are 1/4 (scorpions), 1/3 (carts) and the next rock
 * mined in the Dwarven Mine (any rock, not just clay/copper/tin/iron); loose pages are handed in
 * as they are (no page-on-page combining); Dondakan's boots haggling ends before the price prompt.
 */
class BetweenARock
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(BetweenARock::class.java, "between_a_rock") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Dondakan the Dwarf" to RockNpcs.dondakans.first(),
            "Rolad" to RockNpcs.rolad,
            "Dwarven Engineer" to RockNpcs.engineer,
            "Khorvak, a dwarven engineer" to RockNpcs.khorvak,
            "Librarian" to RockNpcs.librarian,
            "Arzinian Being of Bordanzan" to RockNpcs.being,
        )
    }

    override fun ScriptContext.startup() {
        QuestStateMigrations.register(BETWEEN_A_ROCK, bit = 4, OLD_TO_REAL) { player, _ -> keepCannonball(player) }
        JournalStages.register(BETWEEN_A_ROCK) { journalStep(it) }
        // Authored (not Wiki): its step here still asks for the cannonball you've already fired.
        JournalStages.registerExtra(BETWEEN_A_ROCK) { if (it.rockState == FIRED) listOf(FIRED_JOURNAL) else emptyList() }
        with(QuestTalk) {
            for (don in RockNpcs.dondakans) {
                register(npcTypes, don, BETWEEN_A_ROCK, wants = { true }) { talkDondakan(it) }
            }
            register(npcTypes, RockNpcs.librarian, BETWEEN_A_ROCK, wants = { player.rockState >= STARTED }) {
                talkLibrarian(it)
            }
            register(npcTypes, RockNpcs.engineer, BETWEEN_A_ROCK, wants = { player.rockState in STARTED until COMPLETE }) {
                talkEngineer(it)
            }
            register(npcTypes, RockNpcs.rolad, BETWEEN_A_ROCK, wants = { player.rockState in ROLAD until COMPLETE }) {
                talkRolad(it)
            }
            register(npcTypes, RockNpcs.khorvak, BETWEEN_A_ROCK, wants = { player.rockState in SCHEMATICS until COMPLETE }) {
                talkKhorvak(it)
            }
        }
        for (don in RockNpcs.dondakans) onOpNpcU(don) { usedOnDondakan(it.npc, it.objType) }
        onOpNpcU(RockNpcs.khorvak, RockObjs.dwarven_stout) { stoutOnKhorvak(it.npc) }

        onHeldOpLabel(objTypes, RockObjs.book, "Read") { readBook() }
        for (piece in RockObjs.schematics) onHeldOpLabel(objTypes, piece, "Assemble") { assemble() }

        onLocOpLabel(locTypes, RockLocs.book_cart, "Search") { searchCart() }
        onEvent<NpcKilledEvent> { scorpionKilled(this) }
        MiningOreOverrides.register { player, rock -> minedInDwarvenMine(player, rock) }

        FurnaceHooks.register { access, used -> access.goldOnFurnace(used) }
        bindHelmetAnvils()
    }

    /** An old 70 was the whole cannonball part: past the shot it stays 70, else 60 with the gold seen. */
    private fun keepCannonball(player: Player) {
        if (player.rockBit(RockVarBits.fired_gold_cannonball) == 1) {
            player.setQuestState(BETWEEN_A_ROCK, FIRED)
        } else {
            player.setRockBit(RockVarBits.gold_cannonball, 1)
        }
    }

    /** Quest Helper's 60 is three journal steps: gold on Dondakan, the cannonball, and using it on him. */
    private fun journalStep(player: Player): Int? =
        when {
            player.rockState != GOLD -> null
            RockObjs.gold_cannonball in player.inv -> 12
            player.sawGold -> 11
            else -> 10
        }

    /** Dondakan has been shown gold, so the furnace makes the cannonball. */
    private val Player.sawGold: Boolean
        get() = rockState > GOLD || rockBit(RockVarBits.gold_cannonball) == 1

    private val ProtectedAccess.state: Int
        get() = player.rockState

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(BETWEEN_A_ROCK, value)
    }

    private fun ProtectedAccess.give(obj: ObjType) {
        player.invAddOrDrop(objRepo, obj)
    }

    private suspend fun ProtectedAccess.runNodes(npc: Npc?, nodes: List<Node>, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        }
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) {
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /** Hooks for the transcript's "room in inventory / inventory full" schematic hand-outs. */
    private fun ProtectedAccess.handOut(obj: ObjType, after: () -> Unit = {}): SimpleQuestHooks {
        val room = inv.freeSpace() > 0
        val giveIt: suspend () -> Unit = {
            give(obj)
            after()
        }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has room in their inventory:" to { room },
                    "If the player's inventory is full:" to { !room },
                    "With a full inventory:" to { !room },
                    "With open inventory space:" to { room },
                    "Without room in the inventory:" to { !room },
                ),
            actions = mapOf("" to giveIt),
            boxes =
                mapOf(
                    "You have no space in your inventory and drop the schematic on the ground." to { giveIt(); false },
                    "You can't carry the schematic and drop it on the ground." to { giveIt(); false },
                ),
        )
    }

    /* Dondakan */

    private suspend fun ProtectedAccess.talkDondakan(npc: Npc) {
        when (state) {
            0 -> startQuest(npc)
            STARTED,
            ROLAD -> section(npc, "Talking to Dondakan after accepting the quest")
            PAGES,
            BOOK -> section(npc, "Talking to Dondakan after learning about the book")
            READ -> {
                section(npc, "Returning to Dondakan")
                setState(GOLD)
            }
            GOLD ->
                when {
                    carries(RockObjs.gold_cannonball) -> cannonballOnDondakan(npc)
                    player.sawGold -> section(npc, "Using a gold ore/bar on Dondakan again")
                    else -> section(npc, "Returning to Dondakan")
                }
            FIRED -> resumeFiring(npc)
            SCHEMATICS,
            ASSEMBLED -> schematicsTalk(npc)
            DEFEATED -> finish(npc)
            else -> postQuest(npc)
        }
    }

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        if (!player.isQuestComplete(DWARF_CANNON) || !player.isQuestComplete(FISHING_CONTEST)) {
            // Authored (not Wiki): the quest needs Dwarf Cannon and Fishing Contest.
            startDialogue(npc) { chatNpc(neutral, "What? Speak up! I'm busy firing at my rock!") }
            mes("You need to complete Dwarf Cannon and Fishing Contest to start Between a Rock....")
            return
        }
        var start = false
        section(npc, "An unbreakable rock... or stone", SimpleQuestHooks(options = mapOf("Yes." to { start = true })))
        if (start) setState(STARTED)
    }

    private suspend fun ProtectedAccess.usedOnDondakan(npc: Npc, obj: ObjType) {
        when {
            obj.id == RockObjs.gold_cannonball.id && state == GOLD -> cannonballOnDondakan(npc)
            // A second ball after the shot: he goes on from the first one, and you keep this one.
            obj.id == RockObjs.gold_cannonball.id && state == FIRED -> resumeFiring(npc)
            obj.id == RockObjs.perfect_gold_bar.id || obj.id == RockObjs.perfect_gold_ore.id ->
                section(npc, "Using 'perfect' gold on Dondakan")
            obj.id == RockObjs.gold_ore.id || obj.id == RockObjs.gold_bar.id ->
                when {
                    state == GOLD && !player.sawGold -> {
                        section(npc, "Using gold ore/bar on Dondakan")
                        player.setRockBit(RockVarBits.gold_cannonball, 1)
                    }
                    state in GOLD until COMPLETE -> section(npc, "Using a gold ore/bar on Dondakan again")
                    else -> section(npc, "Using random items on Dondakan")
                }
            RockObjs.tried.any { it.id == obj.id } && state >= READ -> section(npc, "Using different metal ores/bars on Dondakan")
            else -> section(npc, "Using random items on Dondakan")
        }
    }

    /** The talk from the shot to the schematics; [fire] is the choice that fires the ball, while there is one. */
    private fun shotHooks(access: ProtectedAccess, fire: Map<String, suspend () -> Unit> = emptyMap()): SimpleQuestHooks {
        val base = access.handOut(RockObjs.schematic_dondakan)
        val shootMe: suspend () -> Unit = { access.setState(SCHEMATICS) }
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has room in their inventory:" to { base.condition("If the player has room in their inventory:") },
                    "If the player's inventory is full:" to { base.condition("If the player's inventory is full:") },
                ),
            options = fire + ("I can't argue with that, shoot me in!" to shootMe),
            actions = mapOf("" to { access.give(RockObjs.schematic_dondakan) }),
            boxes =
                mapOf(
                    "You have no space in your inventory and drop the schematic on the ground." to {
                        access.give(RockObjs.schematic_dondakan)
                        false
                    }
                ),
        )
    }

    private suspend fun ProtectedAccess.cannonballOnDondakan(npc: Npc) {
        val fire: suspend () -> Unit = {
            if (invDel(inv, RockObjs.gold_cannonball, 1).success) {
                player.setRockBit(RockVarBits.fired_gold_cannonball, 1)
                setState(FIRED)
            }
        }
        val hooks = shotHooks(this, mapOf("Yes, I'm sure this will crack open the rock." to fire))
        section(npc, "Using the golden cannonball on Dondakan", hooks)
    }

    /** The golden cannonball went through already but the player walked off before agreeing. */
    private suspend fun ProtectedAccess.resumeFiring(npc: Npc) {
        val nodes =
            dialogue.section("Using the golden cannonball on Dondakan").option("Yes, I'm sure this will crack open the rock.")
        val rest = nodes.dropWhile { it !is Node.Select }
        runNodes(npc, rest, shotHooks(this))
    }

    private fun ProtectedAccess.allPieces(): Boolean = RockObjs.schematics.all { carries(it) }

    private fun ProtectedAccess.helmetWorn(): Boolean = RockObjs.helmet in player.worn

    private fun ProtectedAccess.hasHelmet(): Boolean = helmetWorn() || carries(RockObjs.helmet)

    private suspend fun ProtectedAccess.schematicsTalk(npc: Npc) {
        val assembled = player.rockBit(RockVarBits.schematics_solved) == 1
        if (assembled && player.rockBit(RockVarBits.inside_visited) == 1) {
            againTalk(npc)
            return
        }
        val returning = dialogue.section("Returning to Dondakan (2)")
        val anyPiece = RockObjs.schematics.any { carries(it) }
        when {
            assembled && helmetWorn() -> fireWhenReady(npc, returning)
            assembled && carries(RockObjs.helmet) ->
                runNodes(npc, returning.cond("With an unequipped golden helmet and assembled schematics:"))
            assembled -> runNodes(npc, returning.cond("If schematics have been assembled but without the golden helmet in inventory:"))
            allPieces() && hasHelmet() ->
                runNodes(npc, returning.cond("If you have all the schematics but have not assembled them yet and have a golden helmet:"))
            // The Wiki's first branch is mis-indented: its lines hang under this stray player line.
            allPieces() -> runNodes(npc, listOf(returning.line("I think I have all the different parts of the schematics...")))
            hasHelmet() && !carries(RockObjs.schematic_dondakan) && anyPiece -> {
                // Only the full-inventory drop is in the transcript; with room the copy goes in the pack.
                val room = inv.freeSpace() > 0
                runNodes(npc, returning.cond("With a golden helmet and missing Dondakan's schematic:"), handOut(RockObjs.schematic_dondakan))
                if (room) give(RockObjs.schematic_dondakan)
            }
            hasHelmet() && anyPiece -> runNodes(npc, returning.cond("With a golden helmet and missing any other schematic:"))
            hasHelmet() -> runNodes(npc, returning.cond("If you have the golden helmet but without the schematics in inventory:"))
            else -> {
                val lost = !carries(RockObjs.schematic_dondakan)
                val hooks = handOut(RockObjs.schematic_dondakan)
                val withLost =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player lost the schematic given by Dondakan:" to { lost },
                                "If the player has room in their inventory:" to {
                                    hooks.condition("If the player has room in their inventory:")
                                },
                                "If the player's inventory is full:" to { hooks.condition("If the player's inventory is full:") },
                            ),
                        actions = mapOf("" to { give(RockObjs.schematic_dondakan) }),
                        boxes =
                            mapOf(
                                "You have no space in your inventory and drop the schematic on the ground." to {
                                    give(RockObjs.schematic_dondakan)
                                    false
                                }
                            ),
                    )
                section(npc, "Talking to Dondakan", withLost)
            }
        }
    }

    /** "You may fire when ready!" - the first trip, with the Wiki's launch lines. */
    private suspend fun ProtectedAccess.fireWhenReady(npc: Npc, returning: List<Node>) {
        val branch = returning.cond("With an equipped golden helmet and assembled schematics:")
        val ready = branch.option("You may fire when ready!")
        val again = branch.option("Ready as I'll ever be.")
        val later = branch.option("Err... maybe another time.")
        var fire = false
        startDialogue(npc) {
            val runner = QuestDialogueRunner(SimpleQuestHooks(), speakers)
            runner.run(this, branch.filterIsInstance<Node.Line>())
            val picked =
                choice3(
                    "You may fire when ready!",
                    0,
                    "Ready as I'll ever be.",
                    1,
                    "Err... maybe another time.",
                    2,
                )
            when (picked) {
                0 -> {
                    runner.run(this, ready.filterIsInstance<Node.Line>())
                    fire = true
                }
                1 -> {
                    runner.run(this, again.filterIsInstance<Node.Line>())
                    fire = true
                }
                else -> runner.run(this, later)
            }
        }
        if (!fire) return
        // The launch: Dondakan's lines, then the landing inside the rock (the Being's voice).
        val launch = ready.cond("Otherwise:")
        val landingAt = launch.indexOfFirst { it is Node.Line && it.text == "Where... where am I?" }
        runNodes(npc, launch.take(landingAt))
        fireIntoRock(collision, timed = true)
        runNodes(null, launch.drop(landingAt))
    }

    /** After the first trip: "So, tell me! What did you see inside!" */
    private suspend fun ProtectedAccess.againTalk(npc: Npc) {
        var fire = false
        val worn = helmetWorn()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("If not wearing the golden helmet:" to { !worn }, "If wearing the golden helmet:" to { worn }),
                options = mapOf("Ready as I'll ever be." to { fire = worn }),
            )
        section(npc, "Talking to Dondakan after being shot into the mine", hooks)
        if (fire) fireIntoRock(collision, timed = true)
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        val full = inv.freeSpace() == 0
        section(
            npc,
            "Finishing up",
            SimpleQuestHooks(conditions = mapOf("If your inventory is full:" to { full })),
        )
        give(RockObjs.rune_pickaxe)
        val xp = REWARD_XP_TENTHS / 10.0
        statAdvance(stats.defence, xp * xpMods.get(player, stats.defence))
        statAdvance(stats.mining, xp * xpMods.get(player, stats.mining))
        statAdvance(stats.smithing, xp * xpMods.get(player, stats.smithing))
        completeQuest(BETWEEN_A_ROCK)
    }

    private suspend fun ProtectedAccess.postQuest(npc: Npc) {
        var fire = false
        val worn = helmetWorn()
        val boots = RockObjs.granite_boots in player.worn
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is not wearing the gold helmet:" to { !worn },
                        "If the player is wearing the gold helmet:" to { worn },
                        "If the player is not wearing granite boots:" to { !boots },
                        "If the player is wearing granite boots:" to { boots },
                    ),
                options = mapOf("Can you shoot me into the rock again?" to { fire = worn }),
            )
        section(npc, "Dondakan", hooks)
        if (fire) fireIntoRock(collision, timed = false)
    }

    /* Keldagrim: the librarian and the engineer */

    private suspend fun ProtectedAccess.talkLibrarian(npc: Npc) {
        section(npc, if (state >= COMPLETE) "Hugi the Librarian" else "Knowledge of rocks")
    }

    private suspend fun ProtectedAccess.talkEngineer(npc: Npc) {
        when {
            state < SCHEMATICS -> {
                section(npc, "Engineer, I need your attention")
                player.setRockBit(RockVarBits.met_engineer, 1)
                if (state == STARTED) setState(ROLAD)
            }
            player.rockFlag(RockFlags.ENGINEER_GAVE) ->
                section(npc, "Talking to the Dwarven Engineer again with the schematic")
            else -> {
                val hooks = handOut(RockObjs.schematic_engineer) { player.setRockFlag(RockFlags.ENGINEER_GAVE) }
                section(npc, "Talking to the Dwarven Engineer", hooks)
            }
        }
    }

    /* Rolad */

    private fun ProtectedAccess.pagesHeld(): Int =
        invTotal(inv, RockObjs.page1) + invTotal(inv, RockObjs.page2) + invTotal(inv, RockObjs.page3) +
            2 * invTotal(inv, RockObjs.pages2) + 3 * invTotal(inv, RockObjs.pages3)

    private suspend fun ProtectedAccess.talkRolad(npc: Npc) {
        when {
            state == ROLAD -> {
                section(npc, "Rolad the scholar")
                setState(PAGES)
            }
            state == PAGES -> roladPages(npc)
            state == BOOK ->
                if (carries(RockObjs.book)) {
                    section(npc, "Talking to Rolad before reading the book")
                } else {
                    section(npc, "If the player loses the book before reading it")
                    give(RockObjs.book)
                }
            state < SCHEMATICS -> section(npc, "Talking to Rolad after reading the book")
            player.rockBit(RockVarBits.rolad_schematics_heardof) == 0 -> {
                section(npc, "Back to Rolad")
                player.setRockBit(RockVarBits.rolad_schematics_heardof, 1)
            }
            player.rockFlag(RockFlags.BASE_TORN) -> section(npc, "Talking to Rolad after finding the schematic")
            !carries(RockObjs.book) -> {
                section(npc, "Talking to Rolad while having lost the dwarven lore book")
                give(RockObjs.book)
            }
            else -> section(npc, "Talking to Rolad again (2)")
        }
    }

    private suspend fun ProtectedAccess.roladPages(npc: Npc) {
        val held = pagesHeld()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player is yet to find any pages:" to { held == 0 },
                        "If the player has found only one page:" to { held == 1 },
                        "If the player has found only two pages:" to { held == 2 },
                        "If the player has found all of the pages:" to { held >= PAGES_NEEDED },
                    ),
                actions =
                    mapOf(
                        "Player hands over the pages to Rolad." to {
                            for (page in listOf(RockObjs.page1, RockObjs.page2, RockObjs.page3, RockObjs.pages2, RockObjs.pages3)) {
                                val count = invTotal(inv, page)
                                if (count > 0) invDel(inv, page, count)
                            }
                            give(RockObjs.book)
                            // Saved with the hand-in (closing the chat after it lost the state).
                            setState(BOOK)
                        }
                    ),
            )
        section(npc, "Talking to Rolad again", hooks)
    }

    /* Khorvak */

    private suspend fun ProtectedAccess.talkKhorvak(npc: Npc) {
        if (player.rockFlag(RockFlags.KHORVAK_GAVE)) {
            section(npc, "Talking to Khorvak after receiving his schematic")
            return
        }
        val hooks = handOut(RockObjs.schematic_khorvak) { player.setRockFlag(RockFlags.KHORVAK_GAVE) }
        section(npc, "Talking to Khorvak", hooks)
    }

    private suspend fun ProtectedAccess.stoutOnKhorvak(npc: Npc) {
        if (state !in SCHEMATICS until COMPLETE || player.rockFlag(RockFlags.KHORVAK_GAVE)) {
            talkKhorvakOrNothing(npc)
            return
        }
        if (!invDel(inv, RockObjs.dwarven_stout, 1).success) return
        val hooks = handOut(RockObjs.schematic_khorvak) { player.setRockFlag(RockFlags.KHORVAK_GAVE) }
        section(npc, "Using a dwarven stout on Khorvak", hooks)
    }

    private suspend fun ProtectedAccess.talkKhorvakOrNothing(npc: Npc) {
        if (player.rockFlag(RockFlags.KHORVAK_GAVE)) section(npc, "Talking to Khorvak after receiving his schematic")
    }

    /* The book and the schematics */

    private suspend fun ProtectedAccess.readBook() {
        when {
            state == BOOK -> {
                section(null, "After reading the book")
                player.setRockFlag(RockFlags.BOOK_READ)
                setState(READ)
            }
            state >= SCHEMATICS && !player.rockFlag(RockFlags.BASE_TORN) -> {
                var tear = false
                val hooks =
                    SimpleQuestHooks(
                        // The page replaces the book in its slot, so there's always room.
                        conditions =
                            mapOf(
                                "If the player has room in their inventory:" to { true },
                                "If the player's inventory is full:" to { false },
                            ),
                        options = mapOf("Yes." to { tear = true }),
                    )
                section(null, "Reading the dwarven lore book", hooks)
                if (tear && invReplace(inv, RockObjs.book, 1, RockObjs.base_schematic).success) {
                    player.setRockFlag(RockFlags.BASE_TORN)
                }
            }
            // Authored (not Wiki): rereading the book.
            else -> mes("You leaf through the old dwarven lore book once more, careful not to tear the pages.")
        }
    }

    private fun ProtectedAccess.assemble() {
        if (state < SCHEMATICS || player.rockBit(RockVarBits.schematics_solved) == 1) {
            mes("These pieces don't make any sense on their own.") // Authored (not Wiki).
            return
        }
        if (!allPieces()) {
            // Authored (not Wiki): the overlays need every part.
            mes("You can't make any sense of the schematics. There must be other parts somewhere.")
            return
        }
        for (piece in RockObjs.schematics) invDel(inv, piece, 1)
        invAdd(inv, RockObjs.schematic_assembled)
        player.setRockBit(RockVarBits.schematics_solved, 1)
        setState(ASSEMBLED)
        // Wiki walkthrough: the line the puzzle shows once every overlay is in place.
        mes("That's it! It all makes sense now! If you were a dwarf, that is...")
    }

    /* Rolad's pages */

    private suspend fun ProtectedAccess.searchCart() {
        if (state != PAGES || player.rockFlag(RockFlags.PAGE2) || random.of(0, 2) != 0) {
            mes("You search the mine cart but find nothing of interest.") // Authored (not Wiki).
            return
        }
        val full = inv.freeSpace() == 0
        give(RockObjs.page2)
        player.setRockFlag(RockFlags.PAGE2)
        mesbox(
            if (full) {
                "At the bottom of the cart you find a missing page of Rolad's book! Unfortunately, you can't carry it and are forced to drop it on the ground."
            } else {
                "At the bottom of the cart you find a missing page of Rolad's book!"
            }
        )
        allPagesNote(player)
    }

    private fun scorpionKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != RockNpcs.scorpion.id) return
        val player = event.hero
        if (player.rockState != PAGES || player.rockFlag(RockFlags.PAGE1)) return
        if (!event.npc.coords.inDwarvenMine() || random.of(0, 3) != 0) return
        val full = player.inv.freeSpace() == 0
        player.invAddOrDrop(objRepo, RockObjs.page1, coords = event.npc.coords)
        player.setRockFlag(RockFlags.PAGE1)
        player.mes("You turn over the corpse of the scorpion and find a missing page of Rolad's book!")
        if (full) player.mes("Unfortunately, you can't carry it and are forced to drop it on the ground.")
        allPagesNote(player)
    }

    /**
     * Page 3 comes from the next rock mined in the Dwarven Mine: the ore override hands out the page
     * as that rock's product; once it's in the pack the flag is set and the Wiki line shown.
     */
    private fun minedInDwarvenMine(player: Player, rock: CoordGrid): ObjType? {
        if (player.rockState != PAGES || player.rockFlag(RockFlags.PAGE3) || !rock.inDwarvenMine()) return null
        if (RockObjs.page3 in player.inv) {
            player.setRockFlag(RockFlags.PAGE3)
            player.mes("You see something lying just behind the rock you just mined... it's a missing page of Rolad's book!")
            allPagesNote(player)
            return null
        }
        return RockObjs.page3
    }

    private fun allPagesNote(player: Player) {
        val all = RockFlags.PAGE1 or RockFlags.PAGE2 or RockFlags.PAGE3
        if ((player.vars[RockVarps.progress] and all) == all) {
            player.mes("You've found all three of Rolad's missing pages. Return them to him so he can put them back in his book.")
        }
    }

    /* The golden cannonball (FurnaceHooks) and the gold helmet (anvils) */

    private suspend fun ProtectedAccess.goldOnFurnace(used: ObjType): Boolean {
        if (used.id != RockObjs.gold_bar.id || !player.sawGold) return false
        if (!carries(RockObjs.ammo_mould) && !carries(RockObjs.double_ammo_mould)) return false
        var crafting = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("No." to { crafting = true }),
                // The bar becomes the ball as the last box shows (the runner shows the text).
                boxes =
                    mapOf(
                        "You make one beautiful golden cannonball." to {
                            invReplace(inv, RockObjs.gold_bar, 1, RockObjs.gold_cannonball)
                            false
                        }
                    ),
            )
        section(null, "Using gold bar on a furnace with an ammo mould", hooks)
        return !crafting
    }

    private fun ScriptContext.bindHelmetAnvils() {
        // The anvils Smithing binds (by name, with a "Smith" op), minus the barbarian ones.
        for (type in locTypes.values) {
            if (!type.name.contains("anvil", ignoreCase = true)) continue
            if (type.name.equals("Barbarian anvil", ignoreCase = true)) continue
            if (type.op.none { it.equals("Smith", ignoreCase = true) }) continue
            // Shared with Legends' Quest's gold bowl (QuestLocU skips keys Smithing etc. claimed).
            with(QuestLocU) { register(type, RockObjs.gold_bar, wants = { state in SCHEMATICS until COMPLETE }) { smithHelmet() } }
        }
    }

    private fun ProtectedAccess.smithHelmet() {
        if (state < SCHEMATICS) {
            // Authored (not Wiki): gold is too soft to smith on an anvil.
            mes("Gold is far too soft to work on an anvil.")
            return
        }
        when {
            stat(stats.smithing) < HELMET_LEVEL -> mes("You need a Smithing level of $HELMET_LEVEL to make a gold helmet.")
            !player.hasTool(RockObjs.hammer) -> mes("You need a hammer to work the metal with.")
            !carries(RockObjs.gold_bar, HELMET_BARS) -> mes("You need $HELMET_BARS gold bars to make a gold helmet.")
            else -> {
                invDel(inv, RockObjs.gold_bar, HELMET_BARS)
                invAdd(inv, RockObjs.helmet)
                statAdvance(stats.smithing, HELMET_XP * xpMods.get(player, stats.smithing))
                mes("You hammer the gold bars into a solid gold helmet.") // Authored (not Wiki).
                // Wilderness Medium: "Smith a Golden helmet in the Resource Area."
                val c = player.coords
                if (c.level == 0 && c.x in RESOURCE_AREA_X && c.z in RESOURCE_AREA_Z) {
                    diaries.complete(player, DiaryTask.WildernessGoldHelmet)
                }
            }
        }
    }

    companion object {
        /** The Wilderness Resource Area's walls (Wiki map, ~3174-3196 x 3923-3945). */
        val RESOURCE_AREA_X = 3174..3196
        val RESOURCE_AREA_Z = 3923..3945
        const val STARTED = 10
        const val ROLAD = 20
        const val PAGES = 30
        const val BOOK = 40
        const val READ = 50
        const val GOLD = 60
        const val FIRED = 70
        private const val FIRED_JOURNAL =
            "<col=000080>The golden cannon ball is fired: talk to <col=800000>Dondakan</col> again.</col>"
        const val SCHEMATICS = 80
        const val ASSEMBLED = 90
        const val DEFEATED = 100
        const val COMPLETE = 110

        /** Until 2026-12-18 gold on Dondakan saved 70; see `keepCannonball` for the two cases. */
        internal val OLD_TO_REAL = mapOf(70 to GOLD)

        private const val PAGES_NEEDED = 3
        private const val HELMET_LEVEL = 50
        private const val HELMET_BARS = 3
        private const val HELMET_XP = 30.0 // Wiki Gold helmet: 30 Smithing xp.

        /** dbrow quest_betweenarock stat_xp_awarded (tenths): 50000 each. */
        private const val REWARD_XP_TENTHS = 50000

        val BETWEEN_A_ROCK =
            QuestDef(
                name = "Between a Rock...",
                varbit = { RockVarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf("5,000 Defence XP", "5,000 Mining XP", "5,000 Smithing XP", "A rune pickaxe", "Access to the Arzinian Mine"),
                scrollObj = { RockObjs.helmet },
            )
    }
}
