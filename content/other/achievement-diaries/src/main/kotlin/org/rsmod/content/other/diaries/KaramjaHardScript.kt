package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.categories
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Karamja Diary, Hard tier (skilling 2026-12-07; the claim is Pirate Jackie's, BrimhavenArena,
 * Transcript:Pirate Jackie the Fruit). Hooked elsewhere: Eating (an oomlie wrap), Runecraft (nature
 * runes), Cooking (a karambwan cooked thoroughly; the oomlie recipes), Slayer (Duradel's task).
 *
 * - "Become the Champion of the Fight Pits." Stand-in (Ryan minigame rule, manager 2026-12-07;
 *   BACKLOG: the Fight Pits): talking to TzHaar-Mej-Kah, the Wiki's own Deadman Mode wording of the
 *   task ("Speak to TzHaar-Mej-Kah at the Fight Pits").
 * - "Use the crossbow shortcut south of the volcano." Built: the Strong Tree (Wiki "Strong Tree
 *   (Karamja)"), two-way between Musa Point and the harpie bug shore; a crossbow + mith grapple
 *   equipped needs 53 Agility, 42 Ranged, 21 Strength (the task); barehanded 78 Agility (no task).
 * - "Collect 5 palm leaves." Built: the Kharazi Jungle's leafy palm trees ("Shake") drop a palm
 *   leaf; any 5 palm-leaf pickups on Karamja count (Wiki: the same leaf dropped and picked up counts).
 * - "Kill a deathwing in the dungeon under the Kharazi Jungle." / "Kill a metal dragon in Brimhaven
 *   Dungeon." Kill hooks (Quest Helper KaramjaHard's zones).
 * - "Kill a Ket-Zek in the Fight Caves." Kill hook (content/bosses FightCavesScript).
 *
 * Blocked (logged at startup): the deathwing hook
 * waits on the Shaman Caves (Legends' Quest), which have no spawns yet.
 */
class KaramjaHardScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onNpcOpLabel(npcTypes, KaramjaHardNpcs.mej_kah, "Talk-to") { mejKah(it) }
        // Grapple (op1) is fired from range (OSRS): walking stops short of the tree, so bind the approach.
        onApLoc1(KaramjaHardLocs.strong_tree) { if (isWithinApRange(it.loc, GRAPPLE_RANGE)) strongTree() }
        onLocOpLabel(locTypes, KaramjaHardLocs.leafy_palm, "Shake") { shakePalm(it) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        logger.info { "diary task KaramjaDeathwing: hooked, but the Shaman Caves (Legends' Quest) have no deathwing spawns" }
        logger.info { "diary perk Karamja Hard (gloves 3 unlimited Shilo mine teleports, merchant discounts) blocked: not built" }
    }

    /** Stand-in (Ryan minigame rule): Transcript:TzHaar-Mej-Kah's opening and the pit's rules. */
    private suspend fun ProtectedAccess.mejKah(npc: Npc) {
        startDialogue(npc) {
            // The caste is the player's best combat style in OSRS; JalYt-Ket here (authored).
            chatNpc(neutral, "You want help JalYt-Ket-${player.displayName}?")
            chatPlayer(quiz, "What is this place?")
            chatNpc(
                neutral,
                "This is the fight pit, TzHaar-Xil made it for their sport but many JalYt come here to " +
                    "fight too. If you are wanting to fight then enter the cage, you will be summoned " +
                    "when next round is ready to begin.",
            )
            chatPlayer(quiz, "Are there any rules?")
            chatNpc(
                neutral,
                "No rules, you use whatever you want. Last person standing wins and is declared " +
                    "champion, they stay in the pit for next fight.",
            )
        }
        diaries.complete(player, DiaryTask.KaramjaFightPits)
    }

    /** Wiki "Strong Tree (Karamja)": see the class KDoc. Two-way; landing tiles authored. */
    private suspend fun ProtectedAccess.strongTree() {
        val c = player.coords
        if (c.level != 0 || c.x !in 2866..2882 || c.z !in 3120..3145) {
            mes("I can't do that from here, get closer.") // Wiki "Strong Tree (Karamja)".
            return
        }
        val weapon = player.worn[Wearpos.RightHand.slot]?.let { objTypes[it] }
        val grapple = player.worn[Wearpos.Quiver.slot].isType(KaramjaHardObjs.mith_grapple)
        val equipped = weapon != null && weapon.isCategoryType(categories.crossbow) && grapple
        if (equipped) {
            if (player.agilityLvl < GRAPPLE_AGILITY || player.rangedLvl < GRAPPLE_RANGED || player.strengthLvl < GRAPPLE_STRENGTH) {
                mes("You need 53 Agility, 42 Ranged and 21 Strength to use this shortcut.") // Authored (not Wiki).
                return
            }
        } else if (player.agilityLvl < BAREHANDED_AGILITY) {
            mes("You need a crossbow and a mith grapple equipped, or 78 Agility, to cross here.") // Authored (not Wiki).
            return
        }
        val north = c.z >= TREE_Z
        if (equipped) anim(KaramjaHardSeqs.fire_grapple)
        delay(2)
        telejump(if (north) SOUTH_LANDING else NORTH_LANDING)
        if (equipped) diaries.complete(player, DiaryTask.KaramjaStrongTree)
    }

    /** Wiki "Palm leaf": shaking a leafy palm tree; the leaf falls at the player's feet (authored). */
    private fun ProtectedAccess.shakePalm(loc: BoundLocInfo) {
        objRepo.add(KaramjaHardObjs.palm_leaf, player.coords, LEAF_DURATION, player)
        locRepo.change(loc, KaramjaHardLocs.leafy_palm_bare, PALM_REGROW_TICKS)
        mes("You shake the tree and a palm leaf falls to the ground.") // Authored (not Wiki).
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        // Karamja Hard: "Collect 5 palm leaves." (anywhere on Karamja; authored bounds)
        if (obj == KaramjaHardObjs.palm_leaf.id && at.level == 0 && at.x in 2688..2975 && at.z in 2880..3239) {
            diaries.complete(player, DiaryTask.KaramjaPalmLeaves)
        }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        // "Kill a Ket-Zek in the Fight Caves." (either cache form; the cave is 2368-2431 x 5056-5119).
        if (npc.type.internalName?.startsWith(KET_ZEK) == true && c.x in 2368..2431 && c.z in 5056..5119) {
            diaries.complete(hero, DiaryTask.KaramjaKetZek)
        }
        // Quest Helper KaramjaHard's brimhavenDungeon zone (2560-2752 x 9411-9599, levels 0-2).
        if (KaramjaHardNpcs.metal_dragons.any { it.id == npc.id } && c.x in 2560..2752 && c.z in 9411..9599) {
            diaries.complete(hero, DiaryTask.KaramjaMetalDragon)
        }
        // Quest Helper KaramjaHard's deathwingArea1-3 (the Shaman Caves).
        val shamanCaves =
            c.level == 0 &&
                ((c.x in 2764..2798 && c.z in 9316..9345) ||
                    (c.x in 2799..2815 && c.z in 9314..9343) ||
                    (c.x in 2748..2818 && c.z in 9272..9313))
        if (npc.id == KaramjaHardNpcs.deathwing.id && shamanCaves) {
            diaries.complete(hero, DiaryTask.KaramjaDeathwing)
        }
    }

    private companion object {
        /** Ket-Zek's cache forms (tzhaar_fightcave_swarm_5a / 5b). */
        const val KET_ZEK = "tzhaar_fightcave_swarm_5"
        /** Wiki "Strong Tree (Karamja)" Agility info. */
        const val GRAPPLE_AGILITY = 53
        const val GRAPPLE_RANGED = 42
        const val GRAPPLE_STRENGTH = 21
        const val BAREHANDED_AGILITY = 78
        const val GRAPPLE_RANGE = 8
        /** The tree's row (cache map: xbows_jungletree_karamja_basic at 2873,3134). */
        const val TREE_Z = 3134
        /** The ends of the cache's xbows_inv_floor_noblock crossing (authored; confirm in-game). */
        val NORTH_LANDING = CoordGrid(2874, 3138, 0)
        val SOUTH_LANDING = CoordGrid(2874, 3128, 0)
        const val LEAF_DURATION = 200
        /** Authored (the Wiki gives no regrow time). */
        const val PALM_REGROW_TICKS = 50
    }
}

internal object KaramjaHardNpcs : NpcReferences() {
    val mej_kah = find("tzhaar_fightpit_master")
    val deathwing = find("deathwing")
    val metal_dragons = listOf(find("bronze_dragon"), find("iron_dragon"), find("steel_dragon"))
}

internal object KaramjaHardLocs : LocReferences() {
    val strong_tree = find("xbows_jungletree_karamja_basic")
    val leafy_palm = find("kharazi_bamboo_tree_base_leafy")
    val leafy_palm_bare = find("kharazi_bamboo_tree_inac")
}

internal object KaramjaHardObjs : ObjReferences() {
    val mith_grapple = find("xbows_grapple_tip_bolt_mithril_rope")
    val palm_leaf = find("palm_leaf")
}

internal object KaramjaHardSeqs : org.rsmod.api.type.refs.seq.SeqReferences() {
    val fire_grapple = find("xbows_human_fire_and_climb_grapple_fast")
}
