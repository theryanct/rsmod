package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseMagicLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.COMPLETE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert Treasure I, the Jaldraocht Pyramid (OSRS Wiki "Desert Treasure I", "Jaldraocht Pyramid",
 * "Azzanadra"; `desert_treasure.dialogue` "The Ancient Pyramid"). Quest Helper's states: 11 the
 * diamond hunt, 12 placing the diamonds, 13-14 inside the pyramid, 15 complete.
 * - Eblis (at the mirrors) counts the diamonds held or placed; with all four he sends the player
 *   to the pyramid.
 * - Each diamond on its obelisk (`desert_treasure_oblix1-4`, Magic 50) sets its `fd_column_*`
 *   bit (the first -> 12); the last one opens the pyramid (-> 13).
 * - The pyramid's top ladder is closed before then; the floors below are data transports down to
 *   the temple, where Azzanadra (`azzanadra`, shown at 13-14) grants the Ancient Magicks and the
 *   quest. After: the altar (`dt_zaros_altar`) swaps between the ancient and standard books, the
 *   top ladder leads straight to the temple and the portal (`dia_down`, shown at 15) back up.
 * - Eblis sells the ancient staff (80,000 coins) and gives the ancient signet.
 *
 * Simplified: no mysterious stranger attacks while a diamond is carried; the pyramid's traps
 * and the "Diamond of [X]" stranger lines are not played.
 */
