package org.rsmod.content.skills.slayer

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.commons.slayer.SlayerTaskResolver
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.features.slayerPointMultiplier
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseSlayerLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.other.skillcapes.skillcapeOption
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.skills.slayer.SlayerData.Master
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Slayer (PR1: Turael and Mazchna), data from the OSRS Wiki (`slayer.tsv`, tools/slayer):
 * - Masters' "Talk-to"/"Assignment" ops give a task by wiki weight (amount from the wiki range),
 *   respecting the task's Slayer/Combat level requirements and the master's combat requirement.
 * - Kills of any npc in the task's category (credited to the hero via [NpcKilledEvent]) count
 *   down the task and give the npc's wiki slayer xp.
 * - Finishing a task gives the master's points (with streak milestones); Turael gives none and
 *   doesn't touch the streak.
 * - The enchanted gem's "Check" op reports the current task.
 *
 * Slayer level requirements to damage monsters are enforced by PvN combat (`slayer_levelrequire`).
 */
class Slayer
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val random: GameRandom,
    private val mapClock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private var Player.slayerTask: Int by intVarp(SlayerVarps.task)
    private var Player.slayerTaskCount: Int by intVarp(SlayerVarps.count)
    private var Player.slayerPoints: Int by intVarp(SlayerVarps.points)
    private var Player.slayerStreak: Int by intVarp(SlayerVarps.streak)
    private var Player.slayerTaskMaster: Int by intVarp(SlayerVarps.master)
    private var Player.slayerGemGiven: Int by intVarp(SlayerVarps.gem_given)
    private var Player.slayerCurrentMaster: Int by intVarp(SlayerVarps.current_master)

    private val categoriesById by lazy { SlayerData.categories.associateBy { it.id } }
    private val mastersById by lazy { SlayerData.masters.associateBy { it.id } }
    private val categoryNpcIds by lazy {
        SlayerData.categories.associate { category ->
            category.id to category.npcs.mapNotNull { SlayerNpcs.byName[it]?.id }.toSet()
        }
    }
    private val xpByNpcId by lazy {
        SlayerData.xp.mapNotNull { (name, xp) -> SlayerNpcs.byName[name]?.let { it.id to xp } }.toMap()
    }

    override fun ScriptContext.startup() {
        SlayerTaskResolver.install { player, npcTypeId -> isOnTask(player, npcTypeId) }
        for (master in SlayerData.masters) {
            val npc = SlayerNpcs.byName.getValue(master.npc)
            val ops = npcTypes[npc].op
            val talk = ops.indexOfFirst { it.equals("Talk-to", ignoreCase = true) } + 1
            val assign = ops.indexOfFirst { it.equals("Assignment", ignoreCase = true) } + 1
            onNpcOp(npc, talk) { talkTo(Speaker(it, master), master) }
            onNpcOp(npc, assign) { assignment(Speaker(it, master), master, greet = false) }
        }
        val gem = SlayerObjs.enchanted_gem
        when (objTypes[gem].iop.indexOfFirst { it.equals("Check", ignoreCase = true) } + 1) {
            1 -> if (!isHeldOpBound(gem, 1)) onOpHeld1(gem) { checkTask() }
            2 -> if (!isHeldOpBound(gem, 2)) onOpHeld2(gem) { checkTask() }
            3 -> if (!isHeldOpBound(gem, 3)) onOpHeld3(gem) { checkTask() }
            4 -> if (!isHeldOpBound(gem, 4)) onOpHeld4(gem) { checkTask() }
            5 -> if (!isHeldOpBound(gem, 5)) onOpHeld5(gem) { checkTask() }
        }
        when (objTypes[gem].iop.indexOfFirst { it.equals("Activate", ignoreCase = true) } + 1) {
            1 -> if (!isHeldOpBound(gem, 1)) onOpHeld1(gem) { activateGem() }
            2 -> if (!isHeldOpBound(gem, 2)) onOpHeld2(gem) { activateGem() }
            3 -> if (!isHeldOpBound(gem, 3)) onOpHeld3(gem) { activateGem() }
            4 -> if (!isHeldOpBound(gem, 4)) onOpHeld4(gem) { activateGem() }
            5 -> if (!isHeldOpBound(gem, 5)) onOpHeld5(gem) { activateGem() }
        }
        onEvent<NpcKilledEvent> { onKill(hero, npc) }
        // Wiki: a superior only leaves after two minutes of being ignored, so each hit restarts
        // its lifetime. (The marble gargoyle's hits are handled by [Gargoyles].)
        for (name in SlayerData.superiors.map { it.superior }.distinct()) {
            if (name == "superior_gargoyle") continue
            onNpcHit(SlayerSuperiorNpcs.byName.getValue(name)) { refreshSuperiorLife(npc, mapClock) }
        }
    }

    private fun ScriptContext.onNpcOp(
        npc: NpcType,
        op: Int,
        action: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        when (op) {
            1 -> if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { this.action(it.npc) }
            2 -> if (!isNpcOpBound(npc, 2)) onOpNpc2(npc) { this.action(it.npc) }
            3 -> if (!isNpcOpBound(npc, 3)) onOpNpc3(npc) { this.action(it.npc) }
            4 -> if (!isNpcOpBound(npc, 4)) onOpNpc4(npc) { this.action(it.npc) }
            5 -> if (!isNpcOpBound(npc, 5)) onOpNpc5(npc) { this.action(it.npc) }
        }
    }

    /**
     * Who is talking: a master in person, or (Remote Slayer) over the enchanted gem, where the
     * chathead is the master's npc type.
     */
    private inner class Speaker(val npc: Npc?, val master: Master) {
        val type: UnpackedNpcType get() = npcTypes[SlayerNpcs.byName.getValue(master.npc)]
    }

    private suspend fun ProtectedAccess.talk(who: Speaker, block: suspend Dialogue.() -> Unit) {
        val npc = who.npc
        if (npc != null) startDialogue(npc) { block() } else startDialogue { block() }
    }

    private suspend fun Dialogue.say(who: Speaker, mesanim: org.rsmod.game.type.mesanim.UnpackedMesAnimType, text: String) {
        if (who.npc != null) chatNpc(mesanim, text) else chatNpcSpecific(who.type.name, who.type, mesanim, text)
    }

    private suspend fun ProtectedAccess.talkTo(who: Speaker, master: Master) {
        var choice = 0
        talk(who) {
            say(who, happy, "'Ello, and what are you after, then?")
            // Duradel also sells the Slayer cape (Wiki option; content/other/skillcapes).
            val cape = if (master.npc == DURADEL) skillcapeOption(player, stats.slayer) else null
            choice =
                if (cape == null) {
                    choice4(
                        "I need another assignment.",
                        1,
                        "Do you have a spare enchanted gem?",
                        2,
                        "I'd like to unblock a task.",
                        4,
                        "Nothing, thanks.",
                        3,
                    )
                } else {
                    choice5(
                        "I need another assignment.",
                        1,
                        "Do you have a spare enchanted gem?",
                        2,
                        "I'd like to unblock a task.",
                        4,
                        cape,
                        5,
                        "Nothing, thanks.",
                        3,
                    )
                }
            if (choice == 5) skillcapeTalk(stats.slayer)
        }
        when (choice) {
            1 -> assignment(who, master, greet = false)
            2 -> spareGem(who)
            4 -> unblockTask(who)
        }
    }

    /**
     * Unblock (OSRS: free, no points refunded). The rewards interface's own blocked list reads
     * client varbits we don't mirror yet, so unblocking is offered through the master instead.
     */
    private suspend fun ProtectedAccess.unblockTask(who: Speaker) {
        val blocked = SlayerBlockVarps.blocks.filter { vars[it] != 0 }
        if (blocked.isEmpty()) {
            talk(who) { say(who, neutral, "You haven't blocked any tasks.") }
            return
        }
        val names =
            blocked.map { slot ->
                categoriesById[vars[slot]]?.display ?: "Unknown task"
            }
        val picked = menu("Unblock which task?", hotkeys = true, choices = names + "Cancel")
        val slot = blocked.getOrNull(picked) ?: return
        val name = names[picked]
        vars[slot] = 0
        talk(who) { say(who, happy, "Fine. You may be assigned ${name.lowercase()} again.") }
    }

    /** OSRS: masters hand out a replacement gem for free when you have none. */
    private suspend fun ProtectedAccess.spareGem(who: Speaker) {
        val gem = SlayerObjs.enchanted_gem
        if (invTotal(inv, gem) > 0 || invTotal(bank, gem) > 0) {
            talk(who) { say(who, neutral, "You've already got one of those.") }
            return
        }
        invAddOrDrop(objRepo, gem)
        talk(who) { say(who, happy, "Here you go. Try not to lose it this time.") }
    }

    private suspend fun ProtectedAccess.assignment(who: Speaker, master: Master, greet: Boolean) {
        val result = assign(player, master)
        talk(who) {
            if (greet) say(who, happy, "'Ello, and what are you after, then?")
            when (result) {
                is Assigned.Refused -> say(who, neutral, result.line)
                is Assigned.Task -> {
                    if (result.firstGem) invAddOrDrop(objRepo, SlayerObjs.enchanted_gem)
                    say(who, happy, "Your new task is to kill ${result.amount} ${result.category.display.lowercase()}.")
                    if (result.firstGem) {
                        say(who, happy, "Here's a gem. Use it to check on your task or contact me if you need help.")
                    }
                }
            }
        }
    }

    private sealed class Assigned {
        class Refused(val line: String) : Assigned()

        class Task(val category: SlayerData.Category, val amount: Int, val firstGem: Boolean) : Assigned()
    }

    /** Rolls and sets a task from [master] (the shared part of the dialogue and auto-assign). */
    private fun assign(player: Player, master: Master): Assigned {
        val current = categoriesById[player.slayerTask]
        if (current != null && player.slayerTaskCount > 0) {
            val count = player.slayerTaskCount
            return Assigned.Refused(
                "You're still hunting ${current.display.lowercase()}; you have $count to go. " +
                    "Come back when you've finished your task."
            )
        }
        if (player.combatLevel < master.combatReq) {
            return Assigned.Refused(
                "You're too weak for my tasks. Come back when you have a combat level of " +
                    "${master.combatReq}."
            )
        }
        if (player.baseSlayerLvl < master.slayerReq) {
            return Assigned.Refused("You need a Slayer level of ${master.slayerReq} before I'll give you tasks.")
        }
        val eligible =
            SlayerData.tasks.filter {
                it.master == master.key &&
                    player.baseSlayerLvl >= it.slayerReq &&
                    player.combatLevel >= it.combatReq &&
                    !player.isSlayerTaskBlocked(SlayerData.stableId(it.category)) &&
                    player.unlockAllows(it)
            }
        if (eligible.isEmpty()) {
            return Assigned.Refused("I don't have anything for you right now.")
        }
        val total = eligible.sumOf { it.weight }
        var roll = random.of(TASK_ROLL) * total / TASK_ROLL
        var task = eligible.last()
        for (candidate in eligible) {
            roll -= candidate.weight
            if (roll < 0) {
                task = candidate
                break
            }
        }
        val category = categoriesById.getValue(SlayerData.stableId(task.category))
        // A bought "longer" unlock for this category uses the Wiki's extended amount.
        val extMin = task.extMin
        val extMax = task.extMax
        val amount =
            if (extMin != null && extMax != null && player.hasExtendedTask(task.category)) {
                random.of(extMin, extMax)
            } else {
                random.of(task.min, task.max)
            }
        player.slayerTask = category.id
        player.slayerTaskCount = amount
        player.slayerTaskMaster = master.id
        player.slayerCurrentMaster = master.id
        // Morytania Easy: "Get a slayer task from the Slayer Master in Canifis." (Mazchna).
        if (master.key == "Mazchna") diaries.complete(player, DiaryTask.MorytaniaMazchna)
        // Varrock Medium: "Get a Slayer task from Vannaka."
        if (master.key == "Vannaka") diaries.complete(player, DiaryTask.VarrockVannaka)
        // Lumbridge & Draynor Medium: "Get a slayer task from Chaeldar."
        if (master.key == "Chaeldar") diaries.complete(player, DiaryTask.LumbChaeldar)
        // Karamja Hard: "Be assigned a Slayer task by the Slayer Master in Shilo Village."
        if (master.key == "Duradel") diaries.complete(player, DiaryTask.KaramjaDuradel)
        val firstGem = player.slayerGemGiven == 0
        // The caller hands the first gem over (the dialogue path; auto-assign only follows a task).
        if (firstGem) player.slayerGemGiven = 1
        return Assigned.Task(category, amount, firstGem)
    }

    /* Remote Slayer (::features, default on; Authored, not Wiki). */

    private suspend fun ProtectedAccess.activateGem() {
        if (!player.isFeatureOn(Feature.RemoteSlayer)) {
            checkTask()
            return
        }
        val master = mastersById[player.slayerCurrentMaster] ?: mastersById[player.slayerTaskMaster]
            ?: SlayerData.masters.first()
        val who = Speaker(null, master)
        var picked = -1
        talk(who) {
            say(who, happy, "Hello there ${player.displayName}, what can I help you with?") // Authored (not Wiki).
            picked =
                choose(
                    listOf(
                        "I need another assignment.",
                        "Rewards (points, cancel or block a task).",
                        "I'd like to change Slayer master.",
                        "I'd like to unblock a task.",
                        "How am I doing so far?",
                    )
                )
        }
        when (picked) {
            0 -> assignment(who, master, greet = false)
            1 -> SlayerRemote.openRewards(this)
            2 -> switchMaster(master)
            3 -> unblockTask(who)
            4 -> checkTask()
        }
    }

    /** A chat choice of 2-5 [labels]; the picked index. */
    private suspend fun Dialogue.choose(labels: List<String>): Int =
        when (labels.size) {
            1 -> 0
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }

    /**
     * OSRS rule: taking a task from another master while one is unfinished resets the streak (the
     * Turael reset). With no task, switching keeps the streak. The new master assigns at once.
     */
    private suspend fun ProtectedAccess.switchMaster(current: Master) {
        val masters =
            SlayerData.masters.distinctBy { it.id }.filter {
                it.id != current.id && player.combatLevel >= it.combatReq && player.baseSlayerLvl >= it.slayerReq
            }
        if (masters.isEmpty()) {
            mes("No other Slayer master will take you on yet.")
            return
        }
        var picked = -1
        startDialogue { picked = choose(masters.take(MAX_CHOICES).map { it.key }) }
        val master = masters.getOrNull(picked) ?: return
        if (player.slayerTaskCount > 0) {
            player.slayerTask = 0
            player.slayerTaskCount = 0
            player.slayerStreak = 0
            mes("Your unfinished task has been cancelled and your task streak reset.")
        }
        player.slayerCurrentMaster = master.id
        assignment(Speaker(null, master), master, greet = false)
    }

    /** Remote Slayer: the master assigns the next task as soon as one is finished. */
    private fun autoAssign(hero: Player, master: Master?) {
        if (!hero.isFeatureOn(Feature.RemoteSlayer)) return
        val next = mastersById[hero.slayerCurrentMaster] ?: master ?: return
        when (val result = assign(hero, next)) {
            is Assigned.Refused -> hero.mes("${next.key}: ${result.line}")
            is Assigned.Task ->
                hero.mes("${next.key} has assigned you a new task: kill ${result.amount} ${result.category.display.lowercase()}.")
        }
    }

    private fun ProtectedAccess.checkTask() {
        val current = categoriesById[player.slayerTask]
        val count = player.slayerTaskCount
        if (current == null || count <= 0) {
            mes("You need something new to hunt.")
            return
        }
        mes("You're assigned to kill ${current.display.lowercase()}; only $count more to go.")
        mes("You have ${player.slayerPoints} Slayer reward points.")
    }

    /** Superior npc id -> its row; normal npc id -> the superior npc type it can turn into. */
    private val superiorsById by lazy {
        SlayerData.superiors.associateBy { SlayerSuperiorNpcs.byName.getValue(it.superior).id }
    }
    private val superiorByNormalId by lazy {
        SlayerData.superiors
            .flatMap { s -> s.normals.map { SlayerSuperiorNpcs.byName.getValue(it).id to s } }
            .toMap()
    }

    /**
     * Wiki "Slayer Rewards": tasks that need an unlock (any master: aviansie, lizardmen, red dragons,
     * TzHaar; Chaeldar/Nieve/Duradel/Konar: vampyres; Nieve/Duradel/Konar: basilisks) and Stop the
     * Wyvern, which stops Fossil Island wyvern tasks.
     */
    private fun Player.unlockAllows(task: SlayerData.Task): Boolean {
        val master = task.master
        val required =
            when (task.category) {
                "aviansie" -> WATCH_THE_BIRDIE_BIT
                "lizardmen" -> REPTILE_GOT_RIPPED_BIT
                "red dragons" -> SEEING_RED_BIT
                "tzhaar" -> HOT_STUFF_BIT
                "vampyres" -> if (master in VAMPYRE_UNLOCK_MASTERS) ACTUAL_VAMPYRE_SLAYER_BIT else null
                "basilisks" -> if (master in BASILISK_UNLOCK_MASTERS) BASILOCKED_BIT else null
                else -> null
            }
        if (required != null && !hasSlayerUnlock(required)) return false
        if (task.category == "fossil island wyverns" && hasSlayerUnlock(STOP_THE_WYVERN_BIT)) return false
        return true
    }

    /** Shared by kill credit and the black mask / slayer helmet combat boosts. */
    private fun isOnTask(hero: Player, npcTypeId: Int): Boolean {
        if (hero.slayerTaskCount <= 0) {
            return false
        }
        val npcs = categoryNpcIds[hero.slayerTask] ?: return false
        if (npcTypeId in npcs) {
            return true
        }
        // A superior is on task whenever one of the monsters it replaces is (some, e.g. araxytes,
        // sit in more than one category).
        val superior = superiorsById[npcTypeId] ?: return false
        return superior.normals.any { SlayerSuperiorNpcs.byName.getValue(it).id in npcs }
    }

    /**
     * Morytania Easy (Transcript:Le-sabrè): "a 2.5% increase in Slayer XP when on assignment in the
     * Slayer Tower" (authored bounds: the tower's three floors, 3403-3452 x 3527-3579).
     */
    private fun towerBonus(hero: Player, npc: Npc): Double {
        val c = npc.coords
        val inTower = c.level in 0..2 && c.x in 3403..3452 && c.z in 3527..3579
        if (!inTower || !diaries.tierComplete(hero, DiaryRegion.Morytania, DiaryTier.Easy)) return 1.0
        return MORYTANIA_EASY_TOWER_BONUS
    }

    private fun onKill(hero: Player, npc: Npc) {
        val count = hero.slayerTaskCount
        if (count <= 0) {
            return
        }
        if (!isOnTask(hero, npc.id)) {
            return
        }
        val superior = superiorsById[npc.id]
        if (superior == null) {
            maybeSpawnSuperior(hero, npc)
        }
        // Superiors give their own Wiki Slayer xp and count as one task kill.
        val xp = superior?.xp ?: (xpByNpcId[npc.id] ?: 0.0)
        if (xp > 0) {
            hero.statAdvance(stats.slayer, xp * towerBonus(hero, npc) * xpMods.get(hero, stats.slayer))
        }
        hero.slayerTaskCount = count - 1
        if (count - 1 > 0) {
            return
        }
        completeTask(hero)
    }

    /**
     * Bigger and Badder (slayer_unlock bit 35): an on-task kill has a 1/200 chance to summon the
     * monster's superior variant (Wiki), which attacks the player and leaves after two minutes.
     */
    private fun maybeSpawnSuperior(hero: Player, npc: Npc) {
        if (!hero.hasSlayerUnlock(BIGGER_AND_BADDER_BIT)) {
            return
        }
        val superior = superiorByNormalId[npc.id] ?: return
        if (random.of(1, SUPERIOR_CHANCE) != 1) {
            return
        }
        val type = npcTypes[SlayerSuperiorNpcs.byName.getValue(superior.superior)]
        val spawned = Npc(type, npc.coords)
        npcRepo.add(spawned, SUPERIOR_LIFE)
        spawned.queueCombatRetaliate(hero)
        hero.mes("A superior foe has appeared...")
    }

    private fun completeTask(hero: Player) {
        val master = mastersById[hero.slayerTaskMaster]
        hero.slayerTask = 0
        hero.slayerTaskMaster = 0
        if (master == null || master.points <= 0) {
            hero.mes("You have completed your task! Return to a Slayer master for a new one.")
            autoAssign(hero, master)
            return
        }
        val streak = hero.slayerStreak + 1
        hero.slayerStreak = streak
        val basePoints =
            master.milestones.filter { streak % it.first == 0 }.maxByOrNull { it.first }?.second
                ?: master.points
        // ::features Slayer point multiplier (whole number, so no rounding is needed).
        val points = basePoints * hero.slayerPointMultiplier
        hero.slayerPoints = hero.slayerPoints + points
        hero.syncSlayerPointsDisplay()
        hero.mes(
            "You've completed $streak tasks in a row and received $points points, giving you a " +
                "total of ${hero.slayerPoints}; return to a Slayer master."
        )
        autoAssign(hero, master)
    }

    internal companion object {
        /** Morytania Easy's Slayer Tower xp bonus (+2.5%). */
        const val MORYTANIA_EASY_TOWER_BONUS = 1.025
        const val DURADEL = "slayer_master_5_duradel"
        const val TASK_ROLL = 1_000_000
        const val MAX_CHOICES = 5
        // slayer_unlock bits (slayer_unlocks.tsv).
        const val WATCH_THE_BIRDIE_BIT = 17
        const val HOT_STUFF_BIT = 18
        const val REPTILE_GOT_RIPPED_BIT = 30
        const val SEEING_RED_BIT = 34
        const val STOP_THE_WYVERN_BIT = 43
        const val BASILOCKED_BIT = 47
        const val ACTUAL_VAMPYRE_SLAYER_BIT = 50
        val VAMPYRE_UNLOCK_MASTERS = setOf("Chaeldar", "Nieve", "Duradel", "Konar")
        val BASILISK_UNLOCK_MASTERS = setOf("Nieve", "Duradel", "Konar")

        /** slayer_unlock "Bigger and Badder". */
        const val BIGGER_AND_BADDER_BIT = 35
        /** Wiki: 1/200 per on-task kill with Bigger and Badder unlocked. */
        const val SUPERIOR_CHANCE = 200
        /** Superiors leave after two minutes. */
        const val SUPERIOR_LIFE = 200
    }
}

/** Restart a summoned superior's despawn timer (it was hit, so it isn't being ignored). */
internal fun refreshSuperiorLife(npc: Npc, mapClock: MapClock) {
    if (npc.lifecycleDelCycle > 0) {
        npc.lifecycleDelCycle = mapClock.cycle + Slayer.SUPERIOR_LIFE
    }
}
