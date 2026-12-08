package org.rsmod.content.quests.grimtales

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseAgilityLvl
import org.rsmod.api.player.stat.baseFarmingLvl
import org.rsmod.api.player.stat.baseHerbloreLvl
import org.rsmod.api.player.stat.baseThievingLvl
import org.rsmod.api.player.stat.baseWoodcuttingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.advanced.onWearposChange
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Grim Tales (OSRS Wiki walkthrough and Transcript:Grim Tales; Quest Helper GrimTales, `grim_quest`
 * stages 0-50, complete 60).
 *
 * Part 1 (this file): Sylas in Taverley wants Grimgnash's feather and Rupert the Beard's helmet for
 * his magic beans (10). Grimgnash, on White Wolf Mountain, lashes out at the wrong answers and falls
 * asleep (`grim_griffin_asleep`) when told a gruesome enough bedtime story; his feather pile then
 * gives the griffin feather, which Sylas takes (`grim_given_feather`).
 *
 * Grimgnash's lash costs 20% of current Hitpoints, rounded up (Wiki); authored: it never kills.
 * Starting needs Witch's House and 45 Farming, 52 Herblore, 58 Thieving, 59 Agility, 71
 * Woodcutting (Wiki; not boostable here).
 */
class GrimTales
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(GrimTales::class.java, "grimtales") }

    override fun ScriptContext.startup() {
        QuestRewards.register(GRIM_TALES) {
            for ((stat, xp) in
                listOf(
                    stats.farming to 10_000.0,
                    stats.herblore to 15_000.0,
                    stats.hitpoints to 5_000.0,
                    stats.woodcutting to 60_000.0,
                    stats.agility to 25_000.0,
                    stats.thieving to 25_000.0,
                )) {
                statAdvance(stat, xp * xpMods.get(player, stat))
            }
            invAddOrDrop(objRepo, GtObjs.dwarven_helmet)
        }
        with(QuestTalk) {
            default(npcTypes, GtNpcs.sylas, GRIM_TALES, wants = { state <= ITEMS }) { talkSylas(it) }
            for (griffin in GtNpcs.grimgnash) {
                register(npcTypes, griffin, GRIM_TALES, wants = { state in ITEMS until COMPLETE }) { talkGrimgnash(it) }
            }
        }
        for (griffin in GtNpcs.grimgnash) onOpNpcU(griffin) { itemOnGrimgnash(it.npc) }
        // Handing Sylas the feather (or, later, the helmet and the golden goblin) opens his talk.
        for (obj in listOf(GtObjs.feather, GtObjs.helmet, GtObjs.golden_goblin)) {
            onOpNpcU(GtNpcs.sylas, obj) { questTalk(it.npc, GtNpcs.sylas) }
        }
        onLocOpLabel(locTypes, GtLocs.feathers, "Take") { takeFeather() }
        onWearposChange { if (objType.id == GtObjs.dwarven_helmet.id) helmetWorn(player) }
    }

    /** Falador Hard: "Equip a dwarven helmet within the dwarven mines." (QH zone 3011-3069 x 9730-9856). */
    private fun helmetWorn(player: Player) {
        val c = player.coords
        if (c.level != 0 || c.x !in 3011..3069 || c.z !in 9730..9856) return
        if (GtObjs.dwarven_helmet !in player.worn) return
        diaries.complete(player, DiaryTask.FaladorDwarvenHelmet)
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(GRIM_TALES)

    /* Sylas */

    private suspend fun ProtectedAccess.talkSylas(npc: Npc) {
        when {
            state == NOT_STARTED -> {
                val ready = meetsRequirements()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf("If the player does not have the requirements to begin the quest:" to { !ready })
                    )
                runQuestSection(npc, dialogue, "Getting started", hooks)
                if (ready && state == NOT_STARTED) player.setQuestState(GRIM_TALES, ITEMS)
            }
            state == ITEMS && vars[GtVarBits.given_feather] == 0 && GtObjs.feather in inv -> {
                runQuestSection(npc, dialogue, "Giving Sylas the feather")
                if (GtObjs.feather in inv) {
                    invDel(inv, GtObjs.feather, 1)
                    vars[GtVarBits.given_feather] = 1
                }
            }
            state == ITEMS && vars[GtVarBits.given_feather] == 1 && GtObjs.helmet in inv -> giveHelmet(npc)
            else -> runQuestSection(npc, dialogue, "Speaking to Sylas again")
        }
    }

    private suspend fun ProtectedAccess.giveHelmet(npc: Npc) {
        runQuestSection(npc, dialogue, "Returning to Sylas")
        if (GtObjs.helmet in inv) invDel(inv, GtObjs.helmet, 1)
        vars[GtVarBits.given_helmet] = 1
        if (GtObjs.beans !in inv) invAddOrDrop(objRepo, GtObjs.beans)
        player.setQuestState(GRIM_TALES, BEANS)
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(WITCHS_HOUSE) &&
            player.baseFarmingLvl >= 45 &&
            player.baseHerbloreLvl >= 52 &&
            player.baseThievingLvl >= 58 &&
            player.baseAgilityLvl >= 59 &&
            player.baseWoodcuttingLvl >= 71

    /* Grimgnash */

    private suspend fun ProtectedAccess.talkGrimgnash(npc: Npc) {
        if (vars[GtVarBits.griffin_asleep] == 1 || state > ITEMS) {
            runQuestSection(npc, dialogue, "Trying to talk to Grimgnash after he's asleep")
            return
        }
        var story = false
        val hooks = griffinHooks(extra = mapOf("below" to { story = true }))
        val section = if (vars[GtVarBits.storyline] == 0) "Initial conversation with Grimgnash" else "Putting Grimgnash to sleep"
        runQuestSection(npc, dialogue, section, hooks)
        if (story) {
            vars[GtVarBits.storyline] = 1
            runQuestSection(npc, dialogue, "Putting Grimgnash to sleep", griffinHooks())
        }
    }

    private suspend fun ProtectedAccess.itemOnGrimgnash(npc: Npc) {
        if (vars[GtVarBits.griffin_asleep] == 1) {
            runQuestSection(npc, dialogue, "Trying to talk to Grimgnash after he's asleep")
            return
        }
        runQuestSection(npc, dialogue, "Using any item on Grimgnash", griffinHooks())
    }

    private fun ProtectedAccess.griffinHooks(extra: Map<String, suspend () -> Unit> = emptyMap()): SimpleQuestHooks {
        val access = this
        return SimpleQuestHooks(
            actions = extra,
            boxes =
                mapOf(
                    LASH_BOX to {
                        access.lashOut()
                        false
                    },
                    ASLEEP_BOX to {
                        access.vars[GtVarBits.griffin_asleep] = 1
                        false
                    },
                ),
        )
    }

    private fun ProtectedAccess.lashOut() {
        vars[GtVarBits.storyline] = 1
        val hp = stat(stats.hitpoints)
        // Wiki: a wrong answer costs 20% of current Hitpoints, rounded up.
        val damage = minOf((hp + 4) / 5, hp - 1)
        if (damage > 0) player.queueHit(delay = 0, type = HitType.Typeless, damage = damage)
    }

    private suspend fun ProtectedAccess.takeFeather() {
        if (vars[GtVarBits.griffin_asleep] == 0) {
            runQuestSection(null, dialogue, "Trying to talk to Grimgnash after he's asleep")
            return
        }
        val owned = GtObjs.feather in inv || GtObjs.feather in bank || vars[GtVarBits.given_feather] == 1
        if (owned) {
            mesbox("You already have a feather from Grimgnash's nest. You don't need another one.")
            return
        }
        invAddOrDrop(objRepo, GtObjs.feather)
        mesbox("You quickly take a feather while Grimgnash is sleeping.")
    }

    companion object {
        const val NOT_STARTED = 0
        const val ITEMS = 10
        const val BEANS = 20
        const val COMPLETE = 60

        const val LASH_BOX =
            "Grimgnash lashes out at you and you recoil backwards in pain. You must be more careful what you say. Grimgnash could eat you at any moment!"
        const val ASLEEP_BOX =
            "It looks like that did the trick. Grimgnash is snoring loudly! You better grab the feather and get out before he wakes up again!"

        val GRIM_TALES =
            QuestDef(
                name = "Grim Tales",
                varbit = { GtVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "10,000 Farming XP",
                        "15,000 Herblore XP",
                        "5,000 Hitpoints XP",
                        "60,000 Woodcutting XP",
                        "25,000 Agility XP",
                        "25,000 Thieving XP",
                        "A dwarven helmet",
                    ),
                scrollObj = { GtObjs.dwarven_helmet },
            )
    }
}

