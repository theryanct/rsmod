package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.showQuestComplete
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdVarBits
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.util.CompactableIntArray
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Defeating the Culinaromancer (OSRS Wiki; Transcript of the same name): the
 * portal in Lumbridge Castle's dining room, the arena behind it and its six fights in order. What
 * each boss does in a fight is its own script (AgrithNaNa, ...); this one only spawns them.
 *
 * Progress: [RfdVarBits.main] 4 (the portal is open) and 5 (done), and [FinaleVarBits.beaten], the
 * bosses beaten so far (0..5). Leaving in any way keeps the beaten bosses and restarts the current one.
 *
 * One timer runs while the player is in the arena ([tick]) and is the only thing that starts a fight or
 * cleans up, so a closed chat, a login, a death or a teleport can't leave the player without a boss.
 *
 * Authored (not Wiki): the requirement check's place and message, the arrival tile, where the
 * Culinaromancer stands while he talks, and that a normal death follows the server's usual rules.
 */
class RfdFinale
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val launcher: ProtectedAccessLauncher,
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val weapons: KnockedWeapons,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdFinale::class.java, "rfd_finale") }

    /** The base forms: the multi forms are hidden at 4 (him) and 5 (Aris), and their heads with them. */
    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Culinaromancer" to RfdFinaleNpcs.culinaromancer_base, "Aris" to RfdNpcs.aris_base)
    }

    // transient: the boss whose "Upon killing" line is still to be said; lost with a logout, like any chat.
    private val lastWords = HashMap<Int, FinaleBoss>()

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_FINALE) {
            // Never onto the arena's floor: the player is about to leave it.
            val at = if (inArena(player.coords)) CASTLE_SIDE else player.coords
            invAddOrDrop(objRepo, FinaleObjs.lamp, coords = at)
        }
        // Wiki: "your prayers will not work at all". Teleporting out is allowed.
        AreaBlocks.register(
            AreaBlocks.Block("Culinaromancer's arena", teleport = false, prayer = true) { inArena(it.coords) }
        )
        onLocOpLabel(locTypes, FinaleLocs.portal, "Use") { enterPortal() }
        onLocOpLabel(locTypes, FinaleLocs.exit_portal, "Use") { leave() }
        onPlayerSoftTimer(FinaleTimers.arena) { player.tick() }
        onPlayerLogin { if (inArena(player.coords)) player.begin() }
        onPlayerLogout {
            lastWords.remove(player.uid.packed)
            weapons.giveBack(player)
        }
    }

    /* In and out */

    private suspend fun ProtectedAccess.enterPortal() {
        if (player.questState(RFD_FINALE) != PORTAL_OPEN) return
        if (!player.meetsRequirements()) {
            // Authored (not Wiki): where the requirements are checked, and this message.
            mes(
                "You need $QUEST_POINTS quest points, and to have completed Desert Treasure I and Horror from the Deep, " +
                    "to face the Culinaromancer."
            )
            return
        }
        if (player.beaten == 0) runQuestSection(null, dialogue, "Entering the portal for the first time", speakers = speakers)
        telejump(ARRIVAL)
        player.begin()
    }

    private fun Player.meetsRequirements(): Boolean =
        questPoints >= QUEST_POINTS && isQuestComplete(DESERT_TREASURE) && isQuestComplete(HORROR_FROM_THE_DEEP)

    private fun ProtectedAccess.leave() {
        player.end()
        telejumpNear(CASTLE_SIDE)
    }

    private fun Player.begin() {
        disablePrayers()
        softTimer(FinaleTimers.arena, 1)
    }

    private fun Player.end() {
        clearSoftTimer(FinaleTimers.arena)
        lastWords.remove(uid.packed)
        spawns.despawn(this, BOSS_KEY)
        spawns.despawn(this, HOST_KEY)
        weapons.giveBack(this)
    }

    private fun Player.tick() {
        when {
            !inArena(coords) -> end()
            // Beaten and still here (a logout during the last scene): out. Busy in that scene: not yet.
            questState(RFD_FINALE) != PORTAL_OPEN -> launcher.launch(this) { leave() }
            // Busy (in a chat, dying): the next tick tries again.
            spawns.active(this, BOSS_KEY) == null -> launcher.launch(this) { nextFight() }
            else -> keepFighting()
        }
    }

    /**
     * An npc drops its attack for good while the player is still in combat with something else, as right
     * after killing the last boss: the order is given again until it holds.
     */
    private fun Player.keepFighting() {
        val boss = spawns.active(this, BOSS_KEY) ?: return
        if (hitpoints > 0 && boss.hitpoints > 0 && boss.mode !in ATTACKING) boss.opPlayer2(this, aiInteractions)
    }

    /* The fights */

    private suspend fun ProtectedAccess.nextFight() {
        lastWords.remove(player.uid.packed)?.let { runQuestSection(null, dialogue, "Upon killing ${it.title}", speakers = speakers) }
        val boss = FinaleBosses.ALL[player.beaten]
        val last = boss === FinaleBosses.ALL.last()
        if (!last) spawns.spawn(player, HOST_KEY, boss.host(), HOST_POST, BOSS_LIFETIME)
        // Walking off or closing the chat starts the fight too.
        commitOnClose({ startFight(boss) }) {
            runQuestSection(null, dialogue, "Fighting ${boss.title}", speakers = speakers)
        }
    }

    private fun ProtectedAccess.startFight(boss: FinaleBoss) {
        spawns.despawn(player, HOST_KEY)
        // Gone (logged out with the chat open) or left: no fight to start.
        if (!player.isSlotAssigned || !inArena(player.coords)) return
        boss.shout?.let { spawns.spawn(player, HOST_KEY, boss.host(), HOST_POST, SHOUT_LIFETIME).say(it) }
        spawns.spawn(player, BOSS_KEY, boss.npc(), BOSS_POST, BOSS_LIFETIME, attack = true, onKilled = { it.killed(boss) })
    }

    private fun Player.killed(boss: FinaleBoss) {
        val index = FinaleBosses.ALL.indexOf(boss)
        if (questState(RFD_FINALE) != PORTAL_OPEN || beaten != index) return
        if (index < FinaleBosses.ALL.lastIndex) {
            VarPlayerIntMapSetter.set(this, FinaleVarBits.beaten, index + 1)
            if (inArena(coords)) lastWords[uid.packed] = boss
            return
        }
        win()
    }

    /** The quest and its reward are granted at once, before the last scene, so no logout can split them. */
    @OptIn(InternalApi::class)
    private fun Player.win() {
        launcher.launchLenient(this) {
            if (player.grantQuest(RFD_FINALE)) with(QuestRewards) { grant(RFD_FINALE) }
            val here = inArena(player.coords)
            if (here) spawns.spawn(player, HOST_KEY, RfdFinaleNpcs.dead, BOSS_POST, DEATH_LIFETIME).anim(FinaleSeqs.inflate)
            commitOnClose({
                if (inArena(player.coords)) leave()
                showQuestComplete(RFD_FINALE)
            }) {
                runQuestSection(null, dialogue, "Upon killing the Culinaromancer", speakers = speakers)
            }
        }
    }

    companion object {
        /** [RfdVarBits.main]: the council is free and the Culinaromancer has fled through his portal. */
        const val PORTAL_OPEN = 4
        const val COMPLETE = 5

        private const val QUEST_POINTS = 175

        /** Quest Helper's zone for the arena, the same as its floor in the cache map. */
        fun inArena(at: CoordGrid): Boolean = at.level == 2 && at.x in 1889..1910 && at.z in 5345..5366

        /** Quest Helper: every boss at 1900,5355. The other tiles are authored. */
        val BOSS_POST = CoordGrid(1900, 5355, 2)
        private val HOST_POST = CoordGrid(1900, 5360, 2)
        val ARRIVAL = CoordGrid(1893, 5355, 2)
        /** Beside the portal in the castle's own dining room (3209,3218). */
        val CASTLE_SIDE = CoordGrid(3208, 3218, 0)

        private const val BOSS_KEY = "rfd_finale_boss"
        private const val HOST_KEY = "rfd_finale_host"

        /** Long enough for any fight; the tick brings back a boss that ran out. */
        private const val BOSS_LIFETIME = 10_000
        private const val SHOUT_LIFETIME = 5
        private const val DEATH_LIFETIME = 10

        private val ATTACKING = setOf(NpcMode.OpPlayer2, NpcMode.ApPlayer2)

        val RFD_FINALE =
            QuestDef(
                name = "Defeating the Culinaromancer",
                varbit = { RfdVarBits.main },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "An antique lamp worth 20,000 XP",
                        "Full access to the Culinaromancer's Chest",
                    ),
                scrollObj = { FinaleObjs.lamp },
                listRow = "subquest_rfd_finale",
            )
    }
}

