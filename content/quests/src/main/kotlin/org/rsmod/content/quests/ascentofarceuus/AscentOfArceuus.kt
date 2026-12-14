package org.rsmod.content.quests.ascentofarceuus

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.sameSideOfWall
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Ascent of Arceuus (OSRS Wiki; Transcript:The Ascent of Arceuus). Cache quest varbit
 * `arcquest` (varp `arcquest_main`; cache db endstate 14; Client of Kourend and 12 Hunter, not
 * boostable, to start). The stages follow the cache multis keyed on `arcquest`:
 * - 0 not started; 1 Mori sent you to Councillor Andrews; 2 he won't help; 3 Mori sent you to Lord
 *   Arceuus (Tower of Magic);
 * - 4 the Tower Mage let you in: five Tormented Souls (ArcSouls) haunt the ground floor; 5 they're
 *   gone; 7 Asteros told you about the Tasakaal (Mori and Thana's body are gone from 6; 6 itself is
 *   not used);
 * - 8 the Tasakaal want the trapped soul freed (the Ancient Grave opens); 9 the grave inspected:
 *   the tracks (ArcTracking, `arcquest_hunting_trail_1..6`); 10 the trapped soul found; 11 freed;
 * - 12 the Tasakaal found the device (`arcquest_device_location` picks one of the four rocks round
 *   the Dark Altar); 13 smashed (`trobin_arceuus_tower_vis` 1: Lord Trobin leaves his trance);
 * - 14 complete: 1 QP, 2,000 coins, 1,500 Hunter XP, 500 Runecraft XP and A Dark Disposition.
 *
 * Npcs: Mori, Andrews, Asteros and both Lord Trobins are op-less multinpc bases (their Talk-to is
 * forwarded from the base); the Tower Mages and the Tasakaal are plain npcs. The tower's quest
 * doors and stairs (`arcquest_tower_door_*`, `arcquest_stairs_*`) are ours; the Karuulm elevator is
 * generic-locs' KaruulmElevator.
 *
 * Not built: the Nightmare Zone Trapped Soul (no Nightmare Zone) and the Arceuus graceful recolour
 * (Grace has no recolours yet); the memoir page's teleport (Kharedst's memoirs has no ops yet).
 * Pre-2024 favour (and its certificate) is gone, as in OSRS.
 */
