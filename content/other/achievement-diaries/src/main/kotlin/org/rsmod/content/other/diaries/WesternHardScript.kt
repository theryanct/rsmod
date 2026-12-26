package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.hands
import org.rsmod.api.player.hat
import org.rsmod.api.player.legs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.torso
import org.rsmod.api.player.worn.EquipmentChecks
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Western Provinces Achievement Diary, Hard tier (skilling 2026-12-07): the Elder Gnome child's
 * Hard claim ([WESTERN_HARD_CLAIM], wired into WesternEasyScript's taskmaster; Western banner 3 +
 * the hard lamp), the elf kill and the veteran lander. The other tasks are hooked where their
 * content is: Cooking (monkfish in Piscatoris), Falconry (dashing kebbit), Woodcutting + Firemaking
 * (mahogany on Ape Atoll), Mining (adamantite in Tirannwn), Farming (the Lletya palm's health),
 * Construction (Isafdar painting), MagicUtilityScript (Ape Atoll Teleport) and Thieving (gnome).
 *
 * - "Kill an Elf with a Crystal bow." (an Elf Warrior or Elf Archer, Quest Helper's
 *   mourning_guard_range step; any crystal bow wielded at the kill)
 * - "Complete a Veteran game of Pest Control." Stand-in (as WesternMediumScript's intermediate
 *   lander, Ryan Easy rule; Pest Control is BACKLOG): crossing the veteran lander's gangplank at
 *   combat 100 (Wiki "Pest Control").
 *
 * - "Claim a Chompy bird hat from Rantz after registering at least 300 kills." Stand-in (Ryan Easy
 *   rule, manager 2026-12-07): Rantz's Claim-hats (WesternEasyScript) ticks it, no kill count.
 *
 * The Ape Atoll Agility Course lap is hooked in Agility. "Kill Zulrah.": her kill, in any of her three forms (her
 * npc stays her green one: content/bosses zulrah).
 */
class WesternHardScript
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, WesternHardLocs.veteran_gangplank, "Cross") { boardVeteranLander() }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<HeldEquipEvents.WearposChange> { checkVoidSet(player) }
        logger.info { "diary perk Western Hard (crystal halberd, Ape Atoll door, Void upgrade, hunting ground, Piscatoris teleport) blocked: not built" }
    }

    /** Stand-in (Ryan Easy rule): see the class KDoc. The player stays on the pier. */
    private fun ProtectedAccess.boardVeteranLander() {
        if (PlayerSkillXP.calculateCombatLevel(player) < VETERAN_COMBAT) {
            mes("You need a combat level of 100 to board this lander.") // Authored (not Wiki).
            return
        }
        diaries.complete(player, DiaryTask.WesternVeteranPest)
        mes("The Void Knights thank you for helping defend the outpost.") // Authored (not Wiki).
    }

    /** Western Elite: "Equip any complete void set." (any void helm, top, robe and gloves) */
    private fun checkVoidSet(player: Player) {
        val helm = player.hat
        val anyHelm =
            EquipmentChecks.isVoidMeleeHelm(helm) ||
                EquipmentChecks.isVoidRangerHelm(helm) ||
                EquipmentChecks.isVoidMageHelm(helm)
        if (
            anyHelm &&
                EquipmentChecks.isVoidTop(player.torso) &&
                EquipmentChecks.isVoidRobe(player.legs) &&
                EquipmentChecks.isVoidGloves(player.hands)
        ) {
            diaries.complete(player, DiaryTask.WesternVoidSet)
        }
    }

    private fun killed(npc: Npc, hero: Player) {
        // Western Elite: "Kill the Thermonuclear Smoke Devil."
        if (npc.type.name == THERMY) diaries.complete(hero, DiaryTask.WesternThermy)
        // Western Hard: "Kill Zulrah."
        if (npc.type.internalName == ZULRAH) diaries.complete(hero, DiaryTask.WesternZulrah)
        if (WesternHardNpcs.elves.none { it.id == npc.id }) return
        val weapon = hero.worn[Wearpos.RightHand.slot]?.let { objTypes[it] } ?: return
        val name = weapon.internalName.orEmpty()
        if (name.contains("crystal_bow") && !name.contains("inactive")) {
            diaries.complete(hero, DiaryTask.WesternElfCrystalBow)
        }
    }

    companion object {
        const val THERMY = "Thermonuclear smoke devil"
        const val ZULRAH = "snakeboss_boss_ranged"

        /** Wiki "Pest Control": the veteran lander's combat level. */
        const val VETERAN_COMBAT = 100

        /** Transcript:Elder Gnome child, "Hard tasks completed". */
        internal val WESTERN_HARD_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Hard,
                reward = WesternHardObjs.western_banner_3,
                lamp = WesternHardObjs.hard_lamp,
                claimAsk = "I've completed all of the hard tasks in my Western achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here.
                previousIncomplete =
                    "You need to complete all of the easy and medium tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Western banner for you. Ilfeen of the Elves can now enchant your " +
                            "crystal seed into a Halberd, a locked door under Ape Atoll has been unlocked, The " +
                            "Void Knights can now upgrade your",
                        "Void armour, the Hunter master in the Feldip hills will allow you to hunt in his " +
                            "private hunting ground, teleport crystals can now hold 5 charges, Rantz will provide " +
                            "you with 100 ogre arrows every day and the banner will",
                        "teleport you to Piscatoris once per day.",
                    ),
            )
        }

        /** Transcript:Elder Gnome child, "Elite tasks completed". */
        internal val WESTERN_ELITE_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Elite,
                reward = WesternHardObjs.western_banner_4,
                lamp = WesternHardObjs.elite_lamp,
                claimAsk = "I've completed all of the elite tasks in my Western achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here.
                previousIncomplete =
                    "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite task set.",
                granted = "I can see that, well done! You've completed all of the tasks in the Western Provinces! Here's your reward!",
                claimed =
                    listOf(
                        // The transcript's "[Nieve/Steve]": Nieve (the Slayer master before Monkey Madness II).
                        "I've upgraded your Western banner for you. Two Chompy birds will now always appear and " +
                            "they have a chance of dropping a pet, Nieve will reward your slayer assignments with " +
                            "more points and Rantz will provide",
                        "you with 150 free ogre arrows every day. The banner will teleport you to Piscatoris as " +
                            "much as you desire and you may resurrect once per day while battling Zulrah.",
                    ),
            )
        }
    }
}

internal object WesternHardLocs : LocReferences() {
    val veteran_gangplank = find("pest_lander_gangplank_3")
}

internal object WesternHardNpcs : NpcReferences() {
    val elves =
        listOf(
            find("mourning_guard_melee"),
            find("mourning_guard_melee2"),
            find("mourning_guard_range"),
            find("mourning_guard_range2"),
        )
}

internal object WesternHardObjs : ObjReferences() {
    val western_banner_3 = find("western_banner_hard")
    val hard_lamp = find("diary_hard_lamp")
    val western_banner_4 = find("western_banner_elite")
    val elite_lamp = find("diary_elite_lamp")
}