/** Bosses beaten so far, 0..5 (Quest Helper reads the same field). */
internal val Player.beaten: Int
    get() = vars[FinaleVarBits.beaten].coerceIn(0, FinaleBosses.ALL.lastIndex)

/**
 * One fight: the transcript's [title] for it, the boss, the Culinaromancer's [host] form that talks
 * first and the line he [shout]s as the fight starts.
 */
internal class FinaleBoss(val title: String, val npc: () -> NpcType, val host: () -> NpcType, val shout: String?)

/** The six fights in order. */
internal object FinaleBosses {
    val ALL: List<FinaleBoss> =
        listOf(
            FinaleBoss("Agrith-Na-Na", { RfdFinaleNpcs.agrith }, { RfdFinaleNpcs.hosts[0] }, "Say hello to my little friend!"),
            FinaleBoss("Flambeed", { RfdFinaleNpcs.flambeed }, { RfdFinaleNpcs.hosts[1] }, "I will not be thwarted by you!"),
            FinaleBoss("Karamel", { RfdFinaleNpcs.karamel }, { RfdFinaleNpcs.hosts[2] }, "I have waited a long time for my revenge!"),
            FinaleBoss("Dessourt", { RfdFinaleNpcs.dessourt }, { RfdFinaleNpcs.hosts[3] }, "Let's see how you deal with this!"),
            FinaleBoss(
                "the Gelatinnoth Mother",
                { RfdFinaleNpcs.mother_forms.first() },
                { RfdFinaleNpcs.hosts[4] },
                "You've been lucky so far, but no more!",
            ),
            FinaleBoss("the Culinaromancer", { RfdFinaleNpcs.culinaromancer }, { RfdFinaleNpcs.culinaromancer }, null),
        )
}

