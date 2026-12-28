package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fremennik Achievement Diary, Medium tier (skilling 2026-12-06): Thorodin's Medium claim
 * ([FREMENNIK_MEDIUM_CLAIM], wired into NorthWestEasyScript's taskmaster; Fremennik sea boots 2 +
 * the medium lamp), the sea boots' Rellekka teleport, and the tasks whose hook lives here:
 *
 * - "Slay a Brine rat." (any Brine rat kill; they live only in the Brine Rat Cavern)
 * - "Pick up your Pet Rock from your POH Menagerie." (PohMenagerie sets the rock down by a pet
 *   house; picking it up inside a house region ticks it)
 * - "Visit the Lighthouse from Waterbirth island." (built: the fifth sublevel's exit ladder,
 *   `dagexp_exit_ladder` at 1975,4408 plane 3; Wiki "Waterbirth Island Dungeon": needs Horror from
 *   the Deep and "will send them into the Dagannoth [cave] under the Lighthouse")
 *
 * The rest are hooked where their content is (EaglesPeak, Mining, Thieving, FairyRingScript, Hunter).
 */
class FremennikMediumScript
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        onOpLoc1(FremennikMediumLocs.waterbirth_exit_ladder) { lighthouseLadder() }
        for (boots in listOf(FremennikMediumObjs.sea_boots_1, FremennikMediumObjs.sea_boots_2, FremennikMediumObjs.sea_boots_3)) {
            if (!onOpHeldLabel(objTypes, boots, "Teleport") { seaBootsTeleport(boots) }) {
                logger.warn { "Fremennik sea boots: no \"Teleport\" op on ${objTypes[boots].name}." }
            }
        }
        logger.info { "diary perk Fremennik Medium Miscellania approval (+10%) blocked: Managing Miscellania isn't built" }
        logger.info { "diary perk Fremennik lyre imbue (800 / 600 fish) blocked: Fossegrimen's lyre imbue isn't built" }
    }

    private fun killed(npc: Npc, hero: Player) {
        if (npc.id == FremennikMediumNpcs.brine_rat.id) diaries.complete(hero, DiaryTask.FremennikBrineRat)
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        if (obj == FremennikMediumObjs.pet_rock.id && RegionRegistry.inWorkingArea(at)) {
            diaries.complete(player, DiaryTask.FremennikPetRock)
        }
    }

    private suspend fun ProtectedAccess.lighthouseLadder() {
        if (!player.isQuestComplete(HORROR_FROM_THE_DEEP)) {
            mes("You need to complete Horror from the Deep to use this ladder.") // Authored (not Wiki).
            return
        }
        anim(FremennikMediumSeqs.climb_up)
        delay(2)
        telejump(LIGHTHOUSE_CAVE)
        diaries.complete(player, DiaryTask.FremennikLighthouse)
    }

    /**
     * Wiki "Fremennik sea boots": the boots teleport to the Rellekka marketplace (2643,3675), once
     * a day for sea boots 1, three times for sea boots 2 and five for sea boots 3 (Transcript:Thorodin,
     * hard claim; reset 00:00 UTC, [diaryDailyReset]).
     * The day's uses are counted in the cache varbit `fremennik_alternative_teleport` (troll_varbit:
     * every sibling bit is server-set).
     */
    private suspend fun ProtectedAccess.seaBootsTeleport(boots: ObjType) {
        diaryDailyReset()
        val max =
            when (boots.id) {
                FremennikMediumObjs.sea_boots_3.id -> HARD_TELEPORTS
                FremennikMediumObjs.sea_boots_2.id -> MEDIUM_TELEPORTS
                else -> EASY_TELEPORTS
            }
        val used = vars[FremennikMediumVarBits.boots_teleports]
        if (used >= max) {
            mes("Your boots have run out of teleports for today.") // Authored (not Wiki).
            return
        }
        if (AreaBlocks.teleportBlocked(player)) return
        // Wiki "Wilderness": teleports don't work above level 20 (not on the level-30 list).
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        vars[FremennikMediumVarBits.boots_teleports] = used + 1
        anim(CloakSeqs.teleport)
        spotanim(CloakSpots.teleport, height = SPOT_HEIGHT)
        soundSynth(CloakSynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(RELLEKKA_MARKET, radius = 2)
        resetAnim()
        spotanim(null)
    }

    companion object {
        /** HorrorFromTheDeep's BASEMENT: the cave under the lighthouse. // Authored landing tile. */
        val LIGHTHOUSE_CAVE = CoordGrid(2518, 9994, 0)
        val RELLEKKA_MARKET = CoordGrid(2643, 3675, 0)
        const val EASY_TELEPORTS = 1
        const val MEDIUM_TELEPORTS = 3
        const val HARD_TELEPORTS = 5
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92

        /** Transcript:Thorodin, "Medium tasks completed". */
        internal val FREMENNIK_MEDIUM_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Medium,
                reward = FremennikMediumObjs.sea_boots_2,
                lamp = FremennikMediumObjs.medium_lamp,
                claimAsk = "I've completed all of the medium tasks in my Fremennik achievement diary!",
                // Authored (not Wiki): the transcript has {{tmissing}} here; the line is Thorodin's
                // own hard-tier refusal with the tiers changed.
                previousIncomplete = "You need to complete all of the easy tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Fremennik sea boots for you. They can now teleport you here " +
                            "three times per day and have an increased rate of gaining approval with your subjects."
                    ),
            )
        }
    }
}

internal object FremennikMediumNpcs : NpcReferences() {
    val brine_rat = find("olaf2_brine_rats")
}

internal object FremennikMediumLocs : LocReferences() {
    val waterbirth_exit_ladder = find("dagexp_exit_ladder")
}

internal object FremennikMediumObjs : ObjReferences() {
    val sea_boots_1 = find("fremennik_boots_easy")
    val sea_boots_2 = find("fremennik_boots_medium")
    val sea_boots_3 = find("fremennik_boots_hard")
    val medium_lamp = find("diary_med_lamp")
    val pet_rock = find("vt_useless_rock")
}

internal object FremennikMediumSeqs : SeqReferences() {
    val climb_up = find("human_reachforladdertop")
}

internal object FremennikMediumVarBits : VarBitReferences() {
    val boots_teleports = find("fremennik_alternative_teleport")
}
