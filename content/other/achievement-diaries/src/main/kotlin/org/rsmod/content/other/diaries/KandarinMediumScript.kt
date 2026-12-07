package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.categories
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kandarin Achievement Diary, Medium tier (skilling 2026-12-06): The 'Wedge''s Medium claim
 * ([KANDARIN_MEDIUM_CLAIM], wired into NorthWestEasyScript's taskmaster; Kandarin headgear 2 + the
 * medium lamp), the Ranging Guild door, the Waterfall Dungeon fire giants, the flax keeper's daily
 * exchange and the Baxtorian Falls ropes. The other tasks are hooked where their content is
 * (Agility, Herblore, Fishing, Cooking, MagicUtilityScript, Fletching, Farming, Elemental Workshop
 * II, ThievingChests, FairyRingScript, Mining); the other perks in Agility (marks of grace),
 * Woodcutting (maples), Farming (Catherby herbs) and Crafting (the Seers' spinning wheel).
 *
 * - "Use the grapple shortcut to get from the water obelisk to Catherby shore." (built: the
 *   crossbow tree, [grappleTree])
 * - "Complete a wave of Barbarian Assault." (Ryan-style stand-in 2026-12-06: talking to Captain
 *   Cain; the minigame is BACKLOG)
 * - "Enter the Ranging guild." (Wiki "Ranging Guild": 40 Ranged to enter; the door at 2658,3438)
 * - "Kill a Fire Giant inside Baxtorian Waterfall." (Quest Helper's waterfall zone, 2534-2613 x
 *   9860-9918; the dungeon's fire giants are spawned here, [KandarinMediumSpawns])
 *
 * Headgear perks are "always active upon claiming rewards from the medium tier" (Wiki "Kandarin
 * headgear 2"), so they gate on the claim; the flax keeper's exchange gates on the tier being
 * complete (Transcript:Flax keeper: "If the player has not completed any of the Kandarin
 * achievement diaries").
 */
class KandarinMediumScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, KandarinMediumLocs.ranging_guild_door, "Open") { rangingGuildDoor() }
        onNpcOpLabel(npcTypes, KandarinMediumNpcs.flax_keeper, "Talk-to") { flaxKeeper(it, exchangeOp = false) }
        onNpcOpLabel(npcTypes, KandarinMediumNpcs.flax_keeper, "Exchange") { flaxKeeper(it, exchangeOp = true) }
        onLocOpLabel(locTypes, KandarinMediumLocs.rope_rock, "Take") { takeRope(ROPE_ROCK_LANDING) }
        onLocOpLabel(locTypes, KandarinMediumLocs.rope_tree, "Take") { takeRope(ROPE_TREE_LANDING) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        // The crossbow tree is across the water from the island: the op runs from approach range.
        onOpLoc1(KandarinMediumLocs.crossbow_tree) { grappleTree() }
        onApLoc1(KandarinMediumLocs.crossbow_tree) { if (isWithinApRange(it.loc, GRAPPLE_REACH)) grappleTree() }
        // Ryan-style stand-in 2026-12-06 (BACKLOG: the real Barbarian Assault later).
        onNpcOpLabel(npcTypes, KandarinMediumNpcs.captain_cain, "Talk-to") { captainCain(it) }
        logger.info { "diary perk Kandarin coal trucks (140 / 280 coal) blocked: the coal trucks aren't built" }
    }

    /**
     * The Ranging Guild door (Wiki "Ranging Guild": "Level 40 Ranged is required to enter, though
     * this can be boosted"). The door is a diagonal wall on the guild's north-west edge (the Wiki
     * map polygon's 2657,3437 - 2660,3440 side): the guild lies south-east of it. The door tile
     * itself is blocked (a diagonal wall), so the player steps from the tile north of it to the tile
     * south of it, or back.
     */
    private suspend fun ProtectedAccess.rangingGuildDoor() {
        val entering = !insideRangingGuild(player.coords)
        if (entering && player.rangedLvl < RANGING_GUILD_LEVEL) {
            mes("You need a Ranged level of 40 to enter the Ranging Guild.") // Authored (not Wiki).
            return
        }
        telejump(if (entering) RANGING_GUILD_INSIDE else RANGING_GUILD_OUTSIDE)
        delay(1)
        if (entering && insideRangingGuild(player.coords)) {
            diaries.complete(player, DiaryTask.KandarinRangingGuild)
        }
    }

    /**
     * Wiki "Crossbow Tree" (Shortcuts): one-way from the Water Obelisk island to the Catherby shore.
     * With a crossbow and a mith grapple equipped: 36 Agility, 22 Strength, 39 Ranged, and it's the
     * Medium task ("Crossing it without the grapple doesn't complete the task"). Barehanded: 72
     * Agility, no task. Quest Helper's obIsland zone is the island.
     */
    private suspend fun ProtectedAccess.grappleTree() {
        val c = player.coords
        if (c.level != 0 || c.x !in 2833..2849 || c.z !in 3415..3427) {
            mes("You can only grapple to this tree from the Water Obelisk island.") // Authored (not Wiki).
            return
        }
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(KandarinMediumObjs.mith_grapple)
        val equipped = weapon != null && weapon.isCategoryType(categories.crossbow) && grapple
        if (equipped) {
            if (player.agilityLvl < GRAPPLE_AGILITY || player.strengthLvl < GRAPPLE_STRENGTH || player.rangedLvl < GRAPPLE_RANGED) {
                mes("You need 36 Agility, 22 Strength and 39 Ranged to use this shortcut.") // Authored (not Wiki).
                return
            }
        } else if (player.agilityLvl < BAREHANDED_AGILITY) {
            mes("You need a crossbow and a mith grapple equipped, or 72 Agility, to cross here.") // Authored (not Wiki).
            return
        }
        if (equipped) anim(KandarinMediumSeqs.fire_grapple)
        delay(2)
        telejump(GRAPPLE_LANDING)
        if (equipped) diaries.complete(player, DiaryTask.KandarinGrapple)
    }

    /**
     * Ryan-style stand-in 2026-12-06: talking to Captain Cain (Transcript:Captain Cain's opening)
     * ticks "Complete a wave of Barbarian Assault." The minigame is BACKLOG.
     */
    private suspend fun ProtectedAccess.captainCain(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello. What's this place?")
            chatNpc(
                angry,
                "Why you wretched Son-of-a-Big-Nosed-Warty-Smelly- Goblin! How dare you speak to a " +
                    "commanding officer like that?",
            )
        }
        diaries.complete(player, DiaryTask.KandarinBarbarianAssault)
        mes("Captain Cain puts you through a wave of drills.") // Authored (not Wiki).
    }

    /** South-east of the line x - z = 2657 - 3437 (the door's wall). */
    private fun insideRangingGuild(c: CoordGrid): Boolean = c.x - c.z > RANGING_GUILD_WALL

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (KandarinMediumNpcs.fire_giants.any { it.id == npc.id } && c.x in 2534..2613 && c.z in 9860..9918) {
            diaries.complete(hero, DiaryTask.KandarinFireGiant)
        }
    }

    /**
     * Wiki "Rope (Baxtorian Falls)": after the medium Kandarin Diary and Waterfall Quest the two
     * ropes gain "Take" (the cache multilocs show it once `kandarin_medium_reward` is set); "the
     * first rope sends you to the second rope", the second "brings players down to the dungeon
     * entrance". No rope item is added. The landings are WaterfallQuest's rope-on-rock and
     * rope-on-tree ones.
     */
    private suspend fun ProtectedAccess.takeRope(landing: CoordGrid) {
        if (!player.isQuestComplete(WATERFALL_QUEST)) {
            mes("You need to complete the Waterfall Quest to use this rope.") // Authored (not Wiki).
            return
        }
        mes("You hold on to the rope and swing across.") // Authored (not Wiki).
        delay(1)
        telejump(landing)
    }

    /**
     * Transcript:Flax keeper (standard dialogue and the right-click Exchange): noted flax for noted
     * bow strings once a day, 30 / 60 / 120 / 250 by the highest complete Kandarin tier (Wiki
     * "Flax keeper"). `seers_free_flax` (cleared by [diaryDailyReset]) marks today's exchange.
     */
    private suspend fun ProtectedAccess.flaxKeeper(npc: Npc, exchangeOp: Boolean) {
        diaryDailyReset()
        val amount = flaxAmount()
        startDialogue(npc) {
            if (amount == 0) {
                chatNpc(
                    neutral,
                    "Hello. I'm the flax keeper. I tend to the flax fields, keeping the yield and " +
                        "continued flax harvest healthy.",
                )
                chatPlayer(happy, "Ooh! Great work!")
                chatNpc(
                    neutral,
                    "Thank you. I must get back to work. You never know when a great flax harvest will begin!",
                )
                return@startDialogue
            }
            if (access.vars[DailyVarBits.kandarin_flax_exchanged] != 0) {
                chatNpc(
                    neutral,
                    "Hello again. I'm afraid I won't be able to exchange any more flax for bowstrings " +
                        "today. Try me again tomorrow.",
                )
                return@startDialogue
            }
            val enough = access.invTotal(access.inv, KandarinMediumObjs.flax_note) >= amount
            if (exchangeOp) {
                if (!enough) {
                    chatNpc(
                        neutral,
                        "Today I can exchange $amount flax banknotes for bowstrings, if you bring me " +
                            "enough flax banknotes.",
                    )
                    return@startDialogue
                }
                swapFlax(amount, fullLine = "Sorry, your inventory's too full of stuff.")
                return@startDialogue
            }
            chatNpc(
                neutral,
                "Hello. Do you want to exchange some flax banknotes for bowstrings? I'll exchange " +
                    "$amount for you today, and you can come back tomorrow for more.",
            )
            if (!enough) {
                chatPlayer(neutral, "I didn't actually bring $amount flax banknotes with me.")
                chatNpc(
                    neutral,
                    "Oh. Well, if you fetch that many flax banknotes, I'll swap them for bowstrings for you.",
                )
                return@startDialogue
            }
            swapFlax(
                amount,
                fullLine = "Um... Actually, you seem to have so much stuff that you can't hold the bowstrings.",
            )
        }
    }

    private suspend fun Dialogue.swapFlax(amount: Int, fullLine: String) {
        val agree = choice2("Agree", true, "Decline", false, title = "Swap $amount flax notes for bowstrings?")
        if (!agree) return
        val inv = access.inv
        val flax = KandarinMediumObjs.flax_note
        val strings = KandarinMediumObjs.bow_string_note
        val room =
            access.invTotal(inv, strings) > 0 || inv.freeSpace() > 0 || access.invTotal(inv, flax) == amount
        if (!room) {
            chatNpc(neutral, fullLine)
            return
        }
        access.invDel(inv, flax, amount)
        access.invAdd(inv, strings, amount)
        access.vars[DailyVarBits.kandarin_flax_exchanged] = 1
        doubleobjbox(
            KandarinMediumObjs.flax,
            KandarinMediumObjs.bow_string,
            "The flax keeper exchanges your flax for bowstrings.",
        )
    }

    /** The highest complete Kandarin tier's daily exchange (0 before any). */
    private fun ProtectedAccess.flaxAmount(): Int {
        val complete = DiaryTier.entries.lastOrNull { diaries.tierComplete(player, DiaryRegion.Kandarin, it) }
        return when (complete) {
            null -> 0
            DiaryTier.Easy -> 30
            DiaryTier.Medium -> 60
            DiaryTier.Hard -> 120
            DiaryTier.Elite -> 250
        }
    }

    companion object {
        const val RANGING_GUILD_LEVEL = 40
        const val GRAPPLE_REACH = 12
        const val GRAPPLE_AGILITY = 36
        const val GRAPPLE_STRENGTH = 22
        const val GRAPPLE_RANGED = 39
        const val BAREHANDED_AGILITY = 72
        /** The Catherby shore south of the crossbow tree (2841-2842 x 3434-3435). // Authored tile. */
        val GRAPPLE_LANDING = CoordGrid(2841, 3433, 0)
        /** x - z on the door's wall line (2657,3437 - 2660,3440). */
        const val RANGING_GUILD_WALL = 2657 - 3437
        /** The tiles south (inside) and north (outside) of the door at 2658,3438. */
        val RANGING_GUILD_INSIDE = CoordGrid(2658, 3437, 0)
        val RANGING_GUILD_OUTSIDE = CoordGrid(2658, 3439, 0)

        /** WaterfallQuest's ROCK (rope on the rock) and LEDGE (rope on the dead tree). */
        val ROPE_ROCK_LANDING = CoordGrid(2512, 3467, 0)
        val ROPE_TREE_LANDING = CoordGrid(2511, 3463, 0)

        /** Transcript:The 'Wedge', "Medium tasks completed". */
        internal val KANDARIN_MEDIUM_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Medium,
                reward = KandarinMediumObjs.kandarin_headgear_2,
                lamp = KandarinMediumObjs.medium_lamp,
                claimAsk = "I've completed all of the medium tasks in my Kandarin achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here; the line is a sibling
                // taskmaster's (Transcript:Elise, medium tasks before the easy ones).
                previousIncomplete =
                    "You need to complete all of the easy tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Kandarin headgear for you. Cutting maples in Seers' village " +
                            "now provide 10% more experience. You can now spin materials 33% faster at the " +
                            "spinning wheel, get the flax keeper to convert 60",
                        "flax to bowstrings each day, and the Catherby herb patch provides a 5% higher crop " +
                            "yield. Coal trucks will hold up to 280 coal now too. You can also use the rope " +
                            "I left at Baxtorian falls, instead of bringing your own,",
                        "as long as you have completed the Waterfall quest.",
                    ),
            )
        }
    }
}

