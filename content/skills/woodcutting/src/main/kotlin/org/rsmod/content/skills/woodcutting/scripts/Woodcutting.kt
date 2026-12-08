package org.rsmod.content.skills.woodcutting.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.Constants
import org.rsmod.api.config.locParam
import org.rsmod.api.config.locXpParam
import org.rsmod.api.config.objParam
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.controllers
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.config.refs.varcons
import org.rsmod.api.controller.vars.intVarCon
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.isInCombat
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.tools.bestTool
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.controller.ControllerRepository
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.player.PlayerRepository
import org.rsmod.api.script.onAiConTimer
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.skills.woodcutting.configs.HardwoodObjs
import org.rsmod.content.skills.woodcutting.configs.TreeLocs
import org.rsmod.content.skills.woodcutting.configs.WoodcuttingParams
import org.rsmod.events.UnboundEvent
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Controller
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.enums.find
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// TODO:
// - axe effects/charges
class Woodcutting
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val enumTypes: EnumTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val conRepo: ControllerRepository,
    private val playerRepo: PlayerRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLoc1(content.tree) { attempt(it.loc, it.type) }
        onOpLoc3(content.tree) { cut(it.loc, it.type) }
        onOpLocU(content.tree, content.woodcutting_axe) { cut(it.loc, it.type) }
        onPlayerQueueWithArgs<ResumeTarget>(WoodcuttingQueues.resume) { resume(it.args) }
        onAiConTimer(controllers.woodcutting_tree_duration) { controller.treeDespawnTick() }
    }

    private fun ProtectedAccess.attempt(tree: BoundLocInfo, type: UnpackedLocType) {
        if (player.woodcuttingLvl < type.treeLevelReq) {
            mes("You need a Woodcutting level of ${type.treeLevelReq} to chop down this tree.")
            return
        }

        if (invFullForGathering(objTypes, listOf(objTypes[type.treeLogs]))) {
            val product = objTypes[type.treeLogs]
            mes("Your inventory is too full to hold any more ${product.name.lowercase()}.")
            soundSynth(synths.pillory_wrong)
            return
        }

        if (actionDelay < mapClock) {
            actionDelay = mapClock + 3
            skillAnimDelay = mapClock + 3
            opLoc1(tree)
        } else {
            val axe = findAxe(player, objTypes)
            if (axe == null) {
                mes("You need an axe to chop down this tree.")
                mes("You do not have an axe which you have the woodcutting level to use.")
                return
            }
            anim(objTypes[axe].axeWoodcuttingAnim)
            spam("You swing your axe at the tree.")
            cut(tree, type)
        }
    }

    private fun ProtectedAccess.cut(tree: BoundLocInfo, type: UnpackedLocType) {
        val axe = findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            mes("You do not have an axe which you have the woodcutting level to use.")
            return
        }

        if (player.woodcuttingLvl < type.treeLevelReq) {
            mes("You need a Woodcutting level of ${type.treeLevelReq} to chop down this tree.")
            return
        }

        if (invFullForGathering(objTypes, listOf(objTypes[type.treeLogs]))) {
            val product = objTypes[type.treeLogs]
            mes("Your inventory is too full to hold any more ${product.name.lowercase()}.")
            soundSynth(synths.pillory_wrong)
            return
        }

        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(objTypes[axe].axeWoodcuttingAnim)
        }

        var cutLogs = false
        val despawn: Boolean

        if (actionDelay < mapClock) {
            actionDelay = mapClock + 3
        } else if (actionDelay == mapClock) {
            val (low, high) = cutSuccessRates(type, axe, enumTypes)
            cutLogs = statRandom(stats.woodcutting, low, high, invisibleLvls)
        }

        if (type.hasDespawnTimer) {
            treeSwingDespawnTick(tree, type)
            despawn = cutLogs && isTreeDespawnRequired(tree)
        } else {
            despawn = cutLogs && random.of(1, 255) > type.treeDepleteChance
        }

        if (cutLogs) {
            val product = objTypes[type.treeLogs]
            val xp = type.treeXp * xpMods.get(player, stats.woodcutting) * seersMapleBonus(tree, product.id)
            spam("You get some ${product.name.lowercase()}.")
            statAdvance(stats.woodcutting, xp)
            invAddGathered(product)
            publish(CutLogs(player, tree, product))
            // Varrock Easy: "Chop down a dying tree in the Lumber Yard." (the yard's seven
            // fai_varrock_dead_tree placements, 3295-3318 x 3495-3516).
            val c = tree.coords
            if (tree.id == TreeLocs.fai_varrock_dead_tree.id && c.x in 3285..3325 && c.z in 3485..3525) {
                diaries.complete(player, DiaryTask.VarrockDyingTree)
            }
            // Varrock Hard: "Chop some yew logs in Varrock and burn them at the top of the Varrock
            // church." Part 0: yew logs chopped in Varrock (authored bounds: the city, the palace
            // yews included); Firemaking sets part 1 on the church roof.
            if (product.internalName == "yew_logs" && c.x in VARROCK_X && c.z in VARROCK_Z && c.level == 0) {
                diaries.progressPart(player, DiaryTask.VarrockChurchYew, 0, parts = 2)
            }
            // Lumbridge & Draynor Elite: "Chop some magic logs at the Mage Training Arena." (its two
            // magic trees, 3356,3311 and 3368,3311; authored bounds 3340-3385 x 3290-3330)
            if (product.internalName == "magic_logs" && c.level == 0 && c.x in 3340..3385 && c.z in 3290..3330) {
                diaries.complete(player, DiaryTask.LumbMagicLogsMta)
            }
            // Lumbridge & Draynor Medium: "Chop some willow logs in Draynor Village." (authored
            // bounds: the village and its willows south of the bank, 3075-3110 x 3220-3290).
            if (product.internalName == "willow_logs" && c.x in 3075..3110 && c.z in 3220..3290) {
                diaries.complete(player, DiaryTask.LumbDraynorWillow)
            }
            // Desert Medium: "Chop some Teak Logs near Uzer." (authored bounds around the ruins
            // and their teak trees, 3460-3525 x 3060-3115).
            if (product.internalName == "teak_logs" && c.x in 3460..3525 && c.z in 3060..3115) {
                diaries.complete(player, DiaryTask.DesertUzerTeak)
            }
            apeTeakStep(product.id)
            // Morytania Medium: "Obtain some Bark from a Hollow tree." (any hollow tree: bark only
            // comes from them.)
            if (product.internalName == "hollow_bark") diaries.complete(player, DiaryTask.MorytaniaHollowBark)
            // Kourend & Kebos Medium: "Chop some Mahogany logs north of the Farming Guild." (the
            // cache's two mahoganytree placements there, 1235,3772 and 1239,3769; authored margin).
            if (product.internalName == "mahogany_logs" && c.x in 1225..1250 && c.z in 3760..3782) {
                diaries.complete(player, DiaryTask.KourendMahogany)
            }
            // Kourend & Kebos Elite: "Chop some Redwood logs." (the Woodcutting Guild's redwoods)
            if (product.internalName == "redwood_logs") diaries.complete(player, DiaryTask.KourendRedwood)
            // Karamja Medium: "Cut a log from a teak tree." / "... a mahogany tree." (the Hardwood
            // Grove or the Kharazi Jungle; authored bounds: Karamja, 2740-2970 x 2880-3230).
            if (c.x in 2740..2970 && c.z in 2880..3230) {
                if (product.id == HardwoodObjs.teak_logs.id) diaries.complete(player, DiaryTask.KaramjaTeak)
                if (product.id == HardwoodObjs.mahogany_logs.id) diaries.complete(player, DiaryTask.KaramjaMahogany)
            }
            apeMahoganyStep(product.id)
            resourceAreaMagicStep(product.id)
            mosMahoganyStep(product.id)
            seersYewStep(product.id)
            if (random.of(BirdNestTables.NEST_CHANCE) == 0) {
                objRepo.add(BirdNestTables.rollNest(random), player.coords, NEST_DURATION, player)
                mes("A bird's nest falls out of the tree.")
            }
        }

        if (despawn && !player.isFeatureOn(Feature.ResourcesNeverDeplete)) {
            val respawnTime = type.resolveRespawnTime(random)
            locRepo.change(tree, type.treeStump, respawnTime)
            resetAnim()
            soundSynth(synths.tree_fall_sound)
            sendLocalOverlayLoc(tree, type, respawnTime)
            queueResume(tree, type, respawnTime)
            return
        }

        opLoc3(tree)
    }

    private fun Controller.treeDespawnTick() {
        val type = locTypes.getValue(treeLocId)
        val tree = locRepo.findExact(coords, type)
        if (tree == null) {
            // Make sure the controller has lived beyond a single tick. Otherwise, we can make an
            // educated guess that there's an oversight allowing the tree to recreate controllers
            // faster than we'd expect. (1 tick intervals in this case)
            check(mapClock > creationCycle + 1) { "Tree loc deleted faster than expected." }
            conRepo.del(this)
            return
        }

        // If tree is actively being cut down by a player, increment the associated varcon.
        if (treeLastCut == mapClock.cycle - 1) {
            treeActivelyCutTicks++
        } else {
            treeActivelyCutTicks--
        }

        // If the tree has been idle (not cut) for a duration equal to or longer than the time it
        // was actively cut, the controller is no longer needed and can be safely deleted.
        if (treeActivelyCutTicks <= 0) {
            conRepo.del(this)
            return
        }

        // Reset the timer for next tick.
        aiTimer(1)

        // Keep the controller alive.
        resetDuration()
    }

    /**
     * Wiki "Kandarin Diary" medium reward: "10% increased experience from cutting maple trees in
     * Seers' Village" (once claimed). Authored bounds: the village's maples, 2720-2749 x 3465-3501.
     */
    /**
     * Western Medium: "Chop and burn some teak logs on Ape Atoll." Step 1, teak logs cut on the
     * island (Quest Helper WesternMedium's apeAtoll zone, 2687-2817 x 2686-2814; the cache map's
     * teak trees at 2773-2776 x 2698-2700); burning teak there (Firemaking) completes it. OSRS's
     * stage message is the chat line Quest Helper reads. Simplified: other tasks in between don't
     * reset the progress (Wiki note).
     */
    private fun ProtectedAccess.apeTeakStep(logs: Int) {
        val c = player.coords
        if (logs != objs.teak_logs.id || c.level != 0 || c.x !in 2687..2817 || c.z !in 2686..2814) return
        val task = DiaryTask.WesternApeTeak
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 != 0) return
        diaries.progressPart(player, task, part = 0, parts = 2)
        mes("Achievement Diary Stage Task - Current stage: 1.")
    }

    /**
     * Wilderness Elite: "Cut and burn some magic logs in the Resource Area." Step 1, magic logs
     * cut in the Resource Area (3174-3196 x 3923-3945); Firemaking does step 2.
     */
    private fun ProtectedAccess.resourceAreaMagicStep(logs: Int) {
        val c = player.coords
        if (logs != objs.magic_logs.id || c.level != 0 || c.x !in 3174..3196 || c.z !in 3923..3945) return
        val task = DiaryTask.WildernessMagicLogs
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 != 0) return
        diaries.progressPart(player, task, part = 0, parts = 2)
        mes("Achievement Diary Stage Task - Current stage: 1.")
    }

    /**
     * Morytania Hard: "Chop and burn some mahogany logs on Mos Le'Harmless." Step 1, mahogany cut on
     * the island (Quest Helper MorytaniaHard's mos zone, 3642-3855 x 2924-3077, levels 0-1); burning
     * mahogany there (Firemaking) completes it.
     */
    private fun ProtectedAccess.mosMahoganyStep(logs: Int) {
        val c = player.coords
        if (logs != objs.mahogany_logs.id || c.level !in 0..1 || c.x !in 3642..3855 || c.z !in 2924..3077) return
        val task = DiaryTask.MorytaniaMahogany
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 != 0) return
        diaries.progressPart(player, task, part = 0, parts = 2)
        mes("Achievement Diary Stage Task - Current stage: 1.")
    }

    /**
     * Western Hard: "Chop and burn some Mahogany logs on Ape Atoll." Step 1, mahogany cut on the
     * island (Quest Helper WesternHard's apeAtoll zone, 2687-2817 x 2686-2814; its mahoganytree at
     * 2718,2710); burning mahogany there (Firemaking) completes it.
     */
    private fun ProtectedAccess.apeMahoganyStep(logs: Int) {
        val c = player.coords
        if (logs != objs.mahogany_logs.id || c.level != 0 || c.x !in 2687..2817 || c.z !in 2686..2814) return
        val task = DiaryTask.WesternApeMahogany
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 != 0) return
        diaries.progressPart(player, task, part = 0, parts = 2)
        mes("Achievement Diary Stage Task - Current stage: 1.")
    }

    /**
     * Kandarin Hard: "Create a Yew Longbow from scratch around Seers' Village." Step 1 of 3, yew
     * logs cut in Seers' Village (Quest Helper KandarinHard's seers zone, 2682-2742 x 3455-3510);
     * Fletching cuts (step 2) and strings (step 3) the bow there.
     */
    private fun ProtectedAccess.seersYewStep(logs: Int) {
        val c = player.coords
        if (logs != objs.yew_logs.id || c.level != 0 || c.x !in 2682..2742 || c.z !in 3455..3510) return
        val task = DiaryTask.KandarinYewLongbow
        if (diaries.isDone(player, task) || diaries.progressOf(player, task) and 1 != 0) return
        diaries.progressPart(player, task, part = 0, parts = 3)
        mes("Achievement Diary Stage Task - Current stage: 1.")
    }

    private fun ProtectedAccess.seersMapleBonus(tree: BoundLocInfo, logs: Int): Double {
        if (logs != objs.maple_logs.id) return 1.0
        val c = tree.coords
        if (c.level != 0 || c.x !in 2715..2755 || c.z !in 3460..3506) return 1.0
        return if (diaries.claimed(player, DiaryRegion.Kandarin, DiaryTier.Medium)) 1.1 else 1.0
    }

    private fun treeSwingDespawnTick(tree: BoundLocInfo, type: UnpackedLocType) {
        val controller = conRepo.findExact(tree.coords, controllers.woodcutting_tree_duration)
        if (controller != null) {
            check(controller.treeLocId == tree.id) {
                "Controller in coords is not associated with tree: " +
                    "controller=$controller, treeLoc=$tree, treeType=$type"
            }
            controller.treeLastCut = mapClock.cycle
            return
        }

        val spawn = Controller(controllers.woodcutting_tree_duration, tree.coords)
        conRepo.add(spawn, type.treeDespawnTime)

        spawn.treeLocId = tree.id
        spawn.treeLastCut = mapClock.cycle
        spawn.treeActivelyCutTicks = 0
        spawn.aiTimer(1)
    }

    private fun isTreeDespawnRequired(tree: BoundLocInfo): Boolean {
        val controller = conRepo.findExact(tree.coords, controllers.woodcutting_tree_duration)
        return controller != null && controller.treeActivelyCutTicks >= controller.durationStart
    }

    private fun sendLocalOverlayLoc(tree: BoundLocInfo, type: UnpackedLocType, respawnTime: Int) {
        val players = playerRepo.findAll(ZoneKey.from(tree.coords), zoneRadius = 3)
        for (player in players) {
            ClientScripts.addOverlayTimerLoc(
                player = player,
                coords = tree.coords,
                loc = type,
                shape = tree.shape,
                timer = Constants.overlay_timer_woodcutting,
                ticks = respawnTime,
                colour = 16765184,
            )
        }
    }

    data class CutLogs(val player: Player, val tree: BoundLocInfo, val product: ObjType) :
        UnboundEvent

    /**
     * Auto-resume gathering (feature toggle, default on): after the tree depletes, wait in place
     * and start chopping again when that same tree has respawned. The weak queue is cleared by
     * walking or clicking something else; combat cancels it too, and a full inventory stops it in
     * the normal checks.
     */
    private fun ProtectedAccess.queueResume(loc: BoundLocInfo, type: UnpackedLocType, ticks: Int) {
        if (!player.isFeatureOn(Feature.AutoResumeGathering)) {
            return
        }
        val target = ResumeTarget(loc.coords, type.id, RESUME_RETRIES)
        weakQueue(WoodcuttingQueues.resume, ticks + 1, target)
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
                weakQueue(WoodcuttingQueues.resume, 1, target.copy(retries = target.retries - 1))
            }
            return
        }
        opLoc1(BoundLocInfo(loc, type))
    }

    private data class ResumeTarget(val coords: CoordGrid, val locId: Int, val retries: Int)

    companion object {
        var Controller.treeActivelyCutTicks: Int by intVarCon(varcons.woodcutting_tree_cut_ticks)
        var Controller.treeLastCut: Int by intVarCon(varcons.woodcutting_tree_last_cut)
        var Controller.treeLocId: Int by intVarCon(varcons.woodcutting_tree_loc)

        val UnpackedObjType.axeWoodcuttingReq: Int by objParam(params.levelrequire)
        val UnpackedObjType.axeWoodcuttingAnim: SeqType by objParam(params.skill_anim)

        val UnpackedLocType.treeLevelReq: Int by locParam(params.levelrequire)
        val UnpackedLocType.treeLogs: ObjType by locParam(params.skill_productitem)
        val UnpackedLocType.treeXp: Double by locXpParam(params.skill_xp)
        val UnpackedLocType.treeStump: LocType by locParam(params.next_loc_stage)
        val UnpackedLocType.treeDespawnTime: Int by locParam(params.despawn_time)
        val UnpackedLocType.treeDepleteChance: Int by locParam(params.deplete_chance)
        val UnpackedLocType.treeRespawnTime: Int by locParam(params.respawn_time)
        val UnpackedLocType.treeRespawnTimeLow: Int by locParam(params.respawn_time_low)
        val UnpackedLocType.treeRespawnTimeHigh: Int by locParam(params.respawn_time_high)

        private val UnpackedLocType.hasDespawnTimer: Boolean
            get() = hasParam(params.despawn_time)

        /** Best usable axe: worn, carried or on the tool belt (highest Woodcutting requirement). */
        fun findAxe(player: Player, objTypes: ObjTypeList): InvObj? =
            player.bestTool(
                objTypes,
                usable = { it.isUsableAxe(player.woodcuttingLvl) },
                rank = { it.axeWoodcuttingReq },
            )

        private fun UnpackedObjType.isUsableAxe(woodcuttingLevel: Int): Boolean =
            isContentType(content.woodcutting_axe) && woodcuttingLevel >= axeWoodcuttingReq

        private fun UnpackedLocType.resolveRespawnTime(random: GameRandom): Int {
            val fixed = treeRespawnTime
            if (fixed > 0) {
                return fixed
            }
            return random.of(treeRespawnTimeLow, treeRespawnTimeHigh)
        }

        fun cutSuccessRates(
            treeType: UnpackedLocType,
            axe: InvObj,
            enumTypes: EnumTypeList,
        ): Pair<Int, Int> {
            val axes = treeType.param(WoodcuttingParams.success_rates)
            val rates = enumTypes[axes].find(axe)
            val low = rates shr 16
            val high = rates and 0xFFFF
            return low to high
        }
    }
}

internal object WoodcuttingQueues : QueueReferences() {
    val resume = find("woodcutting_resume")
}

private const val RESUME_RETRIES = 10
private const val NEST_DURATION = 200

/** Varrock (Varrock Hard church-yew task: where the yew must be chopped; authored bounds). */
private val VARROCK_X = 3175..3290
private val VARROCK_Z = 3380..3510
