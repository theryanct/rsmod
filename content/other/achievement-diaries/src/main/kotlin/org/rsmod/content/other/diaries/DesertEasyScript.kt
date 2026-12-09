package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kharidian Desert Achievement Diary, Easy tier: Jarr's claim (Transcript:Jarr), the vulture kill and
 * the Kalphite Hive's potato cacti. The other tasks are hooked where their content is: Hunter
 * (golden warbler), Mining (Uzer clay), KalphiteQueen (the burrow), ShantayPass (desert robes),
 * Zahur (herb cleaning), Pyramid (Simon's artefacts), PyramidPlunderScript (the first room's
 * sarcophagus), CactusCutting (waterskin), MagicCarpets (Shantay Pass to Pollnivneach).
 *
 * Easy perks: Simon buys noted artefacts (Pyramid). Not built: Pharaoh's sceptre charging (no
 * sceptre charging yet) and noted desert goat horn drops.
 */
class DesertEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val jarr by lazy {
        DiaryTaskmaster(diaries, JARR, DesertObjs.amulet_1, DesertObjs.easy_lamp, higherTiers = listOf(mediumClaim, hardClaim, eliteClaim))
    }

    /** Transcript:Jarr, "Medium tasks completed". */
    private val mediumClaim by lazy {
        TierClaim(
            tier = DiaryTier.Medium,
            reward = DesertObjs.amulet_2,
            lamp = DesertObjs.medium_lamp,
            claimAsk = "I've completed all of the medium tasks in my Desert achievement diary!",
            previousIncomplete = "You need to complete all of the easy tasks too before I can reward you for the more difficult sets.",
            claimed =
                listOf(
                    "I've upgraded your Desert amulet for you. You can now charge a Pharaoh's sceptre with 25 charges and the amulet will teleport you to Nardah once per day."
                ),
        )
    }

    /** Transcript:Jarr, "Hard tasks completed". */
    private val hardClaim by lazy {
        TierClaim(
            tier = DiaryTier.Hard,
            reward = DesertObjs.amulet_3,
            lamp = DesertObjs.hard_lamp,
            claimAsk = "I've completed all of the hard tasks in my Desert achievement diary!",
            // Authored (not Wiki): the transcript has {{tmissing}} here (as for Medium).
            previousIncomplete =
                "You need to complete all of the easy and medium tasks too before I can reward you for the more difficult sets.",
            claimed =
                listOf(
                    "I've upgraded your Desert amulet for you. You can now charge a Pharaoh's sceptre with 50 charges, you can adjust your Camulet to teleport you above the temple and the Nardah herbalist will create unfinished",
                    "potions for you.",
                    "All rides on a magic carpet are now free and you'll receive extra Agility experience from the Pollnivneach rooftop course.",
                ),
        )
    }

    /** Transcript:Jarr, "Elite tasks completed". */
    private val eliteClaim by lazy {
        TierClaim(
            tier = DiaryTier.Elite,
            reward = DesertObjs.amulet_4,
            lamp = DesertObjs.elite_lamp,
            claimAsk = "I've completed all of the elite tasks in my Desert achievement diary!",
            // Authored (not Wiki): the transcript has {{tmissing}} here (as for Medium).
            previousIncomplete =
                "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite set.",
            claimed =
                listOf(
                    "I've upgraded your Desert amulet for you. You can now charge a Pharaoh's sceptre with 100 charges, the amulet will protect you from desert heat at all times, a shortcut has been opened in the Kalphite hive and the",
                    "amulet will teleport you to Nardah and the kalphite hive to the East of the Shantay Pass as much as you desire. I've also negotiated completely free passage through the Shantay passes here and at the Ruins of",
                    "Unkah.",
                ),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, DesertNpcs.jarr) { with(jarr) { talk(it) } } }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
    }

    private fun killed(npc: Npc, hero: Player) {
        // "Kill a Vulture." (Quest Helper: rag_vulture or its flying form).
        if (DesertNpcs.vultures.any { it.id == npc.id }) diaries.complete(hero, DiaryTask.DesertVulture)
        // Desert Medium: "Slay a desert lizard." (the three large lizard forms, Wiki "Desert lizard").
        if (DesertNpcs.desert_lizards.any { it.id == npc.id }) diaries.complete(hero, DiaryTask.DesertLizard)
        // Desert Hard: "Kill the Kalphite Queen." Only the airborne form's death is a kill (the crawling
        // form transmogs instead of dying), so either type id here is the finished fight.
        if (npc.id in DesertNpcs.kalphite_queen) diaries.complete(hero, DiaryTask.DesertKalphiteQueen)
        // Desert Hard: "Slay a Dust Devil in the desert cave with a Slayer helmet equipped." (Quest
        // Helper's smoke zone; any Slayer helmet or recolour, imbued or not).
        if (npc.id == DesertNpcs.dust_devil.id && inSmokeDungeon(npc.coords) && wearsSlayerHelm(hero)) {
            diaries.complete(hero, DiaryTask.DesertDustDevil)
        }
        // Desert Hard: "Defeat a Locust Rider with Keris." (Wiki note: the keris or a keris partisan
        // only has to be wielded as it dies.)
        if (npc.id in DesertNpcs.locust_riders && wieldsKeris(hero)) diaries.complete(hero, DiaryTask.DesertLocustRider)
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        // "Collect 5 Potato Cacti from the Kalphite Hive." (Quest Helper's hive zone, level 2).
        if (obj == DesertObjs.potato_cactus.id && inHive(at)) {
            diaries.progress(player, DiaryTask.DesertPotatoCacti, need = 5)
        }
    }

    private companion object {
        fun inHive(c: CoordGrid): Boolean = c.level == 2 && c.x in 3454..3520 && c.z in 9473..9531

        fun inSmokeDungeon(c: CoordGrid): Boolean = c.level == 0 && c.x in 3166..3332 && c.z in 9344..9408

        fun wieldsKeris(player: Player): Boolean {
            val weapon = player.worn[Wearpos.RightHand.slot] ?: return false
            return weapon.id in DesertObjs.kerises
        }

        fun wearsSlayerHelm(player: Player): Boolean {
            val hat = player.worn[Wearpos.Hat.slot] ?: return false
            return hat.id in DesertObjs.slayer_helms
        }

        val JARR =
            TaskmasterText(
                npcName = "Jarr",
                rewardNoun = "amulet",
                region = DiaryRegion.Desert,
                whoAmI = "I'm Jarr, the taskmaster for the Kharidian Desert Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the Kharidian " +
                            "Desert it can help you discover some quite useful things. Eventually, with enough " +
                            "exploration, the inhabitants will reward you.",
                        "You can see the list of tasks on the side-panel.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Desert amulets, which match up with the four levels of " +
                            "difficulty. Each has the same rewards as the previous level and some additional " +
                            "benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Desert, you can charge a Pharaoh's " +
                                "sceptre with 10 charges, Simon Templeton will purchase artefacts in banknote " +
                                "form and Desert goat horns are dropped as notes."
                        ),
                        listOf(
                            "In addition to the easy rewards, you can charge a Pharaoh's sceptre with 25 charges " +
                                "and the amulet will teleport you to Nardah once per day."
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you can charge a Pharaoh's sceptre with " +
                                "50 charges, you can adjust your Camulet to teleport you above the temple and the " +
                                "Nardah herbalist will create unfinished potions",
                            "for you, as well as cleaning noted herbs for the usual herb cleaning fee.",
                            "All your rides on a magic carpet are free and you'll receive extra Agility experience " +
                                "from the Pollnivneach rooftop course.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, you can charge a Pharaoh's sceptre with " +
                                "100 charges, the amulet will protect you from desert heat at all times, a shortcut " +
                                "opens up in the Kalphite hive and the amulet will",
                            "teleport you to Nardah and the kalphite hive to the East of the Shantay Pass as much " +
                                "as you desire. You'll also get completely free passage through the Shantay passes " +
                                "here and at the Ruins of Unkah.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Desert so they're ticked off, then come and speak to me for " +
                        "your rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "This amulet is a symbol of your exploration of the Kharidian Desert. You can now charge a " +
                            "Pharaoh's sceptre with 10 charges, Simon Templeton will purchase artefacts in " +
                            "banknote form and Desert goat horns are",
                        "dropped as notes.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your amulet, come back to me to reclaim it.",
            )
    }
}