class AscentOfArceuus
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "ascent_of_arceuus") }
    private val andrewsTalk by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "councillor_andrews") }
    private val mageTalk by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "tower_mage") }
    private val moriTalk by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "mori") }
    private val trobinTalk by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "trobin_arceuus") }
    private val asterosTalk by lazy { QuestDialogue.load(AscentOfArceuus::class.java, "asteros_arceuus") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Tower Mage" to AoaNpcs.tower_guard,
            "Kaal-Xil-Dar" to AoaNpcs.kaal_xil,
            "Kaal-Ket-Jor" to AoaNpcs.kaal_ket,
            "Kaal-Mej-San" to AoaNpcs.kaal_mej,
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, AoaNpcs.mori, AoaNpcs.mori_vis)
            register(npcTypes, AoaNpcs.mori_vis, ASCENT_OF_ARCEUUS, wants = { true }) { talkMori(it) }
            forwardBase(npcTypes, AoaNpcs.mori_post, AoaNpcs.mori_post_vis)
            register(npcTypes, AoaNpcs.mori_post_vis, ASCENT_OF_ARCEUUS, wants = { true }) {
                section(it, moriTalk, "After The Ascent of Arceuus")
            }
            forwardBase(npcTypes, AoaNpcs.andrews, AoaNpcs.andrews_vis)
            register(npcTypes, AoaNpcs.andrews_vis, ASCENT_OF_ARCEUUS, wants = { true }) { talkAndrews(it) }
            for (guard in listOf(AoaNpcs.tower_guard, AoaNpcs.tower_mage1)) {
                register(npcTypes, guard, ASCENT_OF_ARCEUUS, wants = { true }) { talkGuard(it) }
            }
            for (mage in AoaNpcs.inside_mages) {
                register(npcTypes, mage, ASCENT_OF_ARCEUUS, wants = { true }) { talkInsideMage(it) }
            }
            forwardBase(npcTypes, AoaNpcs.asteros, AoaNpcs.asteros_vis)
            register(npcTypes, AoaNpcs.asteros_vis, ASCENT_OF_ARCEUUS, wants = { true }) { talkAsteros(it) }
            forwardBase(npcTypes, AoaNpcs.trobin_focus, AoaNpcs.trobin_focus_vis)
            register(npcTypes, AoaNpcs.trobin_focus_vis, ASCENT_OF_ARCEUUS, wants = { true }) { talkTrance(it) }
            forwardBase(npcTypes, AoaNpcs.trobin, AoaNpcs.trobin_vis)
            register(npcTypes, AoaNpcs.trobin_vis, ASCENT_OF_ARCEUUS, wants = { true }) { talkTrobin(it) }
            for (kaal in listOf(AoaNpcs.kaal_xil, AoaNpcs.kaal_ket, AoaNpcs.kaal_mej)) {
                register(npcTypes, kaal, ASCENT_OF_ARCEUUS, wants = { true }) { talkTasakaal(it) }
            }
        }
        for (door in listOf(AoaLocs.door_left, AoaLocs.door_right)) {
            onLocOpLabel(locTypes, door, "Open") { openDoor(it) }
        }
        for (stairs in listOf(AoaLocs.stairs_lower_left, AoaLocs.stairs_lower_right)) {
            onLocOpLabel(locTypes, stairs, "Climb") { climbUp(it) }
        }
        for (stairs in listOf(AoaLocs.stairs_upper_left, AoaLocs.stairs_upper_right)) {
            onLocOpLabel(locTypes, stairs, "Climb") { climbDown(it) }
        }
        for (rocks in listOf(AoaLocs.rocks1, AoaLocs.rocks2)) {
            onLocOpLabel(locTypes, rocks, "Inspect") { inspectRocks(it) }
        }
        onEvent<NpcKilledEvent> { tormentedKilled(this) }
        onPlayerLogin { if (player.aoaState == IN_TOWER && inTower(player.coords)) ensureTormented(player) }
        onPlayerLogout { despawnTormented(player) }
        QuestRewards.register(ASCENT_OF_ARCEUUS) {
            invAddOrDrop(objRepo, AoaObjs.coins, REWARD_COINS)
            statAdvance(stats.hunter, HUNTER_XP * xpMods.get(player, stats.hunter))
            statAdvance(stats.runecrafting, RUNECRAFT_XP * xpMods.get(player, stats.runecrafting))
            invAddOrDrop(objRepo, AoaObjs.dark_disposition)
            VarPlayerIntMapSetter.set(player, AoaVarBits.trobin_vis, 1)
        }
    }

    /* State and dialogue */

    private val ProtectedAccess.state: Int
        get() = player.questState(ASCENT_OF_ARCEUUS)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(ASCENT_OF_ARCEUUS, value)
    }

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        player.isQuestComplete(CLIENT_OF_KOUREND) && player.statBase(stats.hunter) >= HUNTER_LEVEL

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        source: QuestDialogue,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        run(npc, source.section(title), BelowHooks(hooks, source.section(title), speakers))
    }

    private suspend fun ProtectedAccess.run(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks) {
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        }
    }

    /* Mori */

    private suspend fun ProtectedAccess.talkMori(npc: Npc) {
        when (state) {
            0 -> {
                val met = meetsRequirements()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not have the requirements to start the quest:" to { !met },
                                "If the player has the requirements to start the quest:" to { met },
                            ),
                        options = mapOf("Yes." to { if (met && state == 0) setState(STARTED) }),
                    )
                section(npc, dialogue, "Talking to Mori", hooks)
            }
            STARTED -> section(npc, dialogue, "Talking to Mori again")
            ANDREWS_TOLD -> {
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("What should we do now?" to { if (state == ANDREWS_TOLD) setState(SENT_TO_TOWER) })
                    )
                section(npc, dialogue, "Returning to Mori", hooks)
            }
            else -> section(npc, dialogue, "Talking to Mori again (2)")
        }
    }

    /* Councillor Andrews */

    private suspend fun ProtectedAccess.talkAndrews(npc: Npc) {
        val council = andrewsHooks()
        when (state) {
            STARTED -> {
                val hooks =
                    AndrewsHooks(
                        council,
                        onDeath = { if (state == STARTED) setState(ANDREWS_TOLD) },
                    )
                section(npc, dialogue, "Talking to Councillor Andrews", hooks)
            }
            in ANDREWS_TOLD until COMPLETE -> section(npc, dialogue, "Talking to Councillor Andrews again", AndrewsHooks(council))
            else -> section(npc, andrewsTalk, "Standard dialogue", council)
        }
    }

    private fun andrewsHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    // The Queen of Thieves isn't built: Councillor Hughes is still in office.
                    "If the player has not completed The Queen of Thieves:" to { true },
                    "If the player has completed The Queen of Thieves:" to { false },
                )
        )

    /**
     * The quest section lists Andrews' everyday options without their replies (`quest=No`):
     * those run his standard conversation's branch.
     */
    private inner class AndrewsHooks(
        private val base: SimpleQuestHooks,
        private val onDeath: suspend () -> Unit = {},
    ) : QuestDialogueHooks by base {
        override suspend fun Dialogue.onOption(label: String) {
            if (label == DEATH_OPTION) {
                onDeath()
                return
            }
            if (label in ANDREWS_EVERYDAY) {
                QuestDialogueRunner(base, speakers).run(this, andrewsTalk.branch("Standard dialogue", label))
            }
        }
    }

    /* The Tower Mages and the tower */

    private suspend fun ProtectedAccess.talkGuard(npc: Npc) {
        when {
            state == SENT_TO_TOWER -> askToEnter(npc)
            state >= IN_TOWER -> section(npc, mageTalk, "After The Ascent of Arceuus")
            else -> section(npc, mageTalk, "Before The Ascent of Arceuus")
        }
    }

    private suspend fun ProtectedAccess.askToEnter(npc: Npc?) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes." to {
                            if (state == SENT_TO_TOWER) {
                                setState(IN_TOWER)
                                telejump(TOWER_INSIDE)
                                ensureTormented(player)
                            }
                        }
                    )
            )
        section(npc, dialogue, "Entering the Tower of Magic", hooks)
    }

    private suspend fun ProtectedAccess.talkInsideMage(npc: Npc) {
        when (state) {
            IN_TOWER -> section(npc, dialogue, "Ghost-Busting")
            SOULS_CLEARED -> section(npc, dialogue, "Post-Ghost-Bust")
            else -> section(npc, mageTalk, "Inside the tower")
        }
    }

    private suspend fun ProtectedAccess.openDoor(door: BoundLocInfo) {
        val inside = sameSideOfWall(door, player.coords, TOWER_INSIDE)
        if (!inside && state < IN_TOWER) {
            if (state == SENT_TO_TOWER) {
                askToEnter(null)
            } else {
                // Wiki (Transcript:Tower Mage): the same line when trying to open the door.
                section(null, mageTalk, "Before The Ascent of Arceuus")
            }
            return
        }
        passThroughWall(door)
        if (!inside && state == IN_TOWER) ensureTormented(player)
    }

    private suspend fun ProtectedAccess.climbUp(stairs: BoundLocInfo) {
        if (state == IN_TOWER) {
            mes("You should deal with these souls first.") // authored
            return
        }
        arriveDelay()
        telejump(CoordGrid(UPPER_LANDING_X, stairs.coords.z, 1))
    }

    private suspend fun ProtectedAccess.climbDown(stairs: BoundLocInfo) {
        arriveDelay()
        telejump(CoordGrid(LOWER_LANDING_X, stairs.coords.z, 0))
    }

    /* The Tormented Souls (ground floor, while the quest is at IN_TOWER) */

    /** Each player's souls (temp spawns) and how many they've freed since they appeared. */
    private val tormented = HashMap<Int, MutableList<Npc>>()
    private val freed = HashMap<Int, Int>()

    /** Spawns the five souls unless some are still about (one goes for the player at once). */
    private fun ensureTormented(player: Player) {
        val key = player.uid.packed
        val alive = tormented[key]?.filter { it.isSlotAssigned }.orEmpty()
        if (alive.isNotEmpty()) return
        freed[key] = 0
        val spawned = ArrayList<Npc>()
        for ((index, tile) in SOUL_TILES.withIndex()) {
            val type = if (index % 2 == 0) AoaNpcs.tormented_soul1 else AoaNpcs.tormented_soul2
            val npc = Npc(npcTypes[type], tile)
            npcRepo.add(npc, TORMENTED_TICKS)
            spawned += npc
        }
        tormented[key] = spawned
        spawned.first().opPlayer2(player, aiInteractions)
    }

    private fun despawnTormented(player: Player) {
        val key = player.uid.packed
        tormented.remove(key)?.forEach { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        freed.remove(key)
    }

    private fun tormentedKilled(event: NpcKilledEvent) {
        val id = event.npc.type.id
        if (id != AoaNpcs.tormented_soul1.id && id != AoaNpcs.tormented_soul2.id) return
        val player = event.hero
        if (player.aoaState != IN_TOWER) return
        val key = player.uid.packed
        val count = (freed[key] ?: 0) + 1
        freed[key] = count
        if (count < SOULS) return
        despawnTormented(player)
        player.setAoaState(SOULS_CLEARED)
    }

    /* Asteros and Lord Trobin */

    private suspend fun ProtectedAccess.talkAsteros(npc: Npc) {
        when (state) {
            SOULS_CLEARED -> {
                section(npc, dialogue, "Talking to Asteros Arceuus")
                if (state == SOULS_CLEARED) setState(TASAKAAL_SENT)
            }
            in TASAKAAL_SENT until DEVICE_SMASHED -> section(npc, dialogue, "Talking to Asteros again")
            DEVICE_SMASHED -> section(npc, dialogue, "Talking to Asteros")
            COMPLETE -> section(npc, asterosTalk, "After the Ascent of Arceuus")
            else -> startDialogue(npc) { chatNpc(neutral, "I'm sorry, I can't talk right now.") } // authored
        }
    }

    private suspend fun ProtectedAccess.talkTrance(npc: Npc) {
        // authored: Lord Trobin channelling the Dark Altar (his examine: "a magical trance").
        startDialogue(npc) { mesbox("Lord Arceuus seems to be in some sort of magical trance.") }
    }

    private suspend fun ProtectedAccess.talkTrobin(npc: Npc) {
        if (state == DEVICE_SMASHED) {
            finish(npc)
            return
        }
        val standard = trobinTalk.section("Standard dialogue")
        val hooks = trobinHooks()
        if (state >= COMPLETE && lostPage()) {
            val lost = trobinTalk.section("If the player lost the memoir page before using it on the memoir")
            startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, lost.filterIsInstance<Node.Line>()) }
            invAddOrDrop(objRepo, AoaObjs.dark_disposition)
            run(npc, standard.drop(1), hooks)
            return
        }
        run(npc, standard, hooks)
    }

    private fun trobinHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    // A Kingdom Divided isn't built.
                    "If the player has not completed A Kingdom Divided:" to { true },
                    "If the player has completed A Kingdom Divided:" to { false },
                )
        )

    /** A Dark Disposition neither held, banked nor added to Kharedst's memoirs. */
    private fun ProtectedAccess.lostPage(): Boolean =
        !carries(AoaObjs.dark_disposition) &&
            invTotal(bank, AoaObjs.dark_disposition) == 0 &&
            player.vars[AoaVarBits.memoir_page] == 0

    /**
     * The thanks, then the quest complete scroll. His closing "Now, can I help you further?" and
     * everyday menu are what talking to him again gives (the scroll is up by then).
     */
    private suspend fun ProtectedAccess.finish(npc: Npc) {
        val nodes = dialogue.section("Talking to Lord Arceuus")
        val split = nodes.indexOfFirst { it is Node.Line && it.text.startsWith(FURTHER_LINE) }
        val thanks = if (split > 0) nodes.subList(0, split) else nodes
        run(npc, thanks, SimpleQuestHooks())
        if (state != DEVICE_SMASHED) return
        completeQuest(ASCENT_OF_ARCEUUS)
    }

    /* The Tasakaal */

    private suspend fun ProtectedAccess.talkTasakaal(npc: Npc) {
        when (state) {
            TASAKAAL_SENT -> {
                section(npc, dialogue, "First encounter")
                if (state == TASAKAAL_SENT) setState(SOUL_TASK)
            }
            in SOUL_TASK until SOUL_FREED -> section(npc, dialogue, "Talking to the Tasakaal again")
            SOUL_FREED -> {
                section(npc, dialogue, "Returning to the Tasakaal after freeing the trapped soul")
                if (state == SOUL_FREED) {
                    rollDevice()
                    setState(DEVICE_TOLD)
                }
            }
            DEVICE_TOLD -> section(npc, dialogue, "Talking to the Tasakaal again (2)")
            // authored: the Tasakaal's own transcript line outside their part of the quest.
            else -> startDialogue(npc) { chatNpc(neutral, "Your presence is not desired.") }
        }
    }

    /* The device by the Dark Altar */

    private fun ProtectedAccess.rollDevice() {
        if (player.vars[AoaVarBits.device_location] in 1..DEVICE_ROCKS.size) return
        VarPlayerIntMapSetter.set(player, AoaVarBits.device_location, random.of(1, DEVICE_ROCKS.size))
    }

    private suspend fun ProtectedAccess.inspectRocks(rocks: BoundLocInfo) {
        if (state != DEVICE_TOLD) {
            mes("Nothing interesting happens.") // wrong state: the default Inspect reply
            return
        }
        arriveDelay()
        rollDevice()
        val index = DEVICE_ROCKS.indexOf(rocks.coords) + 1
        if (index != player.vars[AoaVarBits.device_location]) {
            mes("You inspect the rocks but find nothing.") // authored
            return
        }
        // Committed before the pages (the device is smashed as it's found).
        setState(DEVICE_SMASHED)
        VarPlayerIntMapSetter.set(player, AoaVarBits.trobin_vis, 1)
        section(null, dialogue, "Smashing the device")
    }

    companion object {
        const val STARTED = 1
        const val ANDREWS_TOLD = 2
        const val SENT_TO_TOWER = 3
        const val IN_TOWER = 4
        const val SOULS_CLEARED = 5
        const val TASAKAAL_SENT = 7
        const val SOUL_TASK = 8
        const val TRACKING = 9
        const val SOUL_FOUND = 10
        const val SOUL_FREED = 11
        const val DEVICE_TOLD = 12
        const val DEVICE_SMASHED = 13
        const val COMPLETE = 14

        private const val HUNTER_LEVEL = 12
        /* Five Tormented Souls (Wiki); they fade if left alone this long (ticks). */
        private const val SOULS = 5
        private const val TORMENTED_TICKS = 1_000

        /** Ground floor tiles clear of furniture (cache map). */
        private val SOUL_TILES: List<CoordGrid> =
            listOf(
                CoordGrid(1590, 3817, 0),
                CoordGrid(1592, 3821, 0),
                CoordGrid(1587, 3822, 0),
                CoordGrid(1578, 3818, 0),
                CoordGrid(1573, 3820, 0),
            )
        private const val REWARD_COINS = 2_000
        /** Cache db stat_xp_awarded: hunter 15000, runecraft 5000 (tenths); Wiki 1,500 / 500. */
        private const val HUNTER_XP = 1_500.0
        private const val RUNECRAFT_XP = 500.0

        private const val DEATH_OPTION = "There's been a death in Arceuus."
        private val ANDREWS_EVERYDAY =
            setOf("Who are you?", "Tell me about the Kourend Council.", "Time for me to go.")
        private const val FURTHER_LINE = "Now, can I help you further?"

        /** Inside the Tower of Magic's doors (the wall is on the west edge of x 1596). */
        val TOWER_INSIDE: CoordGrid = CoordGrid(1595, 3819, 0)

        /** Ground floor x 1569..1595 (the hall the souls haunt). */
        fun inTower(c: CoordGrid): Boolean = c.level == 0 && c.x in 1569..1595 && c.z in 3806..3834

        /* The tower stairs climb westward: the 1st floor landing is west of the upper stairs (x
         * 1581-1584), the ground floor one east of the lower stairs (x 1584-1586). */
        private const val UPPER_LANDING_X = 1580
        private const val LOWER_LANDING_X = 1587

        /** `arcquest_device_location` 1..4: the rocks round the Dark Altar (map order). */
        val DEVICE_ROCKS: List<CoordGrid> =
            listOf(
                CoordGrid(1706, 3888, 0),
                CoordGrid(1713, 3892, 0),
                CoordGrid(1713, 3875, 0),
                CoordGrid(1722, 3881, 0),
            )

        val ASCENT_OF_ARCEUUS =
            QuestDef(
                name = "The Ascent of Arceuus",
                varbit = { AoaVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "2,000 Coins",
                        "1,500 Hunter XP",
                        "500 Runecraft XP",
                        "A Dark Disposition (memoir page)",
                    ),
                scrollObj = { AoaObjs.dark_disposition },
                listRow = "quest_ascentofarceuus",
            )
    }
}