class DesertTreasurePyramid
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DesertTreasure::class.java, "desert_treasure") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Eblis" to DtNpcs.eblis_mirrors,
            "Asgarnia Smith" to DtNpcs.asgarnia_vis,
            "Azzanadra" to DtPyramidNpcs.azzanadra,
        )
    }

    private class Column(val loc: () -> LocType, val diamond: () -> ObjType, val varbit: () -> VarBitType)

    /** Quest Helper: blood NW (oblix1), smoke NE (2), ice SE (3), shadow SW (4). */
    private val columns =
        listOf(
            Column({ DtPyramidLocs.oblix_blood }, { DtBloodObjs.diamond }, { DtBloodVarBits.column_blood }),
            Column({ DtPyramidLocs.oblix_smoke }, { DtSmokeObjs.diamond }, { DtSmokeVarBits.column_fire }),
            Column({ DtPyramidLocs.oblix_ice }, { DtIceObjs.diamond }, { DtIceVarBits.column_ice }),
            Column({ DtPyramidLocs.oblix_shadow }, { DtPyramidObjs.shadow_diamond }, { DtPyramidVarBits.column_shadow }),
        )

    override fun ScriptContext.startup() {
        QuestRewards.register(DESERT_TREASURE) {
            statAdvance(stats.magic, REWARD_XP * xpMods.get(player, stats.magic))
            VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Ancients.varValue)
        }
        with(QuestTalk) {
            register(npcTypes, DtNpcs.eblis_mirrors, DESERT_TREASURE, wants = { state in FIND_DIAMONDS..COMPLETE }) {
                talkEblis(it)
            }
            register(npcTypes, DtNpcs.asgarnia_vis, DESERT_TREASURE, wants = { state in FIND_DIAMONDS until COMPLETE }) {
                talkAsgarnia(it)
            }
            register(npcTypes, DtPyramidNpcs.azzanadra, DESERT_TREASURE, wants = { state in INSIDE until COMPLETE }) {
                talkAzzanadra(it)
            }
            forwardBase(npcTypes, DtPyramidNpcs.azzanadra_base, DtPyramidNpcs.azzanadra)
            // After the quest: his pyramid-columns story (the last Wiki section for him).
            default(npcTypes, DtNpcs.asgarnia_vis) { play(it, "Asgarnia Smith") }
        }
        for (column in columns) {
            for (other in columns) onOpLocU(column.loc(), other.diamond()) { place(column, other) }
        }
        onOpLoc1(DtPyramidLocs.top_ladder) { topLadder() }
        onOpLoc1(DtPyramidLocs.altar) { pray() }
        onOpLoc1(DtPyramidLocs.portal) { telejumpNear(PYRAMID_TOP, radius = 2) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) + invTotal(bank, obj) > 0

    private fun ProtectedAccess.placed(column: Column): Boolean = player.vars[column.varbit()] == 1

    private fun ProtectedAccess.diamonds(): Int = columns.count { placed(it) || owns(it.diamond()) }

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(section)
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(hooks, speakers).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    /* Eblis and Asgarnia */

    private suspend fun ProtectedAccess.talkEblis(npc: Npc) {
        when {
            state >= COMPLETE -> talkEblisAfter(npc)
            state >= INSIDE -> play(npc, "Eblis")
            else ->
                when (diamonds()) {
                    0 -> play(npc, "Talking to Eblis at the mirrors")
                    1 -> play(npc, "Talking to Eblis with one diamond")
                    2 -> play(npc, "Talking to Eblis with two diamonds")
                    3 -> play(npc, "Talking to Eblis with three diamonds")
                    else -> play(npc, "Talking to Eblis with four diamonds")
                }
        }
    }

    private suspend fun ProtectedAccess.talkEblisAfter(npc: Npc) {
        if (owns(DtPyramidObjs.ancient_staff)) {
            play(npc, "After buying his staff")
            return
        }
        // Snapshot: the conds read the purse as it was when "Yes please" was picked.
        val afford = invTotal(inv, DtObjs.coins) >= STAFF_PRICE
        var buy = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has enough gold to purchase it:" to { afford },
                        "If the player doesn't have enough gold to purchase it:" to { !afford },
                    ),
                options = mapOf("Yes please" to { buy = afford }),
                boxes =
                    mapOf(
                        "Eblis gives you a little signet. Its shape matches the icon you saw on the altar in the pyramid." to
                            {
                                invAddOrDrop(objRepo, DtPyramidObjs.signet)
                                true
                            }
                    ),
            )
        play(npc, "Eblis (2)", hooks)
        if (buy) buyStaff()
    }

    private fun ProtectedAccess.buyStaff() {
        if (invTotal(inv, DtObjs.coins) < STAFF_PRICE) return
        if (!invDel(inv, DtObjs.coins, STAFF_PRICE).success) return
        invAddOrDrop(objRepo, DtPyramidObjs.ancient_staff)
    }

    private suspend fun ProtectedAccess.talkAsgarnia(npc: Npc) {
        when {
            state >= INSIDE -> play(npc, "Asgarnia Smith")
            diamonds() >= columns.size -> play(npc, "Talking to Asgarnia with all the diamonds")
            else -> play(npc, "Talking to Asgarnia after learning about the Diamonds of Azzanadra")
        }
    }

    /* The obelisks */

    private suspend fun ProtectedAccess.place(column: Column, used: Column) {
        if (state !in FIND_DIAMONDS..PLACING || used !== column || placed(column)) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.baseMagicLvl < MAGIC_LEVEL) {
            play(null, "Attempting to replace the diamonds without level 50 Magic")
            return
        }
        if (!invDel(inv, column.diamond(), 1).success) return
        VarPlayerIntMapSetter.set(player, column.varbit(), 1)
        val last = columns.all { placed(it) }
        // The state goes with the diamond and the column, before the chat: closing it must not
        // leave the last diamond placed but the pyramid still shut (ESC-3).
        player.setQuestState(DESERT_TREASURE, if (last) INSIDE else PLACING)
        val hooks = SimpleQuestHooks(conditions = mapOf("Replacing the last diamond:" to { last }))
        play(null, "Replacing the diamonds", hooks)
    }

    /* The pyramid */

    private suspend fun ProtectedAccess.topLadder() {
        when {
            state >= COMPLETE -> telejumpNear(TEMPLE, radius = 2)
            state >= INSIDE -> telejump(FLOOR_ONE)
            else -> play(null, "Trying to use the passage")
        }
    }

    private suspend fun ProtectedAccess.talkAzzanadra(npc: Npc) {
        play(npc, "Talking to Azzanadra")
        completeQuest(DESERT_TREASURE)
    }

    private suspend fun ProtectedAccess.pray() {
        if (state < COMPLETE) {
            play(null, "Praying at the altar before talking to Azzanadra")
            return
        }
        val current = Spellbook[vars[varbits.spellbook]] ?: Spellbook.Standard
        val next = if (current == Spellbook.Ancients) Spellbook.Standard else Spellbook.Ancients
        VarPlayerIntMapSetter.set(player, varbits.spellbook, next.varValue)
        // Wiki "Ancient Magicks": the altar's two messages.
        val line =
            if (next == Spellbook.Ancients) "You feel a strange wisdom fill your mind..."
            else "You feel a strange drain upon your memory..."
        // Desert Hard: "Activate Ancient Magicks at the altar in the Jaldraocht Pyramid."
        if (next == Spellbook.Ancients) diaries.complete(player, DiaryTask.DesertAncientMagicks)
        startDialogue { mesbox(line) }
    }

    companion object {
        const val PLACING = 12
        const val INSIDE = 13

        private const val MAGIC_LEVEL = 50
        /** Wiki: 20,006.9 (Mod Ash, 18 May 2023: "20,006.9, in fact!"). */
        private const val REWARD_XP = 20_006.9
        private const val STAFF_PRICE = 80_000

        /** The top ladder's data row lands here (desert_laddertop 3233,2897 -> 2913,4954,3). */
        private val FLOOR_ONE = CoordGrid(2913, 4954, 3)
        /** The temple (QH Azzanadra 3232,9317), beside the altar and portal. */
        private val TEMPLE = CoordGrid(3233, 9315, 0)
        /** The pyramid top (the ladder's climb-up rows land at 3233,2898). */
        private val PYRAMID_TOP = CoordGrid(3233, 2898, 0)
    }
}

internal object DtPyramidNpcs : NpcReferences() {
    /** Azzanadra (multinpc on the quest varbit, shown at 13-14). */
    val azzanadra_base = find("azzanadra")
    val azzanadra = find("azzanadra_real")
}

internal object DtPyramidLocs : LocReferences() {
    val oblix_blood = find("desert_treasure_oblix1")
    val oblix_smoke = find("desert_treasure_oblix2")
    val oblix_ice = find("desert_treasure_oblix3")
    val oblix_shadow = find("desert_treasure_oblix4")
    val top_ladder = find("desert_laddertop")
    val altar = find("dt_zaros_altar")
    /** The temple portal (multiloc `dia_down`, shown at 15). */
    val portal = find("dt_portal")
}

internal object DtPyramidObjs : ObjReferences() {
    val shadow_diamond = find("fd_dark_diamond")
    val ancient_staff = find("staff_of_zaros")
    val signet = find("poh_ancient_signet")
}

internal object DtPyramidVarBits : org.rsmod.api.type.refs.varbit.VarBitReferences() {
    val column_shadow = find("fd_column_shadow")
}