internal object DesertNpcs : NpcReferences() {
    val jarr = find("jarr_desert_diary")
    val vultures = listOf(find("rag_vulture"), find("rag_vulture_flying"))
    private val kq_crawling = find("kalphite_queen")
    private val kq_airborne = find("kalphite_flyingqueen")
    val kalphite_queen: Set<Int> by lazy { setOf(kq_crawling.id, kq_airborne.id) }
    val dust_devil = find("slayer_dustdevil")
    private val riders =
        listOf(find("contact_locust_lance"), find("contact_locust_bow"), find("contact_locust_lance_b"), find("contact_locust_bow_b"))
    val locust_riders: Set<Int> by lazy { riders.map { it.id }.toSet() }
    val desert_lizards =
        listOf(find("slayer_lizard_large1_green"), find("slayer_lizard_large2_sandy"), find("slayer_lizard_large3_sandy"))
}

internal object DesertObjs : ObjReferences() {
    val amulet_1 = find("desert_amulet_easy")
    val easy_lamp = find("diary_easy_lamp")
    val amulet_2 = find("desert_amulet_medium")
    val medium_lamp = find("diary_med_lamp")
    val amulet_3 = find("desert_amulet_hard")
    val hard_lamp = find("diary_hard_lamp")
    val amulet_4 = find("desert_amulet_elite")
    val elite_lamp = find("diary_elite_lamp")
    val potato_cactus = find("cactus_potato")
    private val helm_variants =
        listOf("", "_black", "_green", "_red", "_purple", "_turquoise", "_hydra", "_twisted", "_jad", "_verzik", "_zuk", "_araxyte", "_hooded")
    private val helms = helm_variants.flatMap { listOf(find("slayer_helm$it"), find("slayer_helm_i$it")) }
    private val keris_types =
        listOf("contact_keris", "contact_keris_p", "contact_keris_p+", "contact_keris_p++", "keris_partisan",
            "keris_partisan_breach", "keris_partisan_corruption", "keris_partisan_sun", "keris_partisan_amascut").map { find(it) }
    val kerises: Set<Int> by lazy { keris_types.map { it.id }.toSet() }
    val slayer_helms: Set<Int> by lazy { helms.map { it.id }.toSet() }
}