/**
 * The Waterfall Dungeon's fire giants (Wiki "Fire giant" LocLine, Waterfall Dungeon: level 86, the
 * eleven points below). No other module spawns them; the level-86 variants alternate. // Authored
 * variant choice (the Wiki lists the level-86 ids 2075-2084 without a location).
 */
object KandarinMediumSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<KandarinMediumSpawns>("kandarin_medium_npcs.toml")
    }
}

internal object KandarinMediumNpcs : NpcReferences() {
    val flax_keeper = find("diary_flax_keeper")
    val captain_cain = find("barbassault_barbarian_captain")
    val fire_giants =
        listOf(
            find("firegiant_big"),
            find("firegiant_big2"),
            find("firegiant_big3"),
            find("firegiant"),
            find("firegiant2"),
            find("firegiant3"),
        )
}

internal object KandarinMediumLocs : LocReferences() {
    val ranging_guild_door = find("ranging_guild_door")
    val crossbow_tree = find("xbows_beach_to_island_tree_basic")
    /** The ropes' "Take" variants (multilocs of diary_waterfall_rope_rock / _tree). */
    val rope_rock = find("diary_waterfall_rope_rock_op")
    val rope_tree = find("diary_waterfall_rope_tree_op")
}

internal object KandarinMediumObjs : ObjReferences() {
    val kandarin_headgear_2 = find("seers_headband_medium")
    val medium_lamp = find("diary_med_lamp")
    val flax = find("flax")
    val flax_note = find("cert_flax")
    val bow_string = find("bow_string")
    val bow_string_note = find("cert_bow_string")
    val mith_grapple = find("xbows_grapple_tip_bolt_mithril_rope")
}

internal object KandarinMediumSeqs : SeqReferences() {
    val fire_grapple = find("xbows_human_fire_and_climb_grapple_fast")
}
