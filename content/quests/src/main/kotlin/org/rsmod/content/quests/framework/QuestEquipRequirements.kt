package org.rsmod.content.quests.framework

import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.worn.EquipRequirements
import org.rsmod.content.other.teleportjewellery.MythicalCapeGate
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Ds2Release
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.legends.LegendsQuest.Companion.LEGENDS_QUEST
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.regicide.Regicide.Companion.REGICIDE
import org.rsmod.content.quests.rovingelves.RovingElves.Companion.ROVING_ELVES
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Quest requirements to equip items (OSRS Wiki, checked 2026-12-09; the cache has none, OSRS
 * checks them server-side), enforced by api [EquipRequirements] while QuestGates is on. Variants
 * (trimmed, gilded, heraldic, god, ornament, poisoned, charge states) share their base item's
 * requirement, as the Wiki gives for (g)/(t)/(or). Levels the cache's statreq params already carry
 * (e.g. 60 Attack) stay there; only levels the cache doesn't hold are added (crystal: 50 Agility).
 * Failure lines are authored (the Wiki gives none).
 */
public object QuestEquipRequirements {
    private class Gate(val quest: QuestDef, val verb: String, val objs: List<String>, val message: String? = null)

    private val gates: List<Gate> =
        listOf(
            Gate(LOST_CITY, "wield", listOf("dragon_longsword", "dragon_dagger", "dragon_dagger_p", "dragon_dagger_p+", "dragon_dagger_p++")),
            Gate(
                DRAGON_SLAYER,
                "wear",
                listOf(
                    "rune_platebody", "rune_platebody_gold", "rune_platebody_trim", "rune_platebody_zamorak",
                    "rune_platebody_saradomin", "rune_platebody_guthix", "rune_platebody_ancient",
                    "rune_platebody_armadyl", "rune_platebody_bandos", "rune_platebody_goldplate",
                    "rune_platebody_h1", "rune_platebody_h2", "rune_platebody_h3", "rune_platebody_h4",
                    "rune_platebody_h5", "dragonhide_body", "dragonhide_body_trim", "dragonhide_body_trim_gold",
                    "dragon_platebody", "dragon_platebody_gold",
                ),
            ),
            Gate(LEGENDS_QUEST, "wield", listOf("dragon_sq_shield", "dragon_sq_shield_gold")),
            Gate(REGICIDE, "wield", listOf("dragon_halberd")),
            Gate(HEROES_QUEST, "wield", listOf("dragon_battleaxe", "dragon_mace")),
            Gate(MONKEY_MADNESS_I, "wield", listOf("dragon_scimitar", "dragon_scimitar_ornament")),
            // The Fremennik Trials (Wiki 12-09): Warrior/Berserker/Archer/Farseer helms (45 Defence
            // in the cache statreqs) and the Fremennik blade (30 Attack).
            Gate(
                FREMENNIK_TRIALS,
                "wear",
                listOf("viking_helmet_slash", "viking_helmet_crush", "viking_helmet_range", "viking_helmet_magic"),
            ),
            Gate(FREMENNIK_TRIALS, "wield", listOf("viking_sword")),
            // Zogre Flesh Eaters: the inoculation bracelet, with the Wiki's own refusal line.
            Gate(
                ZOGRE,
                "wear",
                listOf("jewl_bracelet_of_innoculation"),
                "You need to have completed the Zogre Flesh Eaters quest to wear a bracelet of inoculation.",
            ),
            // Recruitment Drive: initiate sallet / hauberk / cuisse.
            Gate(RECRUITMENT_DRIVE, "wear", listOf("basic_tk_helm", "basic_tk_body", "basic_tk_legs")),
            // The Slug Menace: proselyte sallet / hauberk / cuisse / tasset.
            Gate(SLUG_MENACE, "wear", listOf("basic_tk_rank2_helm", "basic_tk_rank2_body", "basic_tk_rank2_legs", "basic_tk_rank2_plateskirt")),
            Gate(
                ROVING_ELVES,
                "wield",
                listOf("crystal_bow", "crystal_bow_inactive", "crystal_bow_2500", "crystal_shield", "crystal_shield_inactive", "crystal_shield_2500"),
            ),
        )

    /** Crystal bow / shield: 50 Agility (Wiki), which the cache statreqs don't list. */
    private val crystal = gates.last().objs

    /** Every gated obj -> its quest (tests). */
    public val questFor: Map<String, QuestDef> by lazy { gates.flatMap { g -> g.objs.map { it to g.quest } }.toMap() }

    public fun install() {
        for (g in gates) {
            val req =
                EquipRequirements.Requirement(
                    key = "quest:${g.quest.name}",
                    message = g.message ?: "You need to complete ${g.quest.name} to ${g.verb} this.",
                ) { player -> player.isQuestComplete(g.quest) }
            g.objs.forEach { EquipRequirements.register(it, req) }
        }
        val agility =
            EquipRequirements.Requirement(key = "skill:agility:50", message = "You need an Agility level of 50 to wield this.") {
                it.statBase(stats.agility) >= 50
            }
        crystal.forEach { EquipRequirements.register(it, agility) }
        // Mythical cape (Wiki: "can only be worn by those who have completed the Dragon Slayer II quest"; bought from
        // Jack at the Mythical Cape Store in the Myths' Guild for 10,000 coins). While the quest's release is closed it
        // can't be finished here, so the cape stays locked for everyone (lock on sight).
        val ds2 = EquipRequirements.Requirement(key = "quest:Dragon Slayer II", message = DS2_MESSAGE) { canWearDs2(it) }
        UNBUILT_DS2.forEach { EquipRequirements.register(it, ds2) }
        // Its teleports (held, worn, mounted): open to every owner while the release is closed; once it is open,
        // only after the quest (Wiki: the guild is the quest's reward), while the player's QuestGates is on, as the
        // equip requirements are.
        MythicalCapeGate.register { player -> if (canTeleportDs2(player)) null else DS2_TELEPORT_MESSAGE }
    }

    /** Wearing a Dragon Slayer II item: only once the quest can be finished here, and then after it. */
    public fun canWearDs2(player: Player): Boolean = Ds2Release.open && player.isQuestComplete(DRAGON_SLAYER_II)

    /** The mythical cape's teleports: no check while the release is closed or QuestGates is off; else after the quest. */
    public fun canTeleportDs2(player: Player): Boolean =
        !Ds2Release.open || !player.isFeatureOn(Feature.QuestGates) || player.isQuestComplete(DRAGON_SLAYER_II)

    /** Dragon Slayer II's equip-locked items: locked for everyone until the release opens, then after the quest. */
    public val UNBUILT_DS2: List<String> = listOf("mythical_cape")
    public const val DS2_MESSAGE: String = "You need to complete Dragon Slayer II to wear this."
    // Authored (not Wiki): the Wiki gives no line for the teleport.
    public const val DS2_TELEPORT_MESSAGE: String = "You need to complete Dragon Slayer II to use this teleport."
}

/** Installs [QuestEquipRequirements] at startup. */
public class QuestEquipRequirementsScript : PluginScript() {
    override fun ScriptContext.startup() {
        QuestEquipRequirements.install()
    }
}