internal object RfdFinaleNpcs : NpcReferences() {
    val culinaromancer_base = find("hundred_culinaromancer_base")
    val agrith = find("hundred_minion1")
    val flambeed = find("hundred_minion2")
    val karamel = find("hundred_minion3")
    val dessourt = find("hundred_minion4")
    /** In npc id order (white, orange, blue, red, green, brown), not the order she cycles in; the fight starts white. */
    val mother_forms = listOf("air", "melee", "water", "fire", "ranged", "earth").map { find("hundred_minion5_$it") }
    val culinaromancer = find("hundred_culinaromancer_final")
    /** With a book, one form per minion he calls. */
    val hosts = (1..5).map { find("hundred_culinaromancer_book$it") }
    val dead = find("hundred_culinaromancer_dead")
}

/**
 * - The dining room's Culinaromancer shows at main var 3 only: at 4 he has fled (the cache shows him at 4
 *   too, with nothing to click).
 * - The bosses follow the player anywhere in the arena.
 */
internal object FinaleNpcEditor : NpcEditor() {
    private const val CULINAROMANCER_BASE = 3400
    private const val ARENA_SIZE = 22
    private const val FLAMBEED_STRENGTH = 58

    init {
        edit(RfdNpcs.culinaromancer) {
            multiNpc = CompactableIntArray(intArrayOf(-1, -1, -1, CULINAROMANCER_BASE, -1, -1, -1))
        }
        for (boss in listOf(RfdFinaleNpcs.agrith, RfdFinaleNpcs.karamel)) {
            edit(boss) { maxRange = ARENA_SIZE }
        }
        edit(RfdFinaleNpcs.dessourt) {
            maxRange = ARENA_SIZE
            timer = 1
        }
        for (form in RfdFinaleNpcs.mother_forms) {
            edit(form) {
                maxRange = ARENA_SIZE
                timer = MotherRules.COLOUR_TICKS
            }
        }
        // Wiki: max hit 25. The cache gives him no strength bonus, which would make it 13.
        edit(RfdFinaleNpcs.flambeed) {
            maxRange = ARENA_SIZE
            param[params.melee_strength] = FLAMBEED_STRENGTH
        }
        edit(RfdFinaleNpcs.culinaromancer) { maxRange = ARENA_SIZE }
    }
}

internal object FinaleLocs : LocReferences() {
    /** `hundred_portal_multi`'s face at main var 4. */
    val portal = find("hundred_portal_active")
    val exit_portal = find("hundred_exit_portal")
}

internal object FinaleObjs : ObjReferences() {
    val lamp = find("hundred_rewardlamp")
}

internal object FinaleSeqs : SeqReferences() {
    val inflate = find("inflate")
    val agrith_cast = find("agrith_nana_ranged_attack")
}

internal object FinaleTimers : TimerReferences() {
    /** Custom timer (65634, never saved): every tick while in the arena. */
    val arena = find("rfd_finale_arena")
}

internal object FinaleVarBits : VarBitReferences() {
    val beaten = find("hundred_minionskilled_tally")
}
