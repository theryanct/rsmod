package org.rsmod.content.quests.giantdwarf

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.BETWEEN_A_ROCK
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.isQuestStarted
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Giant Dwarf's story npcs: the docks boatman (the start and the crash), Commander Veldaban,
 * Blasidar the sculptor, Riki his model, and the Consortium meeting at the end. The stage map is
 * on [GdStages]; the king's items are [GiantDwarfItems], the companies [GiantDwarfConsortium].
 */
class GiantDwarf
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GiantDwarf::class.java, "giant_dwarf") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            // Both multis spawn as their base (no ops): forward Talk-to to the visible child.
            forwardBase(npcTypes, GdNpcs.boatman_mines, GdNpcs.boatman_prequest)
            register(npcTypes, GdNpcs.boatman_prequest, GIANT_DWARF, wants = { player.gdState == 0 }) {
                talkBoatman(it)
            }
            register(npcTypes, GdNpcs.veldaban, GIANT_DWARF, wants = { player.gdState in GdStages.ARRIVED until GdStages.COMPLETE }) {
                talkVeldaban(it)
            }
            register(npcTypes, GdNpcs.blasidar, GIANT_DWARF, wants = { player.gdState in GdStages.STARTED until GdStages.COMPLETE }) {
                talkBlasidar(it)
            }
            forwardBase(npcTypes, GdNpcs.riki_multi, GdNpcs.riki)
            register(npcTypes, GdNpcs.riki, GIANT_DWARF, wants = { player.gdState < GdStages.COMPLETE }) { talkRiki(it) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.gdState

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(GIANT_DWARF, value)
    }

    private fun section(title: String): List<Node> = dialogue.section(title)

    /* The boatman and the crash */

    private suspend fun ProtectedAccess.talkBoatman(npc: Npc) {
        var start = false
        // The skip/play menu only exists in Leagues: run straight on (the scene comes after).
        val nodes =
            section("Talking to Dwarven Boatman").prepared(random, exclude = { it.isCutsceneMenu() })
        val hooks = SimpleQuestHooks(options = mapOf("Yes." to { start = true }))
        runGd(npc, nodes, hooks)
        if (start) crash()
    }

    private fun Node.isCutsceneMenu(): Boolean =
        (this is Node.Select && title == "Select an option") ||
            (this is Node.Option && (label == "Skip Cutscene" || label == "Play Cutscene")) ||
            (this is Node.Action && tag.startsWith("Note:"))

    private suspend fun ProtectedAccess.crash() {
        setState(GdStages.ARRIVED)
        player.setGdBit(GdVarBits.statue_invis, 1)
        val scene = dialogue.branch("Talking to Dwarven Boatman", "Play Cutscene")
        runGd(null, scene.between(null, "Halt!"))
        // Authored (not Wiki): the scene is a cutscene in OSRS.
        mes("The boat smashes into the statue of King Alvis!")
        telejump(collision.nearestWalkable(BLACK_GUARD_HQ))
        delay(1)
        runGd(null, scene.between("Halt!", "Identify yourself, human!"))
        veldabanIntro(null)
    }

    /* Commander Veldaban */

    private suspend fun ProtectedAccess.talkVeldaban(npc: Npc) {
        when (state) {
            GdStages.ARRIVED -> veldabanIntro(npc)
            GdStages.VOUCHED -> meetingOffer(npc)
            else -> runGd(npc, section("Talking to Veldaban again after agreeing to help"))
        }
    }

    private suspend fun ProtectedAccess.veldabanIntro(npc: Npc?) {
        val scene = dialogue.branch("Talking to Dwarven Boatman", "Play Cutscene")
        val rockDone = player.isQuestComplete(BETWEEN_A_ROCK)
        val rockStarted = player.isQuestStarted(BETWEEN_A_ROCK)
        var agreed = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has completed Between a Rock...:" to { rockDone },
                        "If the player has started Between a Rock...:" to { rockStarted && !rockDone },
                        "If the player has not started Between a Rock...:" to { !rockStarted },
                    ),
                options = mapOf("Yes, I will do this." to { agreed = true }),
            )
        player.setGdBit(GdVarBits.veldaban_introduced, 1)
        runGd(npc, scene.between("Identify yourself, human!").prepared(random), hooks)
        if (agreed && state == GdStages.ARRIVED) setState(GdStages.STARTED)
    }

    private suspend fun ProtectedAccess.meetingOffer(npc: Npc) {
        var watch = false
        var minutes = false
        val company = companyName()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If all sixteen cutscene rooms are occupied:" to { false },
                        "If a cutscene room is available:" to { true },
                    ),
                options =
                    mapOf(
                        "I want to see the meeting." to { watch = true },
                        "On second thought, I can spare a few minutes to attend." to { watch = true },
                        "I just have a lot of smithing to do today, I can't attend." to { minutes = true },
                    ),
                rewrites = { it.replace("[company name]", company) },
            )
        runGd(npc, section("Talking to Commander Veldaban").prepared(random), hooks)
        when {
            watch -> {
                meeting(npc)
                finish(notes = false)
            }
            minutes -> finish(notes = true)
        }
    }

    private suspend fun ProtectedAccess.meeting(npc: Npc) {
        val rockDone = player.isQuestComplete(BETWEEN_A_ROCK)
        val company = companyName()
        val deserves =
            if (player.appearance.bodyType == constants.bodytype_a) "He deserves" else "She deserves"
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not completed Between a Rock...:" to { !rockDone },
                        "If the player has completed Between a Rock...:" to { rockDone },
                    ),
                rewrites = {
                    it.replace("[chosen company name]", company)
                        .replace("[He deserves/She deserves/They deserve]", deserves)
                },
            )
        runGd(npc, section("The Consortium Meeting"), hooks)
    }

    private fun ProtectedAccess.companyName(): String =
        GD_COMPANIES.getOrElse(player.gdBit(GdVarBits.current_company) - 1) { GD_COMPANIES[0] }

    private fun ProtectedAccess.finish(notes: Boolean) {
        val company = player.gdBit(GdVarBits.current_company).takeIf { it in 1..GD_COMPANIES.size } ?: 1
        player.setGdBit(GdVarBits.original_company, company)
        player.setGdBit(GdVarBits.statue_invis, 0)
        if (notes) invAddOrDrop(objRepo, GdObjs.meeting_notes)
        statAdvance(stats.mining, MAJOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.mining))
        statAdvance(stats.smithing, MAJOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.smithing))
        statAdvance(stats.crafting, MAJOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.crafting))
        statAdvance(stats.magic, MINOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.magic))
        statAdvance(stats.thieving, MINOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.thieving))
        statAdvance(stats.firemaking, MINOR_XP_TENTHS / 10.0 * xpMods.get(player, stats.firemaking))
        completeQuest(GIANT_DWARF)
    }

    /* Blasidar the sculptor */

    private suspend fun ProtectedAccess.talkBlasidar(npc: Npc) {
        when (state) {
            GdStages.STARTED -> blasidarIntro(npc)
            GdStages.SCULPTOR -> blasidarItems(npc)
            GdStages.ITEMS_GIVEN -> {
                runGd(npc, section("Talking to Blasidar the sculptor after giving the items to Riki"))
                setState(GdStages.HEAD)
            }
            else -> runGd(npc, section("Talking to Blasidar the sculptor again"))
        }
    }

    private suspend fun ProtectedAccess.blasidarIntro(npc: Npc) {
        var agreed = false
        val hooks = SimpleQuestHooks(options = mapOf("Yes, I will do this." to { agreed = true }))
        val main = section("Talking to Blasidar the sculptor")
        val nodes =
            if (player.gdBit(GdVarBits.sculptor_introduced) == 0) {
                main
            } else {
                // "Continues above from after 'So what did you need doing?'"
                section("Talking to Blasidar after declining to help").filter { it is Node.Line } +
                    main.between(BLASIDAR_RESUME)
            }
        player.setGdBit(GdVarBits.sculptor_introduced, 1)
        runGd(npc, nodes, hooks)
        if (agreed && state == GdStages.STARTED) setState(GdStages.SCULPTOR)
    }

    private suspend fun ProtectedAccess.blasidarItems(npc: Npc) {
        pairBoots()
        val model = player.gdBit(GdVarBits.model_state)
        val bootsGiven = model and GdModel.BOOTS != 0
        val clothesGiven = model and GdModel.CLOTHES != 0
        val axeGiven = model and GdModel.AXE != 0
        val bootsHeld = carries(GdObjs.boots)
        val oneBoot = carries(GdObjs.left_boot) || carries(GdObjs.right_boot)
        val bootsDone = bootsHeld || bootsGiven
        val clothesHeld = carries(GdObjs.clothes)
        val axeNew = carries(GdObjs.axe_new)
        val axeOther = GdObjs.axes.any { it != GdObjs.axe_new && carries(it) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has not finished getting boots:" to { !bootsDone && !oneBoot },
                        "If the player only has one boot:" to { !bootsDone && oneBoot },
                        "If the player has exquisite boots in their inventory:" to { bootsHeld },
                        "If the player has the boots but not finished getting clothes:" to {
                            bootsDone && !clothesHeld && !clothesGiven
                        },
                        "If the player doesn't have the boots or clothes:" to {
                            !bootsDone && !clothesHeld && !clothesGiven
                        },
                        "If the player has exquisite clothes in their inventory:" to { clothesHeld },
                        "If the player has given the boots and clothes to Riki:" to { bootsGiven && clothesGiven },
                        "Otherwise:" to { true },
                        "If the player has not finished getting the battleaxe:" to { !axeGiven && !axeNew && !axeOther },
                        "If the player has a dwarven battleaxe in their inventory, but hasn't fully restored it:" to {
                            !axeNew && axeOther
                        },
                        "If the player has a fully restored dwarven battleaxe in their inventory:" to { axeNew },
                    )
            )
        runGd(npc, section("Talking to Blasidar the sculptor before giving the items to Riki"), hooks)
    }

    /* Riki the sculptor's model */

    private suspend fun ProtectedAccess.talkRiki(npc: Npc) {
        when {
            state < GdStages.SCULPTOR -> runGd(npc, section("Talking to Riki before agreeing to help"))
            state == GdStages.SCULPTOR -> giveRiki(npc)
            state == GdStages.ITEMS_GIVEN ->
                runGd(npc, section("Talking to Riki the sculptor's model after giving all items to him"))
            else -> runGd(npc, section("Talking to Riki the sculptor's model after talking to Blasidar"))
        }
    }

    private suspend fun ProtectedAccess.giveRiki(npc: Npc) {
        pairBoots()
        val model = player.gdBit(GdVarBits.model_state)
        val give = ArrayList<Int>()
        if (model and GdModel.BOOTS == 0 && carries(GdObjs.boots)) give += GdModel.BOOTS
        if (model and GdModel.CLOTHES == 0 && carries(GdObjs.clothes)) give += GdModel.CLOTHES
        if (model and GdModel.AXE == 0 && carries(GdObjs.axe_new)) give += GdModel.AXE
        if (give.isEmpty()) {
            val title =
                when (GdModel.ALL.countOneBits() - model.countOneBits()) {
                    3 -> "Talking to Riki the sculptor's model before giving him anything"
                    2 -> "Talking to Riki the sculptor's model with two items left"
                    else -> "Talking to Riki the sculptor's model with one item left"
                }
            runGd(npc, section(title))
            return
        }
        val all = section("Talking to Riki the sculptor's model with all items")
        val nodes =
            if (give.size == GdModel.ALL.countOneBits()) {
                all.filter { it is Node.Line }
            } else {
                give.flatMap { item ->
                    when (item) {
                        GdModel.BOOTS -> all.between(RIKI_BOOTS, RIKI_CLOTHES)
                        GdModel.CLOTHES ->
                            section("Talking to Riki the sculptor's model with clothes but not other items")
                        else -> section("Talking to Riki the sculptor's model with the battleaxe but not other items")
                    }.filter { it is Node.Line }
                }
            }
        runGd(npc, nodes)
        var now = player.gdBit(GdVarBits.model_state)
        for (item in give) {
            val obj =
                when (item) {
                    GdModel.BOOTS -> GdObjs.boots
                    GdModel.CLOTHES -> GdObjs.clothes
                    else -> GdObjs.axe_new
                }
            if (!carries(obj)) continue
            invDel(inv, obj)
            now = now or item
        }
        player.setGdBit(GdVarBits.model_state, now)
        if (now == GdModel.ALL) setState(GdStages.ITEMS_GIVEN)
    }

    private companion object {
        /** The Black Guard headquarters, by Commander Veldaban (Wiki 2828,10216). */
        val BLACK_GUARD_HQ = CoordGrid(2829, 10216, 0)

        const val BLASIDAR_RESUME =
            "Well, see... the Consortium has commisioned me to rebuild the statue exactly the way it was."
        const val RIKI_BOOTS = "Here, I have these boots for you to wear."
        const val RIKI_CLOTHES = "And look, I have some clothes as well!"

        /** The dbrow's stat_xp_awarded (tenths): Mining, Smithing, Crafting 25000; the rest 15000. */
        const val MAJOR_XP_TENTHS = 25000
        const val MINOR_XP_TENTHS = 15000
    }
}
