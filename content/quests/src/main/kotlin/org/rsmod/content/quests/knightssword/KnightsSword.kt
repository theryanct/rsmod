package org.rsmod.content.quests.knightssword

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.giantdwarf.GIANT_DWARF
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Knight's Sword (OSRS Wiki). `squire` varp (cache db end state 7): 0, 1 started (the
 * Squire), 2 asked Reldo about Imcando dwarves, 4 gave Thurgo a redberry pie (he needs a picture),
 * 5 gave him Sir Vyvin's portrait (from the cupboard), 6 Thurgo made the sword (blurite ore + 2
 * iron bars), 7 complete. Reward: 12,725 Smithing xp, 1 QP.
 *
 * Also: blurite rocks become mineable (Mining 10, 17.5 xp) if nothing else handles them. Not
 * done: Sir Vyvin catching the player at the cupboard. Reldo's Talk-to (state 1 -> 2) is in
 * `reldo/Reldo.kt`, shared with Shield of Arrav.
 */
class KnightsSword
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(KnightsSword::class.java, "knights_sword") }

    override fun ScriptContext.startup() {
        JournalStages.register(KNIGHTS_SWORD) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(KNIGHTS_SWORD) {
            statAdvance(stats.smithing, 12725.0 * xpMods.get(player, stats.smithing))
        }
        onNpcOpLabel(npcTypes, KnightsSwordNpcs.squire, "Talk-to") { talkSquire(it) }
        // Thurgo's Talk-to goes through QuestTalk so The Giant Dwarf can add its axe branch.
        // Tagged: while The Giant Dwarf wants Thurgo, his pie / portrait / sword steps stay offered.
        with(QuestTalk) {
            default(
                npcTypes,
                KnightsSwordNpcs.thurgo,
                KNIGHTS_SWORD,
                wants = { state == 2 || state in 4..5 || (state == 6 && !hasSword()) },
            ) {
                talkThurgo(it)
            }
        }
        // Using the quest items on them is the same as talking (Ryan, b81: Portrait on Thurgo did
        // nothing). The pie, the portrait and the ore/bars are what Thurgo's talk checks for.
        for (obj in KnightsSwordObjs.forThurgo) {
            onOpNpcU(KnightsSwordNpcs.thurgo, obj) { talkThurgo(it.npc) }
        }
        onOpNpcU(KnightsSwordNpcs.squire, KnightsSwordObjs.sword) { talkSquire(it.npc) }
        onOpNpcU(KnightsSwordNpcs.squire, KnightsSwordObjs.portrait) { talkSquire(it.npc) }
        onLocOpLabel(locTypes, KnightsSwordLocs.cupboard_shut, "Open") { openCupboard(it) }
        onLocOpLabel(locTypes, KnightsSwordLocs.cupboard_open, "Search") { searchCupboard() }
        onLocOpLabel(locTypes, KnightsSwordLocs.cupboard_open, "Shut") { shutCupboard(it) }
        // Blurite falls back to this simple handler unless Mining (content group) or another
        // script already owns the rock's Mine op.
        for (rock in KnightsSwordLocs.blurite_rocks) {
            val type = locTypes[rock]
            val op = type.op.indexOfFirst { it.equals("Mine", ignoreCase = true) } + 1
            val event = MINE_EVENTS.getOrNull(op - 1) ?: continue
            if (type.contentGroup == -1 && !eventBus.isClaimed(event, rock.id)) {
                onLocOpLabel(locTypes, rock, "Mine") { mineBlurite() }
            }
        }
    }

    /**
     * Quick guide steps that share a state: at 4 the portrait in hand is step 7 (the second Thurgo
     * talk and the Squire visit set nothing, so step 4 until then); at 5 the blurite ore is step 10
     * and the Asgarnian Ice Dungeon step 9. `null`: the pinned step.
     */
    private fun journalStep(player: Player): Int? {
        // The Ice Dungeon's map squares (its ice giants and warriors spawn in 46_149).
        val inDungeon =
            player.coords.level == 0 && player.coords.x in 2944..3071 && player.coords.z in 9536..9599
        val sword = KnightsSwordObjs.sword in player.inv || player.righthand?.id == KnightsSwordObjs.sword.id
        return when (player.questState(KNIGHTS_SWORD)) {
            4, 5 -> if (KnightsSwordObjs.portrait in player.inv) 7 else 4
            6 ->
                when {
                    sword -> null
                    KnightsSwordObjs.blurite_ore in player.inv -> 10
                    inDungeon -> 9
                    else -> 8
                }
            else -> null
        }
    }

    /**
     * Our stage from Quest Helper's stored value (QH sync; Ryan completed it, 7 unchanged): QH 4 is
     * the Squire after the pie, 5 the portrait hunt (our 4 too), 6 the sword (our 5 until it's made,
     * our 6 with it in hand).
     */
    private val ProtectedAccess.state: Int
        get() =
            when (val stored = player.questState(KNIGHTS_SWORD)) {
                5 -> 4
                6 -> if (hasSword()) 6 else 5
                else -> stored
            }

    private fun ProtectedAccess.hasSword(): Boolean =
        carries(KnightsSwordObjs.sword) || player.righthand?.id == KnightsSwordObjs.sword.id

    private suspend fun ProtectedAccess.talkSquire(npc: Npc) {
        var handedIn = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't met Thurgo yet:" to { !metThurgoInGiantDwarf() },
                        "If the player has already met Thurgo in The Giant Dwarf:" to {
                            metThurgoInGiantDwarf()
                        },
                        "Without 10 Mining and while below 20 Combat:" to {
                            player.miningLvl < 10 && player.appearance.combatLevel < 20
                        },
                        "If the player is wielding the sword" to {
                            player.righthand?.id == KnightsSwordObjs.sword.id
                        },
                        "If the sword is in the player's inventory" to {
                            carries(KnightsSwordObjs.sword)
                        },
                    ),
                options =
                    mapOf("Yes." to { if (state == 0) player.setQuestState(KNIGHTS_SWORD, 1) }),
                boxes =
                    mapOf(
                        "You give the sword to the squire." to {
                            handedIn = takeSword()
                            false
                        },
                    ),
            )
        val section =
            when (state) {
                0 -> "Talking to the Squire"
                1,
                2 -> SQUIRE_BEFORE_THURGO
                4 ->
                    if (carries(KnightsSwordObjs.portrait)) {
                        "Talking to the Squire again after finding the portrait"
                    } else {
                        "Talking to the Squire after giving Thurgo a redberry Pie"
                    }
                5 -> "Talking to the Squire before making the sword"
                6 ->
                    if (hasSword()) {
                        "Giving the sword to the Squire"
                    } else {
                        "Talking to the Squire before making the sword"
                    }
                else -> null
            }
        if (section == null) {
            // authored: fallback line, the Wiki transcript has none
            startDialogue(npc) { chatNpc(happy, "Thank you so much for the sword!") }
            return
        }
        // The sword leaves at the hand-in box: finish in `finally` so closing there can't lose it.
        try {
            runQuestSection(npc, dialogue, section, hooks)
            // QH 4 -> 5: the Squire's talk after the pie sends the player for the portrait.
            if (player.questState(KNIGHTS_SWORD) == 4 && !carries(KnightsSwordObjs.portrait)) {
                player.setQuestState(KNIGHTS_SWORD, 5)
            }
        } finally {
            if (handedIn) {
                completeQuest(KNIGHTS_SWORD) // Rewards come from the reward hook.
            }
        }
    }

    private fun ProtectedAccess.takeSword(): Boolean {
        val sword = KnightsSwordObjs.sword
        if (carries(sword)) {
            invDel(inv, sword)
            return true
        }
        if (player.righthand?.id == sword.id) {
            invDel(worn, sword)
            return true
        }
        return false
    }

    private suspend fun ProtectedAccess.talkThurgo(npc: Npc) {
        val pie = KnightsSwordObjs.redberry_pie
        val portrait = KnightsSwordObjs.portrait
        var made = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player hasn't already met Thurgo in The Giant Dwarf:" to {
                            !metThurgoInGiantDwarf()
                        },
                        "If the player has already met Thurgo in The Giant Dwarf:" to {
                            metThurgoInGiantDwarf()
                        },
                    ),
                boxes =
                    mapOf(
                        "You hand over the pie." to {
                            if (carries(pie)) {
                                invDel(inv, pie)
                                player.setQuestState(KNIGHTS_SWORD, 4)
                            }
                            false
                        },
                        "You give the Portrait to Thurgo. Thurgo studies the portrait." to {
                            if (carries(portrait)) {
                                invDel(inv, portrait)
                                player.setQuestState(KNIGHTS_SWORD, 6) // QH 6: the sword
                            }
                            false
                        },
                        SWORD_BOX to {
                            if (hasMaterials()) {
                                invDel(inv, KnightsSwordObjs.blurite_ore)
                                invDel(inv, KnightsSwordObjs.iron_bar, 2)
                                invAddOrDrop(objRepo, KnightsSwordObjs.sword)
                                made = true
                            }
                            false
                        },
                    ),
            )
        val bars = carries(KnightsSwordObjs.iron_bar, 2)
        val blurite = carries(KnightsSwordObjs.blurite_ore)
        // A lost sword (state 6): Thurgo makes another from new materials (the state-5 talk).
        val stage = if (state == 6 && !hasSword()) 5 else state
        val section =
            when (stage) {
                0,
                1 -> "Talking to Thurgo before talking to Reldo"
                2 ->
                    if (carries(pie)) {
                        "Talking to Thurgo with a Redberry Pie"
                    } else {
                        "Talking to Thurgo without a Redberry Pie"
                    }
                4 ->
                    if (carries(portrait)) {
                        "Giving Thurgo the portrait"
                    } else {
                        "Talking to Thurgo again without the Portrait"
                    }
                5 ->
                    when {
                        bars && blurite -> "Giving both the iron bars and blurite to Thurgo"
                        bars -> "Talking to Thurgo with only the iron bars"
                        blurite -> "Talking to Thurgo with only the blurite"
                        else -> "Talking to Thurgo without the materials"
                    }
                else -> "After the sword has been made"
            }
        // The cape option (every section) runs Thurgo's Wiki skillcape talk (content/other/skillcapes).
        val withCape =
            object : QuestDialogueHooks by hooks {
                override suspend fun Dialogue.onOption(label: String) {
                    if (label == THURGO_CAPE_OPTION) skillcapeTalk(stats.smithing) else with(hooks) { onOption(label) }
                }
            }
        // The materials leave at the smithing box: advance in `finally` (closing there stalled it).
        try {
            runQuestSection(npc, dialogue, section, withCape)
        } finally {
            if (made) player.setQuestState(KNIGHTS_SWORD, 6)
        }
    }

    /** The Giant Dwarf's opening has the player meet Thurgo too (its own Thurgo branches). */
    private fun ProtectedAccess.metThurgoInGiantDwarf(): Boolean = player.questState(GIANT_DWARF) > 0

    private fun ProtectedAccess.hasMaterials(): Boolean =
        carries(KnightsSwordObjs.blurite_ore) && carries(KnightsSwordObjs.iron_bar, 2)

    private fun ProtectedAccess.openCupboard(cupboard: BoundLocInfo) {
        locRepo.change(cupboard, KnightsSwordLocs.cupboard_open, CUPBOARD_TICKS)
    }

    private fun ProtectedAccess.shutCupboard(cupboard: BoundLocInfo) {
        locRepo.change(cupboard, KnightsSwordLocs.cupboard_shut, CUPBOARD_TICKS)
    }

    private suspend fun ProtectedAccess.searchCupboard() {
        if (state != 4 || carries(KnightsSwordObjs.portrait)) {
            mes("You search the cupboard but find nothing of interest.")
            return
        }
        invAddOrDrop(objRepo, KnightsSwordObjs.portrait)
        runQuestSection(null, dialogue, "Searching the cupboard")
    }

    private suspend fun ProtectedAccess.mineBlurite() {
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.")
            return
        }
        if (player.miningLvl < BLURITE_LEVEL) {
            mes("You need a Mining level of $BLURITE_LEVEL to mine this rock.")
            return
        }
        if (inv.isFull()) {
            mes("Your inventory is too full to hold any more ore.")
            return
        }
        anim(objTypes[pickaxe].pickaxeAnim)
        delay(BLURITE_TICKS)
        invAdd(inv, KnightsSwordObjs.blurite_ore)
        statAdvance(stats.mining, 17.5 * xpMods.get(player, stats.mining))
        mes("You manage to mine some blurite.")
    }

    companion object {
        private const val CUPBOARD_TICKS = 200
        private const val BLURITE_LEVEL = 10
        private const val BLURITE_TICKS = 4
        private const val SQUIRE_BEFORE_THURGO =
            "Talking to the Squire again after starting the quest but before talking to Thurgo"
        private val MINE_EVENTS =
            listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
        private const val THURGO_CAPE_OPTION = "What is that cape you're wearing?"
        private const val SWORD_BOX =
            "You give the blurite ore and iron bars to Thurgo. Thurgo makes you a sword."

        val KNIGHTS_SWORD =
            QuestDef(
                name = "The Knight's Sword",
                listRow = "quest_knightssword",
                varp = { KnightsSwordVarps.squire },
                complete = 7,
                questPoints = 1,
                rewards = listOf("12,725 Smithing XP"),
                scrollObj = { KnightsSwordObjs.sword },
            )
    }
}

// Every cache ref The Knight's Sword uses (re-check after the rev 243 cutover).

internal object KnightsSwordNpcs : NpcReferences() {
    val squire = find("squire")
    val thurgo = find("thurgo")
}

internal object KnightsSwordLocs : LocReferences() {
    val cupboard_shut = find("vyvincupboardshut")
    val cupboard_open = find("vyvincupboardopen")
    val blurite_rocks = listOf(find("blurite_rock_1"), find("blurite_rock_2"))
}

internal object KnightsSwordObjs : ObjReferences() {
    val redberry_pie = find("redberry_pie")
    val portrait = find("knights_portrait")
    val blurite_ore = find("blurite_ore")
    val iron_bar = find("iron_bar")
    val sword = find("faladian_sword")
    val forThurgo = listOf(redberry_pie, portrait, blurite_ore, iron_bar)
}

internal object KnightsSwordVarps : VarpReferences() {
    val squire = find("squire")
}
