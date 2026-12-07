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
        val counter = DiaryVars.taskVarbits[task]
        if (counter != null) {
            // Karamja's tasks are one cache varbit each; counted ones (5 bananas) step up to
            // their target and only the last step completes the task.
            VarPlayerIntMapSetter.set(player, counter, minOf(task.target, player.vars[counter] + 1))
            if (!isDone(player, task)) return
        } else {
            val varp = region.taskVarp(task.bit)
            val value = player.vars[varp] or (1 shl (task.bit % BITS))
            VarPlayerIntMapSetter.set(player, varp, value)
        }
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

    /**
     * One step of a counted varp-bit task ("Kill 5 Rock crabs"): a saved 4-bit counter in
     * `diary_counts` (one slot per [COUNTED] task); the [need]th step completes the task.
     */
    public fun progress(player: Player, task: DiaryTask, need: Int) {
        if (isDone(player, task)) return
        val count = minOf(need, readSlot(player, task) + 1)
        writeSlot(player, task, count)
        if (count >= need) complete(player, task)
    }

    /**
     * One part of a "one of each" varp-bit task ("Defeat one of each elemental"): [part] (0 until
     * [parts], at most 4) is set in the task's 4-bit `diary_counts` slot; all [parts] done
     * completes the task.
     */
    public fun progressPart(player: Player, task: DiaryTask, part: Int, parts: Int = COUNTER_BITS) {
        if (isDone(player, task)) return
        require(parts in 1..COUNTER_BITS && part in 0 until parts) { "part $part of $parts" }
        val mask = readSlot(player, task) or (1 shl part)
        writeSlot(player, task, mask)
        if (mask == (1 shl parts) - 1) complete(player, task)
    }

    /** A counted task's steps so far (tests). */
    public fun progressOf(player: Player, task: DiaryTask): Int {
        if (task !in COUNTED) return 0
        return readSlot(player, task)
    }

    /**
     * A [COUNTED] task's 4-bit slot: slot N lives in counts varp N / 8 (`diary_counts`, then
     * `diary_counts2`), bits (N % 8) * 4. Slots 0-7 are where they always were (saves load as-is).
     */
    private fun slotOf(task: DiaryTask): Pair<VarpType, Int> {
        val slot = COUNTED.indexOf(task)
        require(slot >= 0) { "$task has no counter slot" }
        val varp = DiaryVarps.countVarps.getOrNull(slot / SLOTS_PER_VARP)
        checkNotNull(varp) { "$task: counter slot $slot is past the counts varps" }
        return varp to (slot % SLOTS_PER_VARP) * COUNTER_BITS
    }

    private fun readSlot(player: Player, task: DiaryTask): Int {
        val (varp, shift) = slotOf(task)
        return (player.vars[varp] ushr shift) and COUNTER_MASK
    }

    private fun writeSlot(player: Player, task: DiaryTask, value: Int) {
        val (varp, shift) = slotOf(task)
        val old = player.vars[varp]
        VarPlayerIntMapSetter.set(player, varp, (old and (COUNTER_MASK shl shift).inv()) or (value shl shift))
    }

    /** The one done-check (tab, journal, recount, reward): a varbit task's value reached its target. */
    public fun isDone(player: Player, task: DiaryTask): Boolean {
        val counter = DiaryVars.taskVarbits[task]
        if (counter != null) return player.vars[counter] >= task.target
        return player.vars[task.region.taskVarp(task.bit)] and (1 shl (task.bit % BITS)) != 0
    }

    /** A varbit task's raw value (Karamja: the cache varbit), for tests; null for varp-bit tasks. */
    public fun taskValue(player: Player, task: DiaryTask): Int? = DiaryVars.taskVarbits[task]?.let { player.vars[it] }

    /**
     * [region]'s raw task bits (both task varps, the second shifted by 32): tests pin them. For a
     * region whose tasks are varbits (Karamja) this is SYNTHETIC: `1 shl bit` for each done task;
     * tests of those assert [taskValue] (the real varbit) too.
     */
    public fun taskBits(player: Player, region: DiaryRegion): Long {
        val varps = DiaryVars.taskVarps[region]
            ?: return DiaryTask.entries
                .filter { it.region == region && isDone(player, it) }
                .fold(0L) { acc, t -> acc or (1L shl t.bit) }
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

    public companion object {
        private const val BITS = 32
        private const val COUNTER_BITS = 4
        private const val COUNTER_MASK = (1 shl COUNTER_BITS) - 1
        private const val SLOTS_PER_VARP = 32 / COUNTER_BITS

        /** How many [COUNTED] tasks the counts varps hold (tests). */
        public val COUNTER_CAPACITY: Int
            get() = DiaryVarps.countVarps.size * SLOTS_PER_VARP

        /** Varp-bit tasks counted in `diary_counts` (never reorder or insert: slots are saved; append only, 8 slots per counts varp). */
        /** A null keeps a slot another branch has claimed (skilling's Kandarin Medium 7-8, WesternApeTeak 9). */
        public val COUNTED: List<DiaryTask?> =
            listOf(
                DiaryTask.FremennikRockCrabs,
                DiaryTask.FremennikSnapeGrass,
                DiaryTask.KandarinFlax,
                // A part mask, not a count (progressPart).
                DiaryTask.KandarinElementals,
                DiaryTask.WildernessSpiderEggs,
                DiaryTask.DesertClay,
                DiaryTask.DesertPotatoCacti,
                null, // 7: KandarinSuperAntipoison (skilling, Kandarin Medium)
                null, // 8: KandarinBass (skilling, Kandarin Medium)
                null, // 9: WesternApeTeak (skilling)
                // A part mask: Flap, Slap Head, Idea, Stamp performed (progressPart).
                DiaryTask.VarrockStrongholdEmotes,
                // A part mask: yew logs chopped in Varrock (0), then burned atop the church (1).
                DiaryTask.VarrockChurchYew,
                null, // 12: KandarinYewLongbow (skilling, Kandarin Hard)
                null, // 13: KandarinGraniteBody (skilling, Kandarin Hard)
                null, // 14: FremennikJatizsoAddy (skilling, Fremennik Hard)
                null, // 15: WesternApeMahogany (skilling, Western Hard)
                // 16 (diary_counts3): a part mask: crafted (0), strung (1), enchanted (2) in Lumbridge.
                DiaryTask.LumbAmuletOfPower,
            )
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
    ),
    // areaIndex 10: cs2 proc diary_completion_info (2200)'s switch, case 10 -> western_easy_count.
    Western(
        "Western Provinces",
        "Speak to the Elder Gnome child in the Tree Gnome Stronghold to claim your reward.", // Authored (not Wiki).
        areaIndex = 10,
    ),
    Karamja(
        "Karamja",
        "Speak to Pirate Jackie the Fruit in Brimhaven to claim your reward.",
        areaIndex = 0,
    ),
    Kandarin(
        "Kandarin",
        "Speak to The 'Wedge' outside Camelot to claim your reward.",
        areaIndex = 4,
    ),
    Fremennik(
        "Fremennik",
        "Speak to Thorodin south of Rellekka to claim your reward.",
        areaIndex = 3,
    ),
    // areaIndex 11: cs2 proc diary_completion_info (2200)'s switch, case 11 -> kourend_easy_count.
    Kourend(
        "Kourend & Kebos",
        // Authored (not Wiki).
        "Speak to Elise in the Kourend Castle courtyard to claim your reward.",
        areaIndex = 11,
    ),
    // areaIndex 9: cs2 proc diary_completion_info (2200)'s switch, case 9 -> wilderness_easy_count
    // (tools/cache-check/cs2_dump.py <cache> 2200).
    Wilderness(
        "Wilderness",
        // Authored (not Wiki).
        "Speak to the Lesser Fanatic in Edgeville to claim your reward.",
        areaIndex = 9,
    ),
    // areaIndex 7: diary_completion_info (2200) reads morytania_easy_count in the 8th case block,
    // between Lumbridge (6) and Varrock (8) in the game's diary order.
    Morytania(
        "Morytania",
        // Authored (not Wiki).
        "Speak to Le-Sabrè near Canifis to claim your reward.",
        areaIndex = 7,
    ),
    // areaIndex 5: diary_completion_info (2200)'s switch table maps case 5 to the block reading
    // desert_easy_count.
    Desert(
        "Desert",
        // Authored (not Wiki).
        "Speak to Jarr at the Shantay Pass to claim your reward.",
        areaIndex = 5,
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
    /** A varbit task's done value (Karamja's 5 bananas / seaweed); 1 otherwise. */
    public val target: Int = 1,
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
    // Ardougne Medium (Wiki order; real bits 13-21, 23-25 per Quest Helper ArdougneMedium).
    ArdyUnicornPen(DiaryRegion.Ardougne, DiaryTier.Medium, 13, "Enter the Unicorn pen in Ardougne zoo using Fairy rings."),
    ArdyYanilleWall(DiaryRegion.Ardougne, DiaryTier.Medium, 14, "Grapple over Yanille's south wall."),
    ArdyStrawberries(DiaryRegion.Ardougne, DiaryTier.Medium, 15, "Harvest some strawberries from the Ardougne farming patch."),
    ArdyTeleport(DiaryRegion.Ardougne, DiaryTier.Medium, 16, "Cast the Ardougne Teleport spell."),
    ArdyBalloonCastleWars(DiaryRegion.Ardougne, DiaryTier.Medium, 17, "Travel to Castlewars by Hot Air Balloon."),
    ArdyBertSand(DiaryRegion.Ardougne, DiaryTier.Medium, 18, "Claim buckets of sand from Bert in Yanille."),
    ArdyFishingPlatform(DiaryRegion.Ardougne, DiaryTier.Medium, 19, "Catch any fish on the Fishing Platform."),
    ArdyMasterFarmer(DiaryRegion.Ardougne, DiaryTier.Medium, 20, "Pickpocket the master farmer north of Ardougne."),
    ArdyCaveNightshade(DiaryRegion.Ardougne, DiaryTier.Medium, 21, "Collect some Nightshade from the Skavid Caves."),
    ArdySwordchick(DiaryRegion.Ardougne, DiaryTier.Medium, 23, "Kill a swordchick in the Tower of Life."),
    ArdyIbanStaff(DiaryRegion.Ardougne, DiaryTier.Medium, 24, "Equip Iban's upgraded staff or upgrade an Iban staff."),
    ArdyNecromancerIsland(DiaryRegion.Ardougne, DiaryTier.Medium, 25, "Visit the Island East of the Necromancer's Tower."),
    // Ardougne Hard (Wiki order; QH ArdougneHard bits 26-31, then 32-37 in the second varp).
    ArdyTotemRecharge(DiaryRegion.Ardougne, DiaryTier.Hard, 26, "Recharge some Jewellery at the Totem in the Legends Guild."),
    ArdyMagicGuild(DiaryRegion.Ardougne, DiaryTier.Hard, 27, "Enter the Magic Guild."),
    ArdyCastleChest(DiaryRegion.Ardougne, DiaryTier.Hard, 28, "Steal from a chest in Ardougne Castle."),
    ArdyMonkeyCage(DiaryRegion.Ardougne, DiaryTier.Hard, 29, "Have a zookeeper put you in Ardougne Zoo's monkey cage."),
    ArdyWatchtowerTeleport(DiaryRegion.Ardougne, DiaryTier.Hard, 30, "Teleport to the Watchtower."),
    ArdyRedSalamander(DiaryRegion.Ardougne, DiaryTier.Hard, 31, "Catch a Red Salamander."),
    ArdyPalmTree(DiaryRegion.Ardougne, DiaryTier.Hard, 32, "Check the health of a Palm tree near tree gnome village."),
    ArdyPoisonIvy(DiaryRegion.Ardougne, DiaryTier.Hard, 33, "Pick some Poison Ivy berries from the patch south of Ardougne."),
    ArdyMithrilPlatebody(DiaryRegion.Ardougne, DiaryTier.Hard, 34, "Smith a Mithril platebody near Ardougne."),
    ArdyYanillePoh(DiaryRegion.Ardougne, DiaryTier.Hard, 35, "Enter your POH from Yanille."),
    ArdyDragonSqShield(DiaryRegion.Ardougne, DiaryTier.Hard, 36, "Smith a Dragon sq shield in West Ardougne."),
    ArdyDeathRunes(DiaryRegion.Ardougne, DiaryTier.Hard, 37, "Craft some Death runes from Essence."),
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
    // Lumbridge & Draynor Medium (Wiki order and text; real bits 13-24 per Quest Helper LumbridgeMedium).
    LumbAlKharidRooftop(DiaryRegion.Lumbridge, DiaryTier.Medium, 13, "Complete a lap of the Al Kharid agility course."),
    LumbGrappleLum(DiaryRegion.Lumbridge, DiaryTier.Medium, 14, "Grapple across the River Lum."),
    LumbAvaDevice(DiaryRegion.Lumbridge, DiaryTier.Medium, 15, "Purchase an upgraded device from Ava."),
    LumbWizardsFairyRing(DiaryRegion.Lumbridge, DiaryTier.Medium, 16, "Travel to the Wizards' Tower by Fairy ring."),
    LumbTeleport(DiaryRegion.Lumbridge, DiaryTier.Medium, 17, "Cast the Teleport to Lumbridge spell."),
    LumbSalmon(DiaryRegion.Lumbridge, DiaryTier.Medium, 18, "Catch some Salmon in Lumbridge."),
    LumbCoif(DiaryRegion.Lumbridge, DiaryTier.Medium, 19, "Craft a coif in the Lumbridge cow pen."),
    LumbDraynorWillow(DiaryRegion.Lumbridge, DiaryTier.Medium, 20, "Chop some willow logs in Draynor Village."),
    LumbPickpocketMartin(DiaryRegion.Lumbridge, DiaryTier.Medium, 21, "Pickpocket Martin the Master Gardener."),
    LumbChaeldar(DiaryRegion.Lumbridge, DiaryTier.Medium, 22, "Get a slayer task from Chaeldar."),
    LumbPuroImpling(DiaryRegion.Lumbridge, DiaryTier.Medium, 23, "Catch an Essence or Eclectic impling in Puro-Puro."),
    LumbLavaRunes(DiaryRegion.Lumbridge, DiaryTier.Medium, 24, "Craft some Lava runes at the fire altar in Al Kharid."),
    // Lumbridge & Draynor Hard (Wiki order; QH LumbridgeHard bits 25-31, then 32-35 in the second varp).
    LumbBonesToPeaches(DiaryRegion.Lumbridge, DiaryTier.Hard, 25, "Cast Bones to Peaches in Al Kharid palace."),
    LumbJuttingWall(DiaryRegion.Lumbridge, DiaryTier.Hard, 26, "Squeeze past the jutting wall on your way to the cosmic altar."),
    LumbCosmicRunes(DiaryRegion.Lumbridge, DiaryTier.Hard, 27, "Craft 56 Cosmic runes simultaneously from Essence without the use of Extracts."),
    LumbWakaEdgeville(DiaryRegion.Lumbridge, DiaryTier.Hard, 28, "Travel from Lumbridge to Edgeville on a Waka Canoe."),
    LumbTearsOfGuthix(DiaryRegion.Lumbridge, DiaryTier.Hard, 29, "Collect at least 100 Tears of Guthix in one visit."),
    LumbKeldagrimTrain(DiaryRegion.Lumbridge, DiaryTier.Hard, 30, "Take the train from Dorgesh-Kaan to Keldagrim."),
    LumbBarrowsGloves(DiaryRegion.Lumbridge, DiaryTier.Hard, 31, "Purchase some Barrows gloves from the Lumbridge bank chest."),
    LumbBelladonna(DiaryRegion.Lumbridge, DiaryTier.Hard, 32, "Pick some Belladonna from the farming patch at Draynor Manor."),
    LumbMiningHelmet(DiaryRegion.Lumbridge, DiaryTier.Hard, 33, "Light your mining helmet in the Lumbridge castle basement."),
    LumbSmiteAltar(DiaryRegion.Lumbridge, DiaryTier.Hard, 34, "Recharge your prayer at Emir's Arena with Smite activated."),
    LumbAmuletOfPower(DiaryRegion.Lumbridge, DiaryTier.Hard, 35, "Craft, string and enchant an Amulet of Power in Lumbridge."),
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
    // Varrock Medium (Wiki order; real bits 15-16, 18-28 per Quest Helper VarrockMedium).
    VarrockApothecary(DiaryRegion.Varrock, DiaryTier.Medium, 15, "Have the Apothecary in Varrock make you a strength potion."),
    VarrockChampionsGuild(DiaryRegion.Varrock, DiaryTier.Medium, 16, "Enter the Champions' Guild."),
    VarrockKittenColour(DiaryRegion.Varrock, DiaryTier.Medium, 18, "Select a colour for your kitten."),
    VarrockSpiritTree(DiaryRegion.Varrock, DiaryTier.Medium, 19, "Use the spirit tree north of Varrock."),
    VarrockStrongholdEmotes(DiaryRegion.Varrock, DiaryTier.Medium, 20, "Perform the 4 emotes from the Stronghold of Security."),
    VarrockTolna(DiaryRegion.Varrock, DiaryTier.Medium, 21, "Enter the Tolna dungeon after completing A Soul's Bane."),
    VarrockDigsitePendant(DiaryRegion.Varrock, DiaryTier.Medium, 22, "Teleport to the digsite using a Digsite pendant."),
    VarrockTeleportSpell(DiaryRegion.Varrock, DiaryTier.Medium, 23, "Cast the teleport to Varrock spell."),
    VarrockVannaka(DiaryRegion.Varrock, DiaryTier.Medium, 24, "Get a Slayer task from Vannaka."),
    VarrockMahoganyPlanks(DiaryRegion.Varrock, DiaryTier.Medium, 25, "Make 20 Mahogany Planks in one go."),
    VarrockWhiteTreeFruit(DiaryRegion.Varrock, DiaryTier.Medium, 26, "Pick a White tree fruit."),
    VarrockBalloon(DiaryRegion.Varrock, DiaryTier.Medium, 27, "Use the balloon to travel from Varrock."),
    VarrockAgility(DiaryRegion.Varrock, DiaryTier.Medium, 28, "Complete a lap of the Varrock Agility course."),
    // Varrock Hard (Wiki order; real bits 29-38 per Quest Helper VarrockHard: 32+ in the second varp).
    VarrockSpottierCape(DiaryRegion.Varrock, DiaryTier.Hard, 29, "Trade furs with the Fancy Dress Seller for a spottier cape and equip it."),
    VarrockKudos(DiaryRegion.Varrock, DiaryTier.Hard, 30, "Speak to Orlando Smith when you have achieved 153 Kudos."),
    VarrockWakaEdgeville(DiaryRegion.Varrock, DiaryTier.Hard, 31, "Make a Waka Canoe near Edgeville."),
    VarrockPaddewwa(DiaryRegion.Varrock, DiaryTier.Hard, 32, "Teleport to Paddewwa."),
    VarrockSkullSceptre(DiaryRegion.Varrock, DiaryTier.Hard, 33, "Teleport to Barbarian Village with a Skull sceptre."),
    VarrockChurchYew(DiaryRegion.Varrock, DiaryTier.Hard, 34, "Chop some yew logs in Varrock and burn them at the top of the Varrock church."),
    VarrockFancyStone(DiaryRegion.Varrock, DiaryTier.Hard, 35, "Have the Varrock estate agent decorate your house with Fancy Stone."),
    VarrockYewRoots(DiaryRegion.Varrock, DiaryTier.Hard, 36, "Collect at least 2 yew roots from the tree patch in Varrock Palace."),
    VarrockSmiteAltar(DiaryRegion.Varrock, DiaryTier.Hard, 37, "Pray at the altar in Varrock palace with Smite active."),
    VarrockObstaclePipe(DiaryRegion.Varrock, DiaryTier.Hard, 38, "Squeeze through the obstacle pipe in Edgeville dungeon."),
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
    FaladorBluriteLimbs(DiaryRegion.Falador, DiaryTier.Easy, 10, "Smith some Blurite Limbs on Doric's anvil."),
    // Western Provinces Easy (Wiki order and text; real bits 1-11 per Quest Helper WesternEasy).
    WesternLongtail(DiaryRegion.Western, DiaryTier.Easy, 1, "Catch a Copper Longtail."),
    WesternPestControl(DiaryRegion.Western, DiaryTier.Easy, 2, "Complete a novice game of Pest Control."),
    WesternIron(DiaryRegion.Western, DiaryTier.Easy, 3, "Mine some Iron Ore near Piscatoris."),
    WesternGnomeAgility(DiaryRegion.Western, DiaryTier.Easy, 4, "Complete a lap of the Gnome agility course."),
    WesternGnomeball(DiaryRegion.Western, DiaryTier.Easy, 5, "Score a goal in a Gnomeball match."),
    WesternChompyHat(DiaryRegion.Western, DiaryTier.Easy, 6, "Claim any Chompy bird hat from Rantz."),
    WesternPestTeleport(DiaryRegion.Western, DiaryTier.Easy, 7, "Teleport to Pest Control using the Minigame Teleport."),
    WesternSwampToad(DiaryRegion.Western, DiaryTier.Easy, 8, "Collect a swamp toad at the Gnome Stronghold."),
    WesternBrimstail(DiaryRegion.Western, DiaryTier.Easy, 9, "Have Brimstail teleport you to the Essence Mine."),
    WesternOakShortbow(DiaryRegion.Western, DiaryTier.Easy, 10, "Fletch an Oak Shortbow in the Gnome Stronghold."),
    WesternTerrorbird(DiaryRegion.Western, DiaryTier.Easy, 11, "Kill a Terrorbird in the Terrorbird enclosure."),
    // Falador Medium (Wiki order; real bits 11-18, 20-25 per Quest Helper FaladorMedium).
    FaladorLantern(DiaryRegion.Falador, DiaryTier.Medium, 11, "Light a Bullseye lantern at the Chemist's in Rimmington."),
    FaladorTelegrabWine(DiaryRegion.Falador, DiaryTier.Medium, 12, "Telegrab some Wine of Zamorak at the Chaos Temple by the Wilderness."),
    FaladorCrystalChest(DiaryRegion.Falador, DiaryTier.Medium, 13, "Unlock the Crystal chest in Taverley."),
    FaladorScarecrow(DiaryRegion.Falador, DiaryTier.Medium, 14, "Place a Scarecrow in the Falador farm flower patch."),
    FaladorMogre(DiaryRegion.Falador, DiaryTier.Medium, 15, "Kill a Mogre at Mudskipper Point."),
    FaladorRatPits(DiaryRegion.Falador, DiaryTier.Medium, 16, "Visit the Port Sarim Rat Pits."),
    FaladorNorthWall(DiaryRegion.Falador, DiaryTier.Medium, 17, "Grapple up and then jump off the north Falador wall."),
    FaladorPickpocketGuard(DiaryRegion.Falador, DiaryTier.Medium, 18, "Pickpocket a Falador guard."),
    FaladorGuthixAltar(DiaryRegion.Falador, DiaryTier.Medium, 20, "Pray at the Altar of Guthix in Taverley whilst wearing full Initiate."),
    FaladorCraftingGuildGold(DiaryRegion.Falador, DiaryTier.Medium, 21, "Mine some Gold ore at the Crafting Guild."),
    FaladorDwarvenCrevice(DiaryRegion.Falador, DiaryTier.Medium, 22, "Squeeze through the crevice in the Dwarven mines."),
    FaladorTaverleyWillow(DiaryRegion.Falador, DiaryTier.Medium, 23, "Chop and burn some Willow logs in Taverley."),
    FaladorFruitBasket(DiaryRegion.Falador, DiaryTier.Medium, 24, "Craft a fruit basket on the Falador Farm loom."),
    FaladorTeleport(DiaryRegion.Falador, DiaryTier.Medium, 25, "Teleport to Falador."),
    // Falador Hard (Wiki order; real bits 26-36 per Quest Helper FaladorHard: 32+ in the second varp).
    FaladorMindRunes(DiaryRegion.Falador, DiaryTier.Hard, 26, "Craft 140 Mind runes simultaneously from Essence without the use of Extracts."),
    FaladorSaradominCrest(DiaryRegion.Falador, DiaryTier.Hard, 27, "Change your family crest to the Saradomin symbol."),
    FaladorGiantMole(DiaryRegion.Falador, DiaryTier.Hard, 28, "Kill the Giant Mole beneath Falador Park."),
    FaladorSkeletalWyvern(DiaryRegion.Falador, DiaryTier.Hard, 29, "Kill a Skeletal Wyvern in the Asgarnia Ice Dungeon."),
    FaladorRooftop(DiaryRegion.Falador, DiaryTier.Hard, 30, "Complete a lap of the Falador rooftop agility course."),
    FaladorMiningGuildProspector(DiaryRegion.Falador, DiaryTier.Hard, 31, "Enter the mining guild while wearing a Prospector helmet."),
    FaladorBlueDragon(DiaryRegion.Falador, DiaryTier.Hard, 32, "Kill the Blue Dragon under the Heroes' Guild."),
    FaladorWallSafe(DiaryRegion.Falador, DiaryTier.Hard, 33, "Crack a wall safe within Rogues Den."),
    FaladorProselyteAltar(DiaryRegion.Falador, DiaryTier.Hard, 34, "Recharge your prayer in the Port Sarim church while wearing full Proselyte."),
    FaladorWarriorsGuild(DiaryRegion.Falador, DiaryTier.Hard, 35, "Enter the Warriors' Guild."),
    FaladorDwarvenHelmet(DiaryRegion.Falador, DiaryTier.Hard, 36, "Equip a dwarven helmet within the dwarven mines."),
    // Karamja Easy (Wiki order). Each task is its own cache varbit (atjun_easy_*, Quest Helper
    // KaramjaEasy); [bit] only orders them (synthetic taskBits).
    KaramjaBananas(DiaryRegion.Karamja, DiaryTier.Easy, 0, "Pick 5 bananas from the plantation located east of the volcano.", target = 5),
    KaramjaRopeSwing(DiaryRegion.Karamja, DiaryTier.Easy, 1, "Use the rope swing to travel to the small island north-west of Karamja, where the moss giants are."),
    KaramjaGold(DiaryRegion.Karamja, DiaryTier.Easy, 2, "Mine some gold from the rocks on the north-west peninsula of Karamja."),
    KaramjaBoatSarim(DiaryRegion.Karamja, DiaryTier.Easy, 3, "Travel to Port Sarim via the dock, east of Musa Point."),
    KaramjaBoatArdougne(DiaryRegion.Karamja, DiaryTier.Easy, 4, "Travel to Ardougne via the port near Brimhaven."),
    KaramjaCairn(DiaryRegion.Karamja, DiaryTier.Easy, 5, "Explore Cairn Island to the west of Karamja."),
    KaramjaFishing(DiaryRegion.Karamja, DiaryTier.Easy, 6, "Use the Fishing spots north of the banana plantation."),
    KaramjaSeaweed(DiaryRegion.Karamja, DiaryTier.Easy, 7, "Collect 5 seaweed from anywhere on Karamja.", target = 5),
    KaramjaTzhaar(DiaryRegion.Karamja, DiaryTier.Easy, 8, "Attempt the TzHaar Fight Pits or Fight Cave."),
    KaramjaJogre(DiaryRegion.Karamja, DiaryTier.Easy, 9, "Kill a Jogre in the Pothole dungeon."),
    // Kandarin Easy (Wiki order; real bits 1-11 per Quest Helper KandarinEasy).
    KandarinMackerel(DiaryRegion.Kandarin, DiaryTier.Easy, 1, "Catch a Mackerel at Catherby."),
    KandarinCandle(DiaryRegion.Kandarin, DiaryTier.Easy, 2, "Buy a candle from the candle maker in Catherby."),
    KandarinFlax(DiaryRegion.Kandarin, DiaryTier.Easy, 3, "Collect 5 flax from the Seers' Village flax field."),
    KandarinOrgan(DiaryRegion.Kandarin, DiaryTier.Easy, 4, "Play the church organ in the Seers' Village church."),
    KandarinJute(DiaryRegion.Kandarin, DiaryTier.Easy, 5, "Plant jute seeds in the farming patch north of McGrubor's Wood."),
    KandarinTea(DiaryRegion.Kandarin, DiaryTier.Easy, 6, "Have Galahad make you a cup of tea."),
    KandarinElementals(DiaryRegion.Kandarin, DiaryTier.Easy, 7, "Defeat one of each elemental in the workshop."),
    KandarinPetFish(DiaryRegion.Kandarin, DiaryTier.Easy, 8, "Get a pet fish from Harry in Catherby."),
    KandarinStew(DiaryRegion.Kandarin, DiaryTier.Easy, 9, "Buy a stew from the Seers' Village pub."),
    KandarinSherlock(DiaryRegion.Kandarin, DiaryTier.Easy, 10, "Speak to Sherlock between the Sorcerer's Tower and Keep Le Faye."),
    KandarinLogShortcut(DiaryRegion.Kandarin, DiaryTier.Easy, 11, "Cross the Coal truck log shortcut."),
    // Fremennik Easy (Wiki order; real bits 1-10 per Quest Helper FremennikEasy).
    FremennikTwitch(DiaryRegion.Fremennik, DiaryTier.Easy, 1, "Catch a Cerulean twitch."),
    FremennikBoots(DiaryRegion.Fremennik, DiaryTier.Easy, 2, "Change your boots at Yrsa's Shoe Store."),
    FremennikRockCrabs(DiaryRegion.Fremennik, DiaryTier.Easy, 3, "Kill 5 Rock crabs."),
    FremennikTiara(DiaryRegion.Fremennik, DiaryTier.Easy, 4, "Craft a tiara from scratch in Rellekka."),
    FremennikStonemason(DiaryRegion.Fremennik, DiaryTier.Easy, 5, "Browse the Stonemason's shop."),
    FremennikSnapeGrass(DiaryRegion.Fremennik, DiaryTier.Easy, 6, "Collect 5 Snape grass on Waterbirth Island."),
    FremennikStall(DiaryRegion.Fremennik, DiaryTier.Easy, 7, "Steal from the Keldagrim crafting or baker's stall."),
    FremennikBucket(DiaryRegion.Fremennik, DiaryTier.Easy, 8, "Fill a bucket with water at the Rellekka well."),
    FremennikTrollStronghold(DiaryRegion.Fremennik, DiaryTier.Easy, 9, "Enter the Troll Stronghold."),
    FremennikOak(DiaryRegion.Fremennik, DiaryTier.Easy, 10, "Chop and burn some oak logs in the Fremennik Province."),
    // Kourend & Kebos Easy (Wiki order and text; real bits 1-12 per Quest Helper KourendEasy).
    KourendIron(DiaryRegion.Kourend, DiaryTier.Easy, 1, "Mine some Iron at the Mount Karuulm mine."),
    KourendSandCrab(DiaryRegion.Kourend, DiaryTier.Easy, 2, "Kill a Sandcrab."),
    KourendLibraryBook(DiaryRegion.Kourend, DiaryTier.Easy, 3, "Hand in a book at the Arceuus Library."),
    KourendFruitStall(DiaryRegion.Kourend, DiaryTier.Easy, 4, "Steal from a Hosidius Food Stall."),
    KourendWarrensStore(DiaryRegion.Kourend, DiaryTier.Easy, 5, "Browse the Warrens General Store."),
    KourendLandsEnd(DiaryRegion.Kourend, DiaryTier.Easy, 6, "Take a boat to Land's End."),
    KourendCastleAltar(DiaryRegion.Kourend, DiaryTier.Easy, 7, "Pray at the Altar in Kourend Castle"),
    KourendSaltpetre(DiaryRegion.Kourend, DiaryTier.Easy, 8, "Dig up some Saltpetre."),
    KourendPoh(DiaryRegion.Kourend, DiaryTier.Easy, 9, "Enter your Player Owned House from Hosidius."),
    KourendShayzienAgility(DiaryRegion.Kourend, DiaryTier.Easy, 10, "Do a lap of either tier of the Shayzien Agility Course."),
    KourendStrengthPotion(DiaryRegion.Kourend, DiaryTier.Easy, 11, "Create a Strength potion in the Lovakengj Pub."),
    KourendTrout(DiaryRegion.Kourend, DiaryTier.Easy, 12, "Fish a Trout from the River Molch."),
    // Wilderness Easy (Wiki order; real bits 1-12 per Quest Helper WildernessEasy).
    WildernessLowAlch(DiaryRegion.Wilderness, DiaryTier.Easy, 1, "Cast Low Alchemy at the Fountain of Rune."),
    WildernessLever(DiaryRegion.Wilderness, DiaryTier.Easy, 2, "Enter the Wilderness from the Ardougne or Edgeville lever."),
    WildernessChaosAltar(DiaryRegion.Wilderness, DiaryTier.Easy, 3, "Pray at the Chaos Altar in the Western Wilderness."),
    WildernessChaosTemple(DiaryRegion.Wilderness, DiaryTier.Easy, 4, "Enter the Chaos Runecrafting temple."),
    WildernessMammoth(DiaryRegion.Wilderness, DiaryTier.Easy, 5, "Kill a Mammoth in the Wilderness."),
    WildernessEarthWarrior(DiaryRegion.Wilderness, DiaryTier.Easy, 6, "Kill an Earth Warrior in the Wilderness beneath Edgeville."),
    WildernessDemonicRuins(DiaryRegion.Wilderness, DiaryTier.Easy, 7, "Restore some prayer points at the demonic ruins."),
    WildernessKbdLair(DiaryRegion.Wilderness, DiaryTier.Easy, 8, "Enter the King Black Dragon's lair."),
    WildernessSpiderEggs(DiaryRegion.Wilderness, DiaryTier.Easy, 9, "Collect 5 Red spiders' eggs from the Wilderness."),
    WildernessIron(DiaryRegion.Wilderness, DiaryTier.Easy, 10, "Mine some Iron ore in the Wilderness."),
    WildernessAbyss(DiaryRegion.Wilderness, DiaryTier.Easy, 11, "Have the Mage of Zamorak teleport you to the Abyss."),
    WildernessTeamCape(DiaryRegion.Wilderness, DiaryTier.Easy, 12, "Equip any team cape in the Wilderness."),
    // Wilderness Medium (Wiki order; real bits 13-16, 18-24 per Quest Helper WildernessMedium).
    WildernessMithril(DiaryRegion.Wilderness, DiaryTier.Medium, 13, "Mine some Mithril ore in the wilderness."),
    WildernessEntYew(DiaryRegion.Wilderness, DiaryTier.Medium, 14, "Chop some yew logs from a fallen Ent."),
    WildernessGodWars(DiaryRegion.Wilderness, DiaryTier.Medium, 15, "Enter the Wilderness Godwars Dungeon."),
    WildernessAgility(DiaryRegion.Wilderness, DiaryTier.Medium, 16, "Complete a lap of the Wilderness Agility course."),
    WildernessGreenDragon(DiaryRegion.Wilderness, DiaryTier.Medium, 18, "Kill a Green Dragon."),
    WildernessAnkou(DiaryRegion.Wilderness, DiaryTier.Medium, 19, "Kill an Ankou in the Wilderness."),
    WildernessEarthOrb(DiaryRegion.Wilderness, DiaryTier.Medium, 20, "Charge an Earth Orb."),
    WildernessBloodveld(DiaryRegion.Wilderness, DiaryTier.Medium, 21, "Kill a Bloodveld in the Wilderness Godwars Dungeon."),
    WildernessEmblemTrader(DiaryRegion.Wilderness, DiaryTier.Medium, 22, "Talk to the Emblem Trader in Edgeville about emblems."),
    WildernessGoldHelmet(DiaryRegion.Wilderness, DiaryTier.Medium, 23, "Smith a Golden helmet in the Resource Area."),
    WildernessMuddyChest(DiaryRegion.Wilderness, DiaryTier.Medium, 24, "Open the Muddy Chest in the lava maze."),
    // Morytania Easy (Wiki order; real bits 1-11 per Quest Helper MorytaniaEasy).
    MorytaniaSnelm(DiaryRegion.Morytania, DiaryTier.Easy, 1, "Craft any Snelm from scratch in Morytania."),
    MorytaniaThinSnail(DiaryRegion.Morytania, DiaryTier.Easy, 2, "Cook a thin Snail on the Port Phasmatys range."),
    MorytaniaMazchna(DiaryRegion.Morytania, DiaryTier.Easy, 3, "Get a slayer task from the Slayer Master in Canifis."),
    MorytaniaBanshee(DiaryRegion.Morytania, DiaryTier.Easy, 4, "Kill a Banshee in the Slayer Tower."),
    MorytaniaSbott(DiaryRegion.Morytania, DiaryTier.Easy, 5, "Have Sbott in Canifis tan something for you."),
    MorytaniaSwamp(DiaryRegion.Morytania, DiaryTier.Easy, 6, "Enter Mort Myre Swamp."),
    MorytaniaGhoul(DiaryRegion.Morytania, DiaryTier.Easy, 7, "Kill a Ghoul."),
    MorytaniaScarecrow(DiaryRegion.Morytania, DiaryTier.Easy, 8, "Place a Scarecrow in the Morytania flower patch."),
    MorytaniaEctofuntus(DiaryRegion.Morytania, DiaryTier.Easy, 9, "Offer some bonemeal at the Ectofuntus."),
    MorytaniaWerewolf(DiaryRegion.Morytania, DiaryTier.Easy, 10, "Kill a werewolf in its human form using the Wolfbane Dagger."),
    MorytaniaGrotto(DiaryRegion.Morytania, DiaryTier.Easy, 11, "Restore your prayer points at the nature altar."),
    // Morytania Medium (Wiki order and text; real bits 12-22 per Quest Helper MorytaniaMedium).
    MorytaniaSwampLizard(DiaryRegion.Morytania, DiaryTier.Medium, 12, "Catch a swamp lizard."),
    MorytaniaCanifisAgility(DiaryRegion.Morytania, DiaryTier.Medium, 13, "Complete a lap of the Canifis agility course."),
    MorytaniaHollowBark(DiaryRegion.Morytania, DiaryTier.Medium, 14, "Obtain some Bark from a Hollow tree."),
    MorytaniaDragontooth(DiaryRegion.Morytania, DiaryTier.Medium, 15, "Travel to Dragontooth Isle."),
    MorytaniaTerrorDog(DiaryRegion.Morytania, DiaryTier.Medium, 16, "Kill a Terror Dog."),
    MorytaniaTroubleBrewing(DiaryRegion.Morytania, DiaryTier.Medium, 17, "Complete a game of trouble brewing."),
    MorytaniaSwampBoaty(DiaryRegion.Morytania, DiaryTier.Medium, 18, "Board the Swampy boat at the Hollows."),
    MorytaniaCannonballs(DiaryRegion.Morytania, DiaryTier.Medium, 19, "Make a batch of cannonballs at the Port Phasmatys furnace."),
    MorytaniaFeverSpider(DiaryRegion.Morytania, DiaryTier.Medium, 20, "Kill a Fever Spider on Braindeath Island."),
    MorytaniaEctophial(DiaryRegion.Morytania, DiaryTier.Medium, 21, "Use an ectophial to return to Port Phasmatys."),
    MorytaniaGuthixBalance(DiaryRegion.Morytania, DiaryTier.Medium, 22, "Mix a Guthix Balance potion while in Morytania."),
    // Desert Easy (Wiki order; real bits 1-11 per Quest Helper DesertEasy).
    DesertWarbler(DiaryRegion.Desert, DiaryTier.Easy, 1, "Catch a Golden Warbler."),
    DesertClay(DiaryRegion.Desert, DiaryTier.Easy, 2, "Mine 5 clay in the north-eastern desert."),
    DesertKalphiteHive(DiaryRegion.Desert, DiaryTier.Easy, 3, "Enter the Kalphite Hive."),
    DesertRobes(DiaryRegion.Desert, DiaryTier.Easy, 4, "Enter the Desert with a set of desert robes equipped."),
    DesertVulture(DiaryRegion.Desert, DiaryTier.Easy, 5, "Kill a Vulture."),
    DesertNardahHerb(DiaryRegion.Desert, DiaryTier.Easy, 6, "Have the Nardah Herbalist clean a herb for you."),
    DesertPotatoCacti(DiaryRegion.Desert, DiaryTier.Easy, 7, "Collect 5 Potato Cacti from the Kalphite Hive."),
    DesertArtefact(DiaryRegion.Desert, DiaryTier.Easy, 8, "Sell some artefacts to Simon Templeton."),
    DesertSarcophagus(DiaryRegion.Desert, DiaryTier.Easy, 9, "Open the Sarcophagus in the first room of Pyramid Plunder."),
    DesertCactus(DiaryRegion.Desert, DiaryTier.Easy, 10, "Cut a desert cactus open to fill a waterskin."),
    DesertCarpet(DiaryRegion.Desert, DiaryTier.Easy, 11, "Travel from the Shantay Pass to Pollnivneach by magic carpet."),
    // Desert Medium (Wiki order and text; real bits 12-23 per Quest Helper DesertMedium).
    DesertPyramidSummit(DiaryRegion.Desert, DiaryTier.Medium, 12, "Climb to the summit of the Agility Pyramid."),
    DesertLizard(DiaryRegion.Desert, DiaryTier.Medium, 13, "Slay a desert lizard."),
    DesertOrangeSalamander(DiaryRegion.Desert, DiaryTier.Medium, 14, "Catch an Orange Salamander."),
    DesertPhoenixFeather(DiaryRegion.Desert, DiaryTier.Medium, 15, "Steal a feather from the Desert Phoenix."),
    DesertCarpetUzer(DiaryRegion.Desert, DiaryTier.Medium, 16, "Travel to Uzer via Magic Carpet."),
    DesertEagle(DiaryRegion.Desert, DiaryTier.Medium, 17, "Travel to the Desert via Eagle."),
    DesertElidinis(DiaryRegion.Desert, DiaryTier.Medium, 18, "Pray at the Elidinis statuette in Nardah."),
    DesertCombatPotion(DiaryRegion.Desert, DiaryTier.Medium, 19, "Create a combat potion in the desert."),
    DesertCamulet(DiaryRegion.Desert, DiaryTier.Medium, 20, "Teleport to Enakhra's Temple with the Camulet."),
    DesertGenie(DiaryRegion.Desert, DiaryTier.Medium, 21, "Visit the Genie."),
    DesertPollnivneachTablet(DiaryRegion.Desert, DiaryTier.Medium, 22, "Teleport to Pollnivneach with a redirected teleport to house tablet."),
    DesertUzerTeak(DiaryRegion.Desert, DiaryTier.Medium, 23, "Chop some Teak Logs near Uzer.");

    public companion object {
        public fun of(region: DiaryRegion, tier: DiaryTier): List<DiaryTask> =
            entries.filter { it.region == region && it.tier == tier }
    }
}
