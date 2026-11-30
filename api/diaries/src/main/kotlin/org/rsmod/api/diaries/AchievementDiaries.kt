package org.rsmod.api.diaries

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

/**
 * Achievement Diaries (Ryan 2026-11-29, P2b: Easy tiers, Ardougne first).
 *
 * Per-task progress lives in each region's cache task varps (`ardounge_achievement_diary`, sic:
 * server-only, no cs2 reads them, saved as Perm varps); [DiaryTask.bit] is the real OSRS bit
 * (Quest Helper diary helpers).
 * The client's diary tab draws from the per-tier count varbits (`ardougne_easy_count`, out of the
 * cs2 `diary_completion_info` totals) and the reward varbits; [complete] keeps both in step and
 * [recount] rebuilds them from the task bits (login), so they can't drift.
 *
 * Content calls [complete] from the task's real path (idempotent: a done task does nothing).
 * Inject it (one per injector: no static state).
 */
@Singleton
public class AchievementDiaries @Inject constructor() {
    /** Marks [task] done for [player]: the Wiki messages, the tab count, the tier flag. */
    public fun complete(player: Player, task: DiaryTask) {
        if (isDone(player, task)) return
        val region = task.region
        val varp = region.taskVarp(task.bit)
        val value = player.vars[varp] or (1 shl (task.bit % BITS))
        VarPlayerIntMapSetter.set(player, varp, value)
        if (player.vars[region.started] == 0) VarPlayerIntMapSetter.set(player, region.started, 1)
        // OSRS game messages (the chat lines RuneLite's diary tracking reads).
        player.mes(
            "Well done! You have completed ${task.tier.article} ${task.tier.label} task in the " +
                "${region.areaName} area. Your Achievement Diary has been updated."
        )
        recountTier(player, region, task.tier)
        if (tierComplete(player, region, task.tier)) {
            player.mes(
                "Congratulations! You have completed all of the ${task.tier.label} tasks in the " +
                    "${region.areaName} area. ${region.claimHint}"
            )
        }
    }

    public fun isDone(player: Player, task: DiaryTask): Boolean =
        player.vars[task.region.taskVarp(task.bit)] and (1 shl (task.bit % BITS)) != 0

    /** [region]'s raw task bits (both task varps, the second shifted by 32): tests pin them. */
    public fun taskBits(player: Player, region: DiaryRegion): Long {
        val varps = DiaryVars.taskVarps.getValue(region)
        return varps.foldIndexed(0L) { i, acc, varp ->
            acc or ((player.vars[varp].toLong() and 0xFFFFFFFFL) shl (i * BITS))
        }
    }

    public fun doneCount(player: Player, region: DiaryRegion, tier: DiaryTier): Int =
        DiaryTask.of(region, tier).count { isDone(player, it) }

    public fun tierComplete(player: Player, region: DiaryRegion, tier: DiaryTier): Boolean {
        val tasks = DiaryTask.of(region, tier)
        return tasks.isNotEmpty() && tasks.all { isDone(player, it) }
    }

    /** Whether [player] claimed [tier]'s reward from the taskmaster. */
    public fun claimed(player: Player, region: DiaryRegion, tier: DiaryTier): Boolean =
        region.tier(tier)?.let { player.vars[it.reward] != 0 } ?: false

    public fun setClaimed(player: Player, region: DiaryRegion, tier: DiaryTier) {
        val vars = region.tier(tier) ?: return
        VarPlayerIntMapSetter.set(player, vars.reward, 1)
    }

    /** Rebuilds every built tier's count / complete varbits from the task bits (login). */
    public fun recount(player: Player) {
        for (region in DiaryRegion.entries) {
            for (tier in DiaryTier.entries) recountTier(player, region, tier)
        }
    }

    private fun recountTier(player: Player, region: DiaryRegion, tier: DiaryTier) {
        val vars = region.tier(tier) ?: return
        if (DiaryTask.of(region, tier).isEmpty()) return
        val count = doneCount(player, region, tier)
        if (player.vars[vars.count] != count) VarPlayerIntMapSetter.set(player, vars.count, count)
        val done = if (tierComplete(player, region, tier)) 1 else 0
        if (player.vars[vars.complete] != done) VarPlayerIntMapSetter.set(player, vars.complete, done)
    }

    private companion object {
        const val BITS = 32
    }
}

public enum class DiaryTier(public val label: String, public val article: String) {
    Easy("easy", "an"),
    Medium("medium", "a"),
    Hard("hard", "a"),
    Elite("elite", "an"),
}

