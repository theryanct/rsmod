package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.content.ContentReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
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
constructor(private val locTypes: LocTypeList, private val objTypes: ObjTypeList) {
    private lateinit var quest: QuestDef
    private val dialogue: QuestDialogue by lazy {
        QuestDialogue.load(LunarIsleHooks::class.java, "lunar_diplomacy")
    }

    fun hooks(quest: QuestDef): QuestSpecHooks {
        this.quest = quest
        return QuestSpecHooks().apply { action(MINE_ORE) { mineOre() } }
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@LunarIsleHooks.quest = quest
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
        /** Gathering the Lunar equipment (Quest Helper: 155 until the hand-in). */
        private const val SUIT_STAGE = 155
        private const val MINING_LEVEL = 60
        /** Wiki: "Dig on the blue flowers to the very south-west of the island". */
        private val RING = CoordGrid(2078, 3863, 0)
    }
}

internal object IsleContent : ContentReferences() {
    val pickaxe = find("mining_pickaxe")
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
}

internal object IsleVarBits : VarBitReferences() {
    val ring_intro = find("lunar_monk_ring_intro")
    val ring_given = find("lunar_pt2_oneiro_given_ring")
}