/** Cross-part hooks. */
internal object GrimTalesHooks {
    /** Miazrqa before Rupert has told his story (part 2). */
    var miazrqaEarly: suspend ProtectedAccess.(Npc) -> Unit = {}

    /** Rupert at the tower window once he has told his story (part 3: the pendant). */
    var rupertInTower: (suspend ProtectedAccess.() -> Unit)? = null
}

internal object GtNpcs : NpcReferences() {
    val sylas = find("grim_sylas")
    val grimgnash = listOf(find("grim_grimgnash"), find("grim_grimgnash_awake"))
}

internal object GtObjs : ObjReferences() {
    val feather = find("grim_griffin_feather")
    val helmet = find("grim_helmet")
    val dwarven_helmet = find("grim_wear_helmet")
    val golden_goblin = find("grim_golden_goblin")
    val beans = find("grim_beans")
}

internal object GtLocs : LocReferences() {
    /** Grimgnash's feather pile (QH 2864,3510). */
    val feathers = find("grim_feather_pile")
}

internal object GtVarBits : VarBitReferences() {
    val quest = find("grim_quest")
    val storyline = find("grim_storyline")
    val griffin_asleep = find("grim_griffin_asleep")
    val given_feather = find("grim_given_feather")
    val given_helmet = find("grim_given_helmet")
}