/** A tier's client varbits: the tab's task count, the tier-complete flag, the claimed flag. */
public class DiaryTierVars(
    public val count: VarBitType,
    public val complete: VarBitType,
    public val reward: VarBitType,
)

public enum class DiaryRegion(
    public val areaName: String,
    /** The tier-complete message's second sentence (where to claim). */
    public val claimHint: String,
    /** cs2 `diary_completion_info`'s area index (the diary tab's area_task:taskbox comsub). */
    public val areaIndex: Int,
) {
    Ardougne(
        "Ardougne",
        "Speak to Two-pints at the Flying Horse Inn in East Ardougne to claim your reward.",
        areaIndex = 1,
    ),
    Lumbridge(
        "Lumbridge & Draynor",
        "Speak to Mikasi in Lumbridge to claim your reward.",
        areaIndex = 6,
    ),
    Varrock(
        "Varrock",
        "Speak to Toby in Varrock to claim your reward.",
        areaIndex = 8,
    ),
    Falador(
        "Falador",
        "Speak to Sir Rebral in the courtyard of the White Knights' Castle to claim your reward.",
        areaIndex = 2,
    );

    internal fun taskVarp(bit: Int): VarpType = DiaryVars.taskVarps.getValue(this)[bit / 32]

    public val started: VarBitType
        get() = DiaryVars.started.getValue(this)

    public fun tier(tier: DiaryTier): DiaryTierVars? = DiaryVars.tiers[this]?.get(tier)
}

/**
 * One diary task. [bit] indexes the region's task varps (0-31 the first, 32-63 the second); the
 * layout is the real OSRS one (Quest Helper diary helpers). [text] is the Wiki task line (the journal).
 */
