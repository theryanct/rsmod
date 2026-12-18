package org.rsmod.content.skills.mining.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.locParam
import org.rsmod.api.config.locXpParam
import org.rsmod.api.config.objParam
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.CompanionPerks
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.isInCombat
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.player.tools.bestTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.skills.mining.MiningGuild
import org.rsmod.content.skills.mining.configs.mining_content
import org.rsmod.content.skills.mining.configs.mining_locs
import org.rsmod.content.skills.mining.configs.mining_objs
import org.rsmod.content.skills.mining.configs.mining_params
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.obj.isType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mining for the F2P rocks configured in `MiningRocks`.
 *
 * As in OSRS, the pickaxe sets how often a roll happens (ticks between rolls) and the Mining level
 * sets the chance of each roll succeeding. Every success yields one ore and depletes the rock to
 * its empty variant for the rock's respawn time. Before each ore roll there is a 1/256 roll on the
 * mining gem table; if it hits, the attempt gives a gem (or nothing) instead of an ore, with no xp
 * and no depletion (OSRS Wiki, Template:MiningPreGemDropTable).
 */
// TODO:
// - members rocks (silver/gold/mithril/adamantite/runite, gem rocks)
class Mining
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(mining_content.rock) { mine(it.loc, it.type) }
        onOpLocU(mining_content.rock, mining_content.pickaxe) { mine(it.loc, it.type) }
        // Wiki "Rocks (empty)": "Attempting to mine an empty rock prints the message
        // {{mes|There is currently no ore available in this rock.}}" (cache op1 "Mine"; the page
        // names no swing or animation, so it's message-only).
        for (type in mining_locs.empty) {
            if (!isLocOpBound(type, 1)) {
                onOpLoc1(type) { mes("There is currently no ore available in this rock.") }
            }
        }
        onPlayerQueueWithArgs<ResumeTarget>(MiningQueues.resume) { resume(it.args) }
    }

    private fun ProtectedAccess.mine(rock: BoundLocInfo, type: UnpackedLocType) {
        val pickaxe = findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.")
            mes("You do not have a pickaxe which you have the Mining level to use.")
            return
        }

        if (player.miningLvl < type.rockLevelReq) {
            mes("You need a Mining level of ${type.rockLevelReq} to mine this rock.")
            return
        }

        // Wiki "Volcanic sulphur (rock)": a breathing filter (gas mask, face mask, slayer helmet)
        // must be worn to start mining the Lovakengj sulphur.
        if (type.internalName.orEmpty().startsWith("sulphur_rock") && !wearsBreathingFilter()) {
            mes("You'll choke on the fumes if you try to mine without protection.")
            return
        }

        val ore = MiningOreOverrides.ore(player, rock.coords)?.let { objTypes[it] } ?: objTypes[type.rockOre]
        if (invFullForGathering(objTypes, listOf(ore))) {
            mes("Your inventory is too full to hold any more ${ore.oreName()}.")
            soundSynth(synths.pillory_wrong)
            return
        }

        val pickaxeType = objTypes[pickaxe]
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(pickaxeType.pickaxeAnim)
        }

        if (actionDelay < mapClock) {
            // Starting (or restarting) a mining session: the first roll happens after one interval.
            actionDelay = mapClock + pickaxeRollTicks(pickaxeType)
            spam("You swing your pick at the rock.")
        } else if (actionDelay == mapClock) {
            val (low, high) = type.rockSuccessRates
            // Wiki "Amulet of glory": a charged glory worn raises the gem roll from 1/256 to 1/86.
            // A pre-roll hit gives a gem (or nothing) instead of an ore this attempt.
            if (!gemPreRoll(objTypes, objRepo) && statRandom(stats.mining, low, high, invisibleLvls)) {
                if (mineOre(rock, type, ore)) return
            }
            actionDelay = mapClock + pickaxeRollTicks(pickaxeType)
        }

        opLoc1(rock)
    }

    private fun ProtectedAccess.wearsBreathingFilter(): Boolean {
        val hat = player.worn[Wearpos.Hat.slot] ?: return false
        if (hat.id == mining_objs.gas_mask.id || hat.id == mining_objs.face_mask.id) return true
        val type = objTypes[hat]
        return type.param(params.slayer_helm) != 0 || type.param(params.slayer_helm_imbued) != 0
    }

    /** Wiki "Unidentified minerals": Mining Guild ore rocks give one at a per-ore rate (no xp). */
    private fun ProtectedAccess.rollMinerals(rock: BoundLocInfo, ore: UnpackedObjType) {
        if (!MiningGuild.contains(rock.coords)) return
        val name = ore.internalName ?: return
        val chance = MINERAL_CHANCES[name] ?: return
        if (random.of(chance) != 0) return
        invAddOrDrop(objRepo, MiningGlories.minerals)
        mes("You find an unidentified mineral.")
    }

    /**
     * Wiki "Coal bag": an open coal bag in the inventory catches mined coal while it has room (27,
     * or 36 with a Smithing cape worn). Smithing's CoalBag owns the bag's ops; the count is the cache
     * varbit `coal_bag_storage_count`.
     */
    private fun ProtectedAccess.bagCoal(ore: UnpackedObjType): Boolean {
        if (!ore.isType(mining_objs.coal) || objs.coal_bag_open !in player.inv) return false
        val capes = listOf(objs.smithing_skillcape, objs.smithing_skillcape_t)
        val capacity = if (capes.any { it in player.worn }) 36 else 27
        val stored = player.vars[varbits.coal_bag_storage_count]
        if (stored >= capacity) return false
        VarPlayerIntMapSetter.set(player, varbits.coal_bag_storage_count, stored + 1)
        return true
    }

    private fun ProtectedAccess.mineOre(
        rock: BoundLocInfo,
        type: UnpackedLocType,
        ore: UnpackedObjType,
    ): Boolean {
        val xp = type.rockXp * xpMods.get(player, stats.mining)
        spam("You manage to mine some ${ore.oreName()}.")
        statAdvance(stats.mining, xp)
        if (!bagCoal(ore)) invAddGathered(ore)
        // Lumbridge & Draynor Easy: "Mine some Iron ore at the Al Kharid mine." (authored bounds:
        // the Al Kharid mine, map squares 51_51 + 51_50 east side).
        val c = player.coords
        if (ore.isType(mining_objs.iron_ore) && c.x in 3280..3315 && c.z in 3260..3325) {
            diaries.complete(player, DiaryTask.LumbIron)
        }
        // Morytania Hard: "Mine some Mithril ore in the Abandoned Mine." (Quest Helper MorytaniaHard
        // hauntedMine1 / hauntedMine2 zones).
        val abandonedMine = c.level == 0 &&
            ((c.x in 3400..3439 && c.z in 9614..9662) || (c.x in 2767..2817 && c.z in 4405..4556))
        if (ore.isType(mining_objs.mithril_ore) && abandonedMine) {
            diaries.complete(player, DiaryTask.MorytaniaAbandonedMithril)
        }
        // Kandarin Medium: "Mine some coal near the coal trucks." (the coal rocks at 2574-2590 x
        // 3474-3485 by the trucks at 2574-2615 x 3487-3498, and their approach tiles)
        if (ore.isType(mining_objs.coal) && c.level == 0 && c.x in 2570..2594 && c.z in 3470..3489) {
            diaries.complete(player, DiaryTask.KandarinCoal)
        }
        // Fremennik Medium: "Mine some coal in Rellekka." (the Rellekka mine's coal rocks, cache map
        // 2680-2686 x 3701-3708, and their approach tiles)
        if (ore.isType(mining_objs.coal) && c.level == 0 && c.x in 2670..2695 && c.z in 3695..3715) {
            diaries.complete(player, DiaryTask.FremennikCoal)
        }
        // Fremennik Medium: "Mine some gold at the Arzinian mine." (inside Dondakan's rock: the cache
        // map's gold rocks at 2305-2427 x 4929-4988)
        if (ore.isType(mining_objs.gold_ore) && c.level == 0 && c.x in 2300..2430 && c.z in 4925..4990) {
            diaries.complete(player, DiaryTask.FremennikArzinianGold)
        }
        // Fremennik Hard: "Mine 5 Adamantite ores on Jatizso." (the mine under Jatizso, Quest
        // Helper FremennikHard's mineArea 2373-2429 x 10179-10234; counted to 5)
        if (ore.isType(mining_objs.adamantite_ore) && c.level == 0 && c.x in 2373..2429 && c.z in 10179..10234) {
            diaries.progress(player, DiaryTask.FremennikJatizsoAddy, need = 5)
        }
        // Western Hard: "Mine some Adamantite ore in Tirannwn." (authored bounds: Tirannwn's
        // surface, 2140-2370 x 3040-3330; Quest Helper's rock at 2277,3160)
        if (ore.isType(mining_objs.adamantite_ore) && c.level == 0 && c.x in 2140..2370 && c.z in 3040..3330) {
            diaries.complete(player, DiaryTask.WesternTirannwnAddy)
        }
        // Western Medium: "Mine some Gold ore underneath the Grand Tree." (Quest Helper WesternMedium's
        // strongholdBasement zone, 2431-2499 x 9855-9919; the cache map's gold rocks at 2487-2491 x
        // 9907-9910)
        if (ore.isType(mining_objs.gold_ore) && c.level == 0 && c.x in 2431..2499 && c.z in 9855..9919) {
            diaries.complete(player, DiaryTask.WesternGrandTreeGold)
        }
        // Varrock Easy: "Mine some Iron in the south-east mining patch near Varrock." (authored
        // bounds: the iron rocks at 3285-3288,3368-3370 and their approach tiles).
        if (ore.isType(mining_objs.iron_ore) && c.x in 3280..3295 && c.z in 3358..3375) {
            diaries.complete(player, DiaryTask.VarrockIron)
        }
        // Western Provinces Easy: "Mine some Iron Ore near Piscatoris." (Wiki: the Piscatoris mine;
        // its three iron rocks at 2337-2339 x 3639-3640, and their approach tiles).
        if (ore.isType(mining_objs.iron_ore) && c.x in 2330..2346 && c.z in 3632..3647) {
            diaries.complete(player, DiaryTask.WesternIron)
        }
        // Karamja Easy: "Mine some gold from the rocks on the north-west peninsula of Karamja."
        // (the map's four gold rocks at 2731-2734 x 3223-3227, and their approach tiles).
        if (ore.isType(mining_objs.gold_ore) && c.x in 2726..2740 && c.z in 3218..3232) {
            diaries.complete(player, DiaryTask.KaramjaGold)
        }
        // Falador Medium: "Mine some Gold ore at the Crafting Guild." (authored bounds: the guild,
        // 2926-2943 x 3275-3291, ground floor).
        if (ore.isType(mining_objs.gold_ore) && c.level == 0 && c.x in 2926..2943 && c.z in 3275..3291) {
            diaries.complete(player, DiaryTask.FaladorCraftingGuildGold)
        }
        // Kourend & Kebos Easy: "Mine some Iron at the Mount Karuulm mine." (authored bounds around
        // Quest Helper's 1275,3817).
        if (ore.isType(mining_objs.iron_ore) && c.level == 0 && c.x in 1260..1290 && c.z in 3805..3830) {
            diaries.complete(player, DiaryTask.KourendIron)
        }
        // Kourend & Kebos Medium: "Mine some Volcanic Sulphur." (Lovakengj's sulphur rocks only).
        if (ore.isType(mining_objs.volcanic_sulphur)) {
            diaries.complete(player, DiaryTask.KourendSulphur)
        }
        // Wilderness Easy: "Mine some Iron ore in the Wilderness." (surface x 2944-3391 z 3520-3967,
        // or its dungeons z 9920-10367; Quest Helper's rocks are at 3104,3570).
        val wild = c.x in 2944..3391 && (c.z in 3520..3967 || c.z in 9920..10367)
        if (ore.isType(mining_objs.iron_ore) && wild) {
            diaries.complete(player, DiaryTask.WildernessIron)
        }
        // Wilderness Medium: "Mine some Mithril ore in the wilderness." (same bounds).
        if (ore.isType(mining_objs.mithril_ore) && wild) {
            diaries.complete(player, DiaryTask.WildernessMithril)
        }
        // Wilderness Elite rune scimitar "from scratch" (Smithing's runeScimitarStep): its first
        // step, runite mined in the Resource Area (3174-3196 x 3923-3945).
        val task = DiaryTask.WildernessRuneScimitar
        if (ore.isType(mining_objs.runite_ore) && c.level == 0 && c.x in 3174..3196 && c.z in 3923..3945 &&
            !diaries.isDone(player, task) && diaries.progressOf(player, task) and 1 == 0
        ) {
            diaries.progressPart(player, task, part = 0, parts = 3)
            mes("Achievement Diary Stage Task - Current stage: 1.")
        }
        // Desert Easy: "Mine 5 clay in the north-eastern desert." (the Wiki links the Uzer mine;
        // Quest Helper's rocks at 3420,3163; authored bounds around them).
        if (ore.isType(mining_objs.clay) && c.x in 3405..3440 && c.z in 3150..3180) {
            diaries.progress(player, DiaryTask.DesertClay, need = 5)
        }
        rollVarrockArmour(ore, xp)
        rollCompanionOre(ore)
        rollMinerals(rock, ore)
        // Resources never deplete (feature toggle, default on): the rock stays, keep mining.
        if (player.isFeatureOn(Feature.ResourcesNeverDeplete)) return false

        // Mining Guild: respawns halved (Wiki; runite 12 -> 6 minutes).
        val respawn = if (MiningGuild.contains(rock.coords)) maxOf(1, type.rockRespawnTime / 2) else type.rockRespawnTime
        locRepo.change(rock, type.rockEmpty, respawn)
        resetAnim()
        queueResume(rock, type, respawn)
        return true
    }

    /**
     * Varrock armour (Wiki "Varrock armour 1"): worn, a 10% chance of mining 2 ores at once,
     * granting experience for both, up to gold for armour 1 (mithril / adamantite / runite for
     * 2-4, as Toby says for those tiers). Only ore rocks reach here (no gem rocks, essence or
     * pay-dirt: the Wiki's exceptions).
     */
    private fun ProtectedAccess.rollVarrockArmour(ore: UnpackedObjType, xp: Double) {
        val body = player.worn[Wearpos.Torso.slot] ?: return
        val tier = VarrockArmours.tiers.indexOfFirst { objTypes[it].id == body.id }
        if (tier == -1) return
        val ores = VarrockArmours.easyOres + VarrockArmours.higherOres.take(tier)
        if (ores.none { ore.isType(it) }) return
        if (random.of(VARROCK_ARMOUR_CHANCE) != 0) return
        if (!invAddGatheredOrDrop(objTypes, objRepo, ore)) return
        statAdvance(stats.mining, xp)
    }

    /** Doric companion perk ([CompanionPerks]): a % chance of one extra ore (no xp). */
    private fun ProtectedAccess.rollCompanionOre(ore: UnpackedObjType) {
        val chance = CompanionPerks.extraOreChance(player)
        if (chance <= 0 || random.of(100) >= chance) return
        if (invAddGatheredOrDrop(objTypes, objRepo, ore)) spam("Doric helps you mine an extra ${ore.oreName()}.")
    }

    private fun UnpackedObjType.oreName(): String = name.lowercase().removeSuffix(" ore")

    /**
     * Auto-resume gathering (feature toggle, default on): after the rock depletes, wait in place
     * and start mining again when that same rock has respawned. The weak queue is cleared by
     * walking or clicking something else; combat cancels it too, and a full inventory stops it in
     * the normal checks.
     */
    private fun ProtectedAccess.queueResume(loc: BoundLocInfo, type: UnpackedLocType, ticks: Int) {
        if (!player.isFeatureOn(Feature.AutoResumeGathering)) {
            return
        }
        val target = ResumeTarget(loc.coords, type.id, RESUME_RETRIES)
        weakQueue(MiningQueues.resume, ticks + 1, target)
    }

    private fun ProtectedAccess.resume(target: ResumeTarget) {
        if (player.isInCombat()) {
            return
        }
        val type = locTypes[target.locId] ?: return
        val loc = locRepo.findExact(target.coords, type)
        if (loc == null) {
            // Respawn can lag a tick behind the timer; keep waiting briefly.
            if (target.retries > 0) {
                weakQueue(MiningQueues.resume, 1, target.copy(retries = target.retries - 1))
            }
            return
        }
        opLoc1(BoundLocInfo(loc, type))
    }

    private data class ResumeTarget(val coords: CoordGrid, val locId: Int, val retries: Int)

    companion object {
        private const val GEM_TABLE_CHANCE = 256
        private const val GLORY_GEM_TABLE_CHANCE = 86
        /** Wiki "Varrock armour 1": a 10% chance of a second ore. */
        private const val VARROCK_ARMOUR_CHANCE = 10
        private val MINERAL_CHANCES =
            mapOf(
                "iron_ore" to 100,
                "coal" to 60,
                "mithril_ore" to 40,
                "adamantite_ore" to 30,
                "runite_ore" to 20,
            )
        private const val RESUME_RETRIES = 10

        val UnpackedObjType.pickaxeLevelReq: Int by objParam(params.levelrequire)
        val UnpackedObjType.pickaxeAnim: SeqType by objParam(params.skill_anim)
        val UnpackedObjType.pickaxeTicks: Int by objParam(mining_params.pickaxe_ticks)

        val UnpackedLocType.rockLevelReq: Int by locParam(params.levelrequire)
        val UnpackedLocType.rockOre: ObjType by locParam(params.skill_productitem)
        val UnpackedLocType.rockXp: Double by locXpParam(params.skill_xp)
        val UnpackedLocType.rockEmpty: LocType by locParam(params.next_loc_stage)
        val UnpackedLocType.rockRespawnTime: Int by locParam(params.respawn_time)
        private val UnpackedLocType.rockSuccessRatesPacked: Int by
            locParam(mining_params.success_rates)

        val UnpackedLocType.rockSuccessRates: Pair<Int, Int>
            get() = (rockSuccessRatesPacked shr 16) to (rockSuccessRatesPacked and 0xFFFF)

        /**
         * The mining pre-roll (Wiki Template:MiningPreGemDropTable): 1/256 per attempt (1/86 with a
         * charged amulet of glory) goes to the gem table instead of the resource. True = it did
         * (a gem or nothing was given; no xp, no resource).
         */
        internal fun ProtectedAccess.gemPreRoll(objTypes: ObjTypeList, objRepo: ObjRepository): Boolean {
            val gemChance = if (wearsChargedGlory(objTypes)) GLORY_GEM_TABLE_CHANCE else GEM_TABLE_CHANCE
            if (random.of(gemChance) != 0) return false
            rollGemTable(objTypes, objRepo)
            return true
        }

        private fun ProtectedAccess.wearsChargedGlory(objTypes: ObjTypeList): Boolean {
            val neck = player.worn[Wearpos.Front.slot] ?: return false
            return MiningGlories.charged.any { objTypes[it].id == neck.id }
        }

        /**
         * Mining gem table (out of 128): nothing 70, sapphire 32, emerald 16, ruby 8, diamond 2.
         */
        private fun ProtectedAccess.rollGemTable(objTypes: ObjTypeList, objRepo: ObjRepository) {
            val roll = random.of(1, 128)
            val gem =
                when {
                    roll <= 70 -> return
                    roll <= 102 -> mining_objs.uncut_sapphire
                    roll <= 118 -> mining_objs.uncut_emerald
                    roll <= 126 -> mining_objs.uncut_ruby
                    else -> mining_objs.uncut_diamond
                }
            val gemType = objTypes[gem]
            // Wiki "Gem bag": an open bag takes the gem first.
            if (GemBags.catch(player, gem)) {
                mes("You put it straight into your open gem bag.")
            } else {
                invAddGatheredOrDrop(objTypes, objRepo, gemType)
            }
            val gemName = gemType.name.removePrefix("Uncut ").replaceFirstChar(Char::uppercaseChar)
            mes("You just found ${gemName.withArticle()}!")
        }

        /** Ticks until the next roll: the pickaxe's interval (dragon: 1/6 chance of one less, Wiki). */
        internal fun ProtectedAccess.pickaxeRollTicks(pickaxe: UnpackedObjType): Int {
            val ticks = pickaxe.pickaxeTicks
            if (pickaxe.isType(mining_objs.dragon_pickaxe) && random.of(1, 6) == 1) {
                return ticks - 1
            }
            return ticks
        }

        private fun String.withArticle(): String {
            val article = if (first().lowercaseChar() in "aeiou") "an" else "a"
            return "$article $this"
        }

        /** Best usable pickaxe: worn, carried or on the tool belt (highest Mining requirement). */
        fun findPickaxe(player: Player, objTypes: ObjTypeList): InvObj? =
            player.bestTool(
                objTypes,
                usable = { it.isUsablePickaxe(player.miningLvl) },
                rank = { it.pickaxeLevelReq },
            )

        private fun UnpackedObjType.isUsablePickaxe(miningLevel: Int): Boolean =
            isContentType(mining_content.pickaxe) && miningLevel >= pickaxeLevelReq
    }
}

internal object MiningQueues : QueueReferences() {
    val resume = find("mining_resume")
    /** Motherlode strut repair attempts (weak: a walk or click stops them). */
    val strut_repair = find("mining_strut_repair")
}

/** Varrock armour 1-4 (Varrock Diary rewards) and the ores each tier doubles. */
internal object VarrockArmours : ObjReferences() {
    val tiers =
        listOf(
            find("varrock_armour_easy"),
            find("varrock_armour_medium"),
            find("varrock_armour_hard"),
            find("varrock_armour_elite"),
        )
    val easyOres =
        listOf(
            find("clay"),
            find("copper_ore"),
            find("tin_ore"),
            find("iron_ore"),
            find("silver_ore"),
            find("coal"),
            find("gold_ore"),
        )
    /** Added by armour 2, 3 and 4 in turn. */
    val higherOres = listOf(find("mithril_ore"), find("adamantite_ore"), find("runite_ore"))
}

internal object MiningGlories : ObjReferences() {
    val charged = (1..6).map { find("amulet_of_glory_$it") } + find("amulet_of_glory_inf")
    val minerals = find("mguild_minerals")
}