internal val Player.aoaState: Int
    get() = questState(AscentOfArceuus.ASCENT_OF_ARCEUUS)

internal fun Player.setAoaState(value: Int) {
    setQuestState(AscentOfArceuus.ASCENT_OF_ARCEUUS, value)
}

/**
 * Wiki `below` after an option: the conversation carries on in the option "below" it — the next
 * option of the same menu (Mori's "The Ascent of Arceuus?" -> "We should let someone know about
 * this."), or, for a menu's last option, the same-labelled option elsewhere in the section (Mori's
 * nested "I shouldn't get involved."). A first player line already said is skipped.
 */
internal class BelowHooks(
    private val base: QuestDialogueHooks,
    private val root: List<Node>,
    private val speakers: Map<String, NpcType>,
) : QuestDialogueHooks by base {
    private var last: String? = null

    override suspend fun Dialogue.onOption(label: String) {
        last = label
        with(base) { onOption(label) }
    }

    override fun takesOver(tag: String): Boolean = (tag == "below" && target() != null) || base.takesOver(tag)

    override suspend fun Dialogue.onAction(tag: String) {
        val next = if (tag == "below") target() else null
        if (next == null) {
            with(base) { onAction(tag) }
            return
        }
        val (from, to) = next
        val said = from.children.filterIsInstance<Node.Line>().lastOrNull()
        val first = to.children.firstOrNull() as? Node.Line
        val rest =
            if (said != null && first != null && first.speaker == "Player" && first.text == said.text) {
                to.children.drop(1)
            } else {
                to.children
            }
        last = to.label
        // The option "below" runs as if picked (its hook too: Mori's "What should we do now?").
        with(base) { onOption(to.label) }
        QuestDialogueRunner(this@BelowHooks, speakers).run(this, rest)
    }

    /** (the option that ended with `below`, the option to continue in). */
    private fun target(): Pair<Node.Option, Node.Option>? {
        val label = last ?: return null
        val groups = ArrayList<List<Node.Option>>()
        collect(root, groups)
        for (group in groups) {
            val index =
                group.indexOfFirst { opt ->
                    opt.label == label && (opt.children.lastOrNull() as? Node.Action)?.tag == "below"
                }
            if (index < 0) continue
            val from = group[index]
            val same =
                groups.flatten().firstOrNull { it !== from && it.label == label && it.children.isNotEmpty() }
            val to = same ?: group.getOrNull(index + 1) ?: return null
            return from to to
        }
        return null
    }

    private fun collect(nodes: List<Node>, out: MutableList<List<Node.Option>>) {
        var i = 0
        while (i < nodes.size) {
            if (nodes[i] is Node.Option) {
                val group = nodes.drop(i).takeWhile { it is Node.Option }.map { it as Node.Option }
                out += group
                i += group.size
                continue
            }
            i++
        }
        for (node in nodes) collect(node.children, out)
    }
}
