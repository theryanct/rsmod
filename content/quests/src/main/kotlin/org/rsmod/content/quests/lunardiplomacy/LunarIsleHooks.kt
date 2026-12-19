package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.content.ContentReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's stage-155 crafting the spec can't express (Wiki "Lunar equipment"):
 * - hook `lunar_mine_lunar_ore`: a pickaxe on the Lunar Isle mine stalagmites gives lunar ore;
 * - lunar ore on any furnace -> a lunar bar; the bar on any anvil (hammer) -> the Lunar helm;
 * - a needle (with thread) on Suqah leather -> the torso, legs, gloves or boots;
 * - digging on the blue flowers (2078,3863) after Selene's riddle -> the Lunar ring (transcript).
 *
 * The furnace/anvil binds are (loc, obj) pairs, which win over the Smelting/Smithing skills'
 * any-obj binds on the same locs. Messages are authored (the Wiki gives none) unless noted.
 */
@Singleton
class LunarIsleHooks
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) {
    private lateinit var quest: QuestDef
    private val dialogue: QuestDialogue by lazy {
        QuestDialogue.load(LunarIsleHooks::class.java, "lunar_diplomacy")
    }

    fun hooks(quest: QuestDef): QuestSpecHooks {
        this.quest = quest
        return QuestSpecHooks().apply {
            action(MINE_ORE) { mineOre() }
            action(ARRIVE_ISLE) { arriveIsle() }
        }
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@LunarIsleHooks.quest = quest
        onOpLoc2(IsleLocs.astral_altar) { prayAstral() }
        for (type in locTypes.values) {
            val name = type.name
            if (
                type.op.any { it.equals("Smelt", ignoreCase = true) } &&
                    name.contains("furnace", true)
            ) {
                onOpLocU(type, IsleObjs.ore) { smeltOre() }
            }
            if (
                type.op.any { it.equals("Smith", ignoreCase = true) } &&
                    name.contains("anvil", true)
            ) {
                onOpLocU(type, IsleObjs.bar) { smithHelm() }
            }
        }
        onOpHeldU(IsleObjs.needle, IsleObjs.leather) { sewPiece() }
        QuestDigSpots.register { digRing() }
        onPlayerLogin {
            if (player.questState(quest) == ARRIVED) player.softTimer(IsleTimers.town, TOWN_CHECK)
        }
        onPlayerSoftTimer(IsleTimers.town) { townCheck(player) }
        OpInterceptors.register(SealCheck())
    }

    /** Bentley's "Here we are! Lunar Isle!": the pier, then entering the town is 125 -> 130. */
    private fun ProtectedAccess.arriveIsle() {
        player.setQuestState(quest, ARRIVED)
        telejump(PIER)
        player.softTimer(IsleTimers.town, TOWN_CHECK)
    }

    /**
     * Quest Helper 125 "Enter the town on Lunar Isle" (2100,3914): walking in from the pier is
     * 130. The town's bounds are authored (west of the pier's foot, the walled village).
     */
    private fun townCheck(player: Player) {
        if (player.questState(quest) != ARRIVED) {
            player.clearSoftTimer(IsleTimers.town)
            return
        }
        val c = player.coords
        if (c.level == 0 && c.x in TOWN_X && c.z in TOWN_Z) {
            player.setQuestState(quest, IN_TOWN)
            player.clearSoftTimer(IsleTimers.town)
        }
    }

    /**
     * Wiki: "You must keep your Seal of Passage ... on you at all times while on the Lunar Isle. If
     * you do not, you will be teleported off of the isle if you try to talk to any NPC, including
     * when banking." (Quest Helper's lunarIsle zone; even after the quest.)
     */
    private inner class SealCheck : OpInterceptors.NpcOp {
        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean {
            val c = player.coords
            if (c.level != 0 || c.x !in ISLE_X || c.z !in ISLE_Z) return false
            if (player.questState(quest) < SEAL_GIVEN) return false
            // Talking, banking, trading: never an attack on the Suqah.
            val label = npc.visType.op.getOrNull(op.slot - 1) ?: return false
            if (label !in SEAL_OPS) return false
            // Dream Mentor's reward (Wiki): "'Birds-Eye' Jack will now allow you to use the bank
            // without a Seal of Passage equipped or in your inventory." (his Bank and Collect ops).
            if (label in JACK_BANK_OPS && npc.type.id in IsleNpcs.jack && player.isQuestComplete(DREAM_MENTOR)) {
                return false
            }
            // Fremennik Diary Elite reward (Wiki): "The Seal of Passage is no longer needed to
            // interact with anyone on Lunar Isle".
            if (diaries.tierComplete(player, DiaryRegion.Fremennik, DiaryTier.Elite)) return false
            return player.inv.none { it?.id == IsleObjs.seal.id } &&
                player.worn.none { it?.id == IsleObjs.seal.id }
        }

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            mes(
                "Without your Seal of Passage, the Moon Clan won't speak to you."
            ) // Authored (not Wiki).
            telejump(RELLEKKA)
        }
    }

    private fun ProtectedAccess.atCrafting(): Boolean = player.questState(quest) == SUIT_STAGE

    private suspend fun ProtectedAccess.mineOre() {
        if (!player.hasToolOf(objTypes, IsleContent.pickaxe)) {
            mes("You need a pickaxe to mine this rock.") // Authored (not Wiki).
            return
        }
        if (stat(stats.mining) < MINING_LEVEL) {
            mes(
                "You need a Mining level of $MINING_LEVEL to mine this rock."
            ) // Authored (not Wiki).
            return
        }
        if (!inv.hasFreeSpace()) {
            mes("Your inventory is too full to hold any more ore.") // Authored (not Wiki).
            return
        }
        mes("You swing your pick at the rock.") // Authored (not Wiki).
        delay(3)
        invAdd(inv, IsleObjs.ore)
        mes("You manage to mine some lunar ore.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.smeltOre() {
        invDel(inv, IsleObjs.ore)
        delay(2)
        invAdd(inv, IsleObjs.bar)
        mes("You smelt the lunar ore into a bar.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.smithHelm() {
        if (invTotal(inv, IsleObjs.hammer) == 0 && invTotal(inv, IsleObjs.imcando_hammer) == 0) {
            mes("You need a hammer to work the metal with.") // Authored (not Wiki).
            return
        }
        if (!atCrafting()) {
            mes("You aren't sure what to make with this bar.") // Authored (not Wiki).
            return
        }
        invDel(inv, IsleObjs.bar)
        delay(3)
        invAdd(inv, IsleObjs.helmet)
        mes("You make a Lunar helm.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.sewPiece() {
        if (!atCrafting()) {
            mes("You aren't sure what to make with this leather.") // Authored (not Wiki).
            return
        }
        if (invTotal(inv, IsleObjs.thread) == 0) {
            mes("You need some thread to sew with.") // Authored (not Wiki).
            return
        }
        val piece =
            choice4(
                "Torso",
                IsleObjs.torso,
                "Legs",
                IsleObjs.legs,
                "Gloves",
                IsleObjs.gloves,
                "Boots",
                IsleObjs.boots,
                title = "What would you like to make?", // Authored (not Wiki).
            )
        if (invTotal(inv, IsleObjs.leather) == 0) return
        invDel(inv, IsleObjs.leather)
        invAdd(inv, piece)
        mes("You make a ${objTypes[piece].name}.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.digRing(): Boolean {
        val c = player.coords
        if (
            c.level != RING.level ||
                c.x !in RING.x - 1..RING.x + 1 ||
                c.z !in RING.z - 1..RING.z + 1
        ) {
            return false
        }
        if (
            !atCrafting() || vars[IsleVarBits.ring_intro] == 0 || vars[IsleVarBits.ring_given] == 1
        ) {
            return false
        }
        if (invTotal(inv, IsleObjs.ring) > 0 || invTotal(worn, IsleObjs.ring) > 0) return false
        val space = inv.hasFreeSpace()
        if (space) invAdd(inv, IsleObjs.ring)
        runQuestSection(
            null,
            dialogue,
            "Digging up the lunar ring",
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has no inventory space:" to { !space },
                        "If the player has inventory space:" to { space },
                    )
            ),
        )
        return true
    }

    companion object {
        const val MINE_ORE = "lunar_mine_lunar_ore"
        const val ARRIVE_ISLE = "lunar_arrive_isle"
        internal const val SEAL_GIVEN = 20
        private val SEAL_OPS = setOf("Talk-to", "Bank", "Collect", "Trade")
        private val JACK_BANK_OPS = setOf("Bank", "Collect")
        internal const val ARRIVED = 125
        internal const val IN_TOWN = 130
        private const val TOWN_CHECK = 2
        /** Authored tile: the Lunar Isle pier top by the stairs down (QH boatLunar1). */
        private val PIER = CoordGrid(2130, 3895, 2)
        /** Authored tile: Rellekka west dock, Lokar's pier. */
        private val RELLEKKA = CoordGrid(2620, 3693, 0)
        private val ISLE_X = 2048..2174
        private val ISLE_Z = 3841..3968
        private val TOWN_X = 2060..2112
        private val TOWN_Z = 3860..3945
        /** Gathering the Lunar equipment (Quest Helper: 155 until the hand-in). */
        internal const val SUIT_STAGE = 155
        private const val MINING_LEVEL = 60
        /** Wiki: "Dig on the blue flowers to the very south-west of the island". */
        private val RING = CoordGrid(2078, 3863, 0)
    }

    /**
     * Wiki "Astral Altar": after Lunar Diplomacy, Pray switches to the Lunar spellbook from any
     * other, or to the standard one when already on Lunars ("Lunar spells activated!" / "Lunar
     * spells deactivated!"); it restores no prayer. Before: the transcript's "Trying to pray at the
     * Astral altar".
     */
    private suspend fun ProtectedAccess.prayAstral() {
        if (!player.isQuestComplete(quest)) {
            runQuestSection(null, dialogue, "Trying to pray at the Astral altar")
            return
        }
        val onLunars = vars[varbits.spellbook] == Spellbook.Lunars.varValue
        val next = if (onLunars) Spellbook.Standard else Spellbook.Lunars
        VarPlayerIntMapSetter.set(player, varbits.spellbook, next.varValue)
        mes(if (onLunars) "Lunar spells deactivated!" else "Lunar spells activated!")
    }
}

internal object IsleLocs : LocReferences() {
    val astral_altar = find("astral_altar")
}

internal object IsleContent : ContentReferences() {
    val pickaxe = find("mining_pickaxe")
}

internal object IsleNpcs : NpcReferences() {
    /** 'Birds-Eye' Jack, the Lunar Isle banker (the world spawns the multinpc base). */
    private val jack_types = listOf(find("dream_birds_eye_jack"), find("dream_birds_eye_jack_multi"))
    val jack: Set<Int> by lazy { jack_types.map { it.id }.toSet() }
}

internal object IsleObjs : ObjReferences() {
    val ore = find("quest_lunar_magic_ore")
    val bar = find("quest_lunar_magic_bar")
    val helmet = find("lunar_helmet")
    val torso = find("lunar_torso")
    val legs = find("lunar_legs")
    val gloves = find("lunar_gloves")
    val boots = find("lunar_boots")
    val ring = find("lunar_ring")
    val leather = find("suqka_hide")
    val needle = find("needle")
    val thread = find("thread")
    val hammer = find("hammer")
    val imcando_hammer = find("imcando_hammer")
    val seal = find("lunar_seal_of_passage")
}

internal object IsleTimers : TimerReferences() {
    /** Custom timer (65660): Lunar Isle town-entry check at 125. */
    val town = find("lunar_town_entry")
}

internal object IsleVarBits : VarBitReferences() {
    val ring_intro = find("lunar_monk_ring_intro")
    val ring_given = find("lunar_pt2_oneiro_given_ring")
}