public enum class DiaryTask(
    public val region: DiaryRegion,
    public val tier: DiaryTier,
    public val bit: Int,
    public val text: String,
) {
    // Ardougne Easy (OSRS Wiki "Ardougne Diary" order; bits = real varp bits per Quest Helper ArdougneEasy).
    ArdyCromperty(DiaryRegion.Ardougne, DiaryTier.Easy, 0, "Have Wizard Cromperty teleport you to the Rune Essence mine."),
    ArdyCake(DiaryRegion.Ardougne, DiaryTier.Easy, 1, "Steal a cake from the Ardougne market stalls."),
    ArdySilk(DiaryRegion.Ardougne, DiaryTier.Easy, 2, "Sell silk to the Silk trader in Ardougne for 60 coins each."),
    ArdyAltar(DiaryRegion.Ardougne, DiaryTier.Easy, 4, "Use the altar in East Ardougne's church."),
    ArdyTrawler(DiaryRegion.Ardougne, DiaryTier.Easy, 5, "Go out fishing on the Fishing Trawler."),
    ArdyTrainingCamp(DiaryRegion.Ardougne, DiaryTier.Easy, 6, "Enter the Combat Training Camp north of W. Ardougne."),
    ArdyTindel(DiaryRegion.Ardougne, DiaryTier.Easy, 7, "Have Tindel Marchant identify a rusted sword for you."),
    ArdyLever(DiaryRegion.Ardougne, DiaryTier.Easy, 9, "Use the Ardougne lever to teleport to the Wilderness."),
    ArdyAleck(DiaryRegion.Ardougne, DiaryTier.Easy, 11, "View Aleck's Hunter Emporium in Yanille."),
    ArdyProbita(DiaryRegion.Ardougne, DiaryTier.Easy, 12, "Check what pets you have insured with Probita in Ardougne."),
    // Lumbridge & Draynor Easy (Wiki order; real bits 1-12 per Quest Helper LumbridgeEasy).
    LumbDraynorAgility(DiaryRegion.Lumbridge, DiaryTier.Easy, 1, "Complete a lap of the Draynor Village agility course."),
    LumbCaveBug(DiaryRegion.Lumbridge, DiaryTier.Easy, 2, "Slay a Cave bug beneath Lumbridge Swamp."),
    LumbSedridor(DiaryRegion.Lumbridge, DiaryTier.Easy, 3, "Have Sedridor teleport you to the Rune essence mine."),
    LumbWaterRunes(DiaryRegion.Lumbridge, DiaryTier.Easy, 4, "Craft some water runes from Essence."),
    LumbHans(DiaryRegion.Lumbridge, DiaryTier.Easy, 5, "Learn your age from Hans in Lumbridge."),
    LumbPickpocket(DiaryRegion.Lumbridge, DiaryTier.Easy, 6, "Pickpocket a man or woman in Lumbridge."),
    LumbOak(DiaryRegion.Lumbridge, DiaryTier.Easy, 7, "Chop and burn some oak logs in Lumbridge."),
    LumbZombie(DiaryRegion.Lumbridge, DiaryTier.Easy, 8, "Kill a Zombie in Draynor Sewers."),
    LumbAnchovies(DiaryRegion.Lumbridge, DiaryTier.Easy, 9, "Catch some Anchovies in Al Kharid."),
    LumbBread(DiaryRegion.Lumbridge, DiaryTier.Easy, 10, "Bake some Bread on the Lumbridge kitchen range."),
    LumbIron(DiaryRegion.Lumbridge, DiaryTier.Easy, 11, "Mine some Iron ore at the Al Kharid mine."),
    LumbHam(DiaryRegion.Lumbridge, DiaryTier.Easy, 12, "Enter the H.A.M. Hideout."),
    // Varrock Easy (Wiki order; real bits 1-14 per Quest Helper VarrockEasy).
    VarrockThessalia(DiaryRegion.Varrock, DiaryTier.Easy, 1, "Browse Thessalia's store."),
    VarrockAubury(DiaryRegion.Varrock, DiaryTier.Easy, 2, "Have Aubury teleport you to the Essence mine."),
    VarrockIron(DiaryRegion.Varrock, DiaryTier.Easy, 3, "Mine some Iron in the south-east mining patch near Varrock."),
    VarrockPlank(DiaryRegion.Varrock, DiaryTier.Easy, 4, "Make a normal plank at the Sawmill."),
    VarrockStronghold(DiaryRegion.Varrock, DiaryTier.Easy, 5, "Enter the second level of the Stronghold of Security."),
    VarrockFence(DiaryRegion.Varrock, DiaryTier.Easy, 6, "Jump over the fence south of Varrock."),
    VarrockDyingTree(DiaryRegion.Varrock, DiaryTier.Easy, 7, "Chop down a dying tree in the Lumber Yard."),
    VarrockNewspaper(DiaryRegion.Varrock, DiaryTier.Easy, 8, "Buy a newspaper."),
    VarrockDogBone(DiaryRegion.Varrock, DiaryTier.Easy, 9, "Give a dog a bone!"),
    VarrockBowl(DiaryRegion.Varrock, DiaryTier.Easy, 10, "Spin a bowl on the pottery wheel and fire it in the oven in Barbarian Village."),
    VarrockKudos(DiaryRegion.Varrock, DiaryTier.Easy, 11, "Speak to Haig Halen after obtaining at least 50 Kudos."),
    VarrockEarthRunes(DiaryRegion.Varrock, DiaryTier.Easy, 12, "Craft some Earth runes from Essence."),
    VarrockTrout(DiaryRegion.Varrock, DiaryTier.Easy, 13, "Catch some trout in the River Lum at Barbarian Village."),
    VarrockTeaStall(DiaryRegion.Varrock, DiaryTier.Easy, 14, "Steal from the Tea stall in Varrock."),
    // Falador Easy (Wiki order; real bits 0-10 per Quest Helper FaladorEasy).
    FaladorCrest(DiaryRegion.Falador, DiaryTier.Easy, 0, "Find out what your family crest is from Sir Renitee."),
    FaladorWall(DiaryRegion.Falador, DiaryTier.Easy, 1, "Climb over the western Falador wall."),
    FaladorSarah(DiaryRegion.Falador, DiaryTier.Easy, 2, "Browse Sarah's farm shop."),
    FaladorHaircut(DiaryRegion.Falador, DiaryTier.Easy, 3, "Get a Haircut or a Shave from the Falador Hairdresser."),
    FaladorPump(DiaryRegion.Falador, DiaryTier.Easy, 4, "Fill a bucket from the pump north of Falador west bank."),
    FaladorDuck(DiaryRegion.Falador, DiaryTier.Easy, 5, "Kill a duck in Falador Park."),
    FaladorMindTiara(DiaryRegion.Falador, DiaryTier.Easy, 6, "Make a mind tiara."),
    FaladorEntrana(DiaryRegion.Falador, DiaryTier.Easy, 7, "Take the boat to Entrana."),
    FaladorStrut(DiaryRegion.Falador, DiaryTier.Easy, 8, "Repair a broken strut in the Motherlode Mine."),
    FaladorSecurityBook(DiaryRegion.Falador, DiaryTier.Easy, 9, "Claim a security book from the Security guard at Port Sarim jail."),
    FaladorBluriteLimbs(DiaryRegion.Falador, DiaryTier.Easy, 10, "Smith some Blurite Limbs on Doric's anvil.");

    public companion object {
        public fun of(region: DiaryRegion, tier: DiaryTier): List<DiaryTask> =
            entries.filter { it.region == region && it.tier == tier }
    }
}
