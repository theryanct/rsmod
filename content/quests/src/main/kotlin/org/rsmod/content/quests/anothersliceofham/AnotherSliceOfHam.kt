package org.rsmod.content.quests.anothersliceofham

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerQueue
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.specials.events.AncientMaceSpecialEvent
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestBranch
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.giantdwarf.GIANT_DWARF
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Another Slice of H.A.M. (OSRS Wiki quick guide + transcript; Quest Helper's `slice_quest` stages).
 *
 * States (varbit slice_quest, cache end 11): 0; 1 Ur-tag (or Ambassador Alvijar) sent you to the
 * dig, talk to Tegdak; 2 the six artefacts (slice_artifact_1..6: 0 buried, 1 dug up, 2 handed in;
 * hotspot N's multiloc reads varbit N, which is obj slice_artifact_N_dirty / _clean); 3 Zanik and the
 * mace to the goblin scribe; 4 Oldak; 5 the goblin generals; 6 the H.A.M. archer and mage on the
 * tower; 7 the generals again; 8 the sergeants; 9 the H.A.M. base; 10 Sigmund; 11 complete.
 *
 * Needs (not boostable) Attack 15 and Prayer 25, Death to the Dorgeshuun, The Giant Dwarf and The
 * Dig Site (Wiki). The dig is in the railway tunnel, through the doorway in Dorgesh-Kaan's south-west
 * (middle level); the doorway is open only while the dig and the scribe stage need it (Wiki: "The
 * staircase is closed while the train station is being completed" after the H.A.M. fight).
 *
 * Built in chapters (feat/world-quest-ham): chapter 1 states 0-3 (the dig), chapter 2 states 3-5
 * (Zanik follows you, [Followers] key [ZANIK_KEY]; the scribe; Oldak's sphere to the Goblin Village).
 */
class AnotherSliceOfHam
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val followers: Followers,
    private val spawns: TempSpawns,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Snipers killed in the H.A.M. ambush, per player (owner key), until the stage moves on. */
    // transient: logout despawns the snipers; the next login at stage 6 respawns both (a relog redoes the fight).
    private val snipersKilled = ConcurrentHashMap<Long, MutableSet<String>>()

    /** The H.A.M. base sneak, per player (owner key): the guards passed, the end guard engaged. */
    // transient: a relog in the base respawns the sergeants and the end guard, and the sneak starts over.
    private val sneak = ConcurrentHashMap<Long, Sneak>()

    private class Sneak {
        @Volatile var passed = false
        @Volatile var engaged = false
        /** Sergeants following you (2, 1 or 0): "Both of you follow me" / "One of you wait here" / ... */
        @Volatile var following = 2
        /** Ticks into the fight with the end guard (the shouts take turns). */
        @Volatile var fightTicks = 0
        /** A caught box is queued (once: re-queueing every tick would keep resetting it). */
        @Volatile var caughtQueued = false
    }

    private val tegdakDialogue by lazy { QuestDialogue.load(AnotherSliceOfHam::class.java, "tegdak") }

    private val dialogue by lazy { QuestDialogue.load(AnotherSliceOfHam::class.java, "ham") }

    private val speakers by lazy {
        mapOf(
            "Ur-tag" to AsohNpcs.urtag,
            "Ambassador Alvijar" to AsohNpcs.alvijar,
            "Tegdak" to AsohNpcs.tegdak,
            "Zanik" to AsohNpcs.zanik_dig,
            "Goblin scribe" to AsohNpcs.scribe,
            "Oldak" to OldakNpcs.oldak,
            "General Wartface" to AsohNpcs.wartface,
            "General Bentnoze" to AsohNpcs.bentnoze,
            "Grubfoot" to AsohNpcs.grubfoot,
            "Sigmund" to AsohNpcs.sigmund_village,
            "Sergeant Mossfists" to AsohNpcs.mossfists,
            "Sergeant Slimetoes" to AsohNpcs.slimetoes,
            "Sergeant Mossfists/Slimetoes" to AsohNpcs.mossfists,
            "Guard" to AsohNpcs.ham_guard,
        )
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ANOTHER_SLICE_OF_HAM)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(ANOTHER_SLICE_OF_HAM, value)

    override fun ScriptContext.startup() {
        JournalStages.register(ANOTHER_SLICE_OF_HAM) { journalStep(it) }
        QuestRewards.register(ANOTHER_SLICE_OF_HAM) {
            statAdvance(stats.mining, REWARD_XP * xpMods.get(player, stats.mining))
            statAdvance(stats.prayer, REWARD_XP * xpMods.get(player, stats.prayer))
            // The generals hand the mace over mid-quest (slice_received_mace): only if never given.
            if (player.vars[AsohVarbits.received_mace] == 0) invAddOrDrop(objRepo, AsohObjs.ancient_mace)
        }
        followers.persist(ZANIK_KEY, AsohNpcs.zanik_follower) { wantsZanik(it) }
        with(QuestTalk) {
            register(npcTypes, AsohNpcs.urtag, ANOTHER_SLICE_OF_HAM, wants = { state in 0 until COMPLETE }) {
                talkUrtag(it)
            }
            register(npcTypes, AsohNpcs.alvijar, ANOTHER_SLICE_OF_HAM, wants = { state in 0 until COMPLETE }) {
                talkAlvijar(it)
            }
            default(npcTypes, AsohNpcs.tegdak, ANOTHER_SLICE_OF_HAM, wants = { state >= TEGDAK }) {
                talkTegdak(it)
            }
            register(npcTypes, AsohNpcs.zanik_dig, ANOTHER_SLICE_OF_HAM, wants = { state in TEGDAK until COMPLETE }) {
                talkZanikAtDig(it)
            }
            register(npcTypes, AsohNpcs.zanik_follower, ANOTHER_SLICE_OF_HAM, wants = { state in SCRIBE until COMPLETE }) {
                talkZanikFollower(it)
            }
            register(npcTypes, AsohNpcs.scribe, ANOTHER_SLICE_OF_HAM, wants = { state in SCRIBE until COMPLETE && zanikWith() }) {
                talkScribe(it)
            }
            register(npcTypes, OldakNpcs.oldak, ANOTHER_SLICE_OF_HAM, wants = { state in SCRIBE..HAM_FIGHT && zanikWith() }) {
                talkOldak(it)
            }
            for (builder in AsohNpcs.builders) {
                default(npcTypes, builder) { runQuestSection(it, dialogue, "The builders", speakers = speakers) }
            }
        }
        onOpNpcU(AsohNpcs.tegdak) { useOnTegdak(it.npc, it.objType.id) }

        onLocOpLabel(locTypes, AsohLocs.station_entrance, "Enter") { enterRailway() }
        onLocOpLabel(locTypes, AsohLocs.railway_exit, "Enter") { leaveRailway(it.coords) }
        onLocOpLabel(locTypes, AsohLocs.dwarf_station_entrance, "Enter") { enterKeldagrimStation() }
        onLocOpLabel(locTypes, AsohLocs.dwarf_platform_exit, "Enter") { telejumpNear(KELDAGRIM_ARRIVAL) }
        onPlayerTimer(AsohTimers.train) { trainArrives() }

        // Chapter 5: Sigmund, Zanik on the tracks, the finale; Tegdak after the quest.
        for (form in AsohNpcs.sigmund_praying) onModifyNpcHit(form) { sigmundPrays(npc, hit) }
        onEvent<AncientMaceSpecialEvent> { maceSpecial(this) }
        onPlayerQueue(AsohQueues.sigmund_dead) { player.mes("DIAG queue sigmund_dead ran: state=$state hp=${player.hitpoints}"); sigmundDefeated() }
        onEvent<org.rsmod.api.death.NpcKilledEvent> {
            if (npc.type.id == AsohNpcs.sigmund_showdown.id || npc.visType.id in AsohNpcs.sigmund_praying.map { it.id } + AsohNpcs.sigmund_noprayer.id) {
                hero.mes("DIAG NpcKilledEvent sigmund uid=${npc.uid} vis=${npc.visType.internalName} hero=${hero.ownerKey} active=${spawns.active(hero, SIGMUND_KEY)?.uid} heroHp=${hero.hitpoints}")
            }
        }
        onLocOpLabel(locTypes, AsohLocs.zanik_tied_up, "Untie") { untieZanik() }
        with(QuestTalk) {
            default(npcTypes, AsohNpcs.tegdak_after, ANOTHER_SLICE_OF_HAM, wants = { state == COMPLETE }) { talkTegdakAfter(it) }
        }

        // Chapter 3: the generals, the ambush in the Goblin Village and the mace.
        with(QuestTalk) {
            for (general in listOf(AsohNpcs.wartface, AsohNpcs.bentnoze)) {
                register(npcTypes, general, ANOTHER_SLICE_OF_HAM, wants = { wantsGenerals() }) { talkGenerals(it) }
            }
            for ((goblin, green) in AsohNpcs.village_goblins) {
                register(npcTypes, goblin, ANOTHER_SLICE_OF_HAM, wants = { state == GENERALS && zanikWith() }) {
                    talkVillageGoblin(it, green)
                }
            }
        }
        onLocOpLabel(locTypes, AsohLocs.tower_ladder_bottom, "Climb-up") { telejumpNear(TOWER_TOP) }
        onLocOpLabel(locTypes, AsohLocs.tower_ladder_top, "Climb-down") { telejumpNear(TOWER_FOOT) }
        for (crates in AsohLocs.tower_crates) onLocOpLabel(locTypes, crates, "Hide-behind") { hideFromSnipers() }
        onPlayerQueue(AsohQueues.snipers_dead) { snipersDead() }
        onPlayerTimer(AsohTimers.ambush) { ambushTick() }
        onPlayerLogin {
            val state = player.questState(ANOTHER_SLICE_OF_HAM)
            if (state == HAM_FIGHT && inAmbush(player.coords)) startAmbush(player)
            if (state == BASE && inBase(player.coords)) enterBase(player)
            if (state == BASE && inRailwayRoom(player.coords)) spawnSigmund(player)
        }

        // Chapter 4: the sergeants, the swamp ladder and the sneak through the H.A.M. base.
        with(QuestTalk) {
            // The swamp and cave sergeants are multinpcs of the base ones: one handler, by where you are.
            for (sergeant in AsohNpcs.swamp_sergeants + AsohNpcs.cave_sergeants + AsohNpcs.base_sergeants) {
                register(npcTypes, sergeant, ANOTHER_SLICE_OF_HAM, wants = { state in SERGEANTS..BASE }) { talkSergeant(it) }
            }
        }
        onLocOpLabel(locTypes, AsohLocs.swamp_ladder, "Climb-down") { climbIntoBase() }
        onLocOpLabel(locTypes, AsohLocs.base_exit_ladder, "Climb-up") { leaveBase(SWAMP_LADDER_FOOT) }
        onLocOpLabel(locTypes, AsohLocs.stealth_crate, "Hide-behind") { hideBehindCrate() }
        onLocOpLabel(locTypes, AsohLocs.base_laddertop, "Climb-down") { climbToRailway() }
        onLocOpLabel(locTypes, AsohLocs.railway_ladder, "Climb-up") { telejumpNear(BASE_LADDER_FOOT) }
        onPlayerTimer(AsohTimers.base) { baseTick() }
        // Timer handlers can't hold a dialogue open: the tick queues these, the queue plays them.
        onPlayerQueue(AsohQueues.caught) { caught("If the guards spot the player") }
        onPlayerQueue(AsohQueues.caught_end) { caught("If the guard at the end spots the player") }
        onPlayerQueue(AsohQueues.centre_arrow) {
            arrowQueued.remove(player.ownerKey)
            telejumpNear(AMBUSH_ARRIVAL)
            runQuestSection(null, dialogue, "Walking into the centre of the village")
        }

        for (artefact in ARTEFACTS) {
            onOpLocU(artefact.hotspot, AsohObjs.trowel) { dig(artefact) }
            onOpLocU(AsohLocs.specimen_table, artefact.dirty) { clean(artefact) }
            // The artefacts' iop list is empty in the cache (Drop is the client's default op 5).
            onOpHeld5(artefact.dirty) { drop(artefact, artefact.dirty) }
            onOpHeld5(artefact.clean) { drop(artefact, artefact.clean) }
        }
    }

    /* Starting off: Ur-tag and Ambassador Alvijar, arguing in Ur-tag's house. */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        statBase(stats.attack) >= REQUIRED_ATTACK &&
            statBase(stats.prayer) >= REQUIRED_PRAYER &&
            player.isQuestComplete(DTTD) &&
            player.isQuestComplete(GIANT_DWARF) &&
            player.isQuestComplete(DIG_SITE)

    private fun ProtectedAccess.startHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf("If the player doesn't have the requirements to start the quest:" to { !meetsRequirements() }),
            options = mapOf("Yes." to { start() }),
        )

    private fun ProtectedAccess.start() {
        if (state != 0 || !meetsRequirements()) return
        setState(TEGDAK)
        VarPlayerIntMapSetter.set(player, AsohVarbits.zanik_at_dig, 1)
    }

    private suspend fun ProtectedAccess.talkUrtag(npc: Npc) {
        if (state == 0) {
            runQuestSection(npc, dialogue, "Talking to Ur-tag", startHooks(), speakers)
        } else if (state < SCRIBE) {
            runQuestSection(npc, dialogue, "Talking to Ur-tag after starting the quest", speakers = speakers)
        } else {
            runQuestSection(npc, dialogue, "Talking to Ur-tag (2)", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.talkAlvijar(npc: Npc) {
        when {
            // His opening has no requirements check (Wiki: the same argument as Ur-tag's): without
            // them it's Ur-tag's version, which turns you away.
            state == 0 && !meetsRequirements() ->
                runQuestSection(npc, dialogue, "Talking to Ur-tag", startHooks(), speakers)
            state == 0 -> runQuestSection(npc, dialogue, "Talking to Ambassador Alvijar", startHooks(), speakers)
            state < SCRIBE ->
                runQuestSection(npc, dialogue, "Talking to Ambassador Alvijar after starting the quest", speakers = speakers)
            state <= HAM_FIGHT -> runQuestSection(npc, dialogue, "Talking to Ambassador Alvijar (2)", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Ambassador Alvijar (3)", speakers = speakers)
        }
    }

    /* The railway doorway (Dorgesh-Kaan's middle level, south-west) and back. */

    private suspend fun ProtectedAccess.enterRailway() {
        when (state) {
            in TEGDAK..HAM_FIGHT -> telejumpNear(RAILWAY_ARRIVAL)
            COMPLETE -> boardAt(DK_PLATFORM)
            else -> runQuestSection(null, dialogue, "Attempting to enter the rail station via Dorgesh-Kaan")
        }
    }

    private fun ProtectedAccess.leaveRailway(coords: CoordGrid) {
        when {
            coords.x == RAILWAY_EXIT_X && coords.z == RAILWAY_EXIT_Z -> telejumpNear(CITY_ARRIVAL)
            coords.x == DK_PLATFORM_EXIT.x && coords.z == DK_PLATFORM_EXIT.z -> telejumpNear(CITY_ARRIVAL)
        }
    }

    /*
     * The Dorgesh-Kaan - Keldagrim train (Wiki: "Completion of Another Slice of H.A.M. is required
     * to use the train"; no npc to talk to: wait on the platform, 50 ticks in all, and you arrive
     * at the other station). The ride's short cutscene is not played (authored).
     */

    private suspend fun ProtectedAccess.enterKeldagrimStation() {
        if (state != COMPLETE) {
            mes("Completion of Another Slice of H.A.M. is required to use the train.")
            return
        }
        boardAt(KELD_PLATFORM)
    }

    private fun ProtectedAccess.boardAt(platform: CoordGrid) {
        telejumpNear(platform)
        timer(AsohTimers.train, TRAIN_TICKS)
    }

    private fun ProtectedAccess.trainArrives() {
        val c = player.coords
        when {
            onPlatform(c, DK_PLATFORM) -> {
                telejumpNear(KELD_PLATFORM)
                diaries.complete(player, DiaryTask.LumbKeldagrimTrain)
                timer(AsohTimers.train, TRAIN_TICKS)
            }
            onPlatform(c, KELD_PLATFORM) -> {
                telejumpNear(DK_PLATFORM)
                timer(AsohTimers.train, TRAIN_TICKS)
            }
        }
    }

    /** Authored: the waiting area around each arrival tile. */
    private fun onPlatform(c: CoordGrid, platform: CoordGrid): Boolean =
        c.level == platform.level && c.chebyshevDistance(platform) <= PLATFORM_RADIUS

    /* The dig: Tegdak, the artefacts and the specimen table. */

    private fun ProtectedAccess.stage(artefact: Artefact): Int = player.vars[artefact.varbit]

    private fun ProtectedAccess.setStage(artefact: Artefact, value: Int) =
        VarPlayerIntMapSetter.set(player, artefact.varbit, value)

    private fun ProtectedAccess.carriesForm(artefact: Artefact): Boolean =
        carries(artefact.dirty) || carries(artefact.clean)

    private suspend fun ProtectedAccess.dig(artefact: Artefact) {
        // A dug artefact that left the inventory (banked) can be dug up again: the hole is its place.
        val buried = stage(artefact) == BURIED || (stage(artefact) == DUG && !carriesForm(artefact))
        if (state != ARTEFACTS_STAGE || !buried) {
            mes("Nothing interesting happens.")
            return
        }
        if (inv.freeSpace() == 0) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, artefact.dirty)
        setStage(artefact, DUG)
        runQuestSection(null, dialogue, "Digging up an artefact")
    }

    private suspend fun ProtectedAccess.clean(artefact: Artefact) {
        if (!carries(AsohObjs.specimen_brush)) {
            runQuestSection(null, dialogue, "Attempting to clean an artefact without a brush")
            return
        }
        invDel(inv, artefact.dirty, 1)
        invAdd(inv, artefact.clean)
        runQuestSection(null, dialogue, "Cleaning an artefact on the specimen table")
    }

    private suspend fun ProtectedAccess.drop(artefact: Artefact, obj: ObjType) {
        invDel(inv, obj, 1)
        if (stage(artefact) == DUG) setStage(artefact, BURIED)
        runQuestSection(null, dialogue, "Dropping an artefact")
    }

    private suspend fun ProtectedAccess.talkTegdak(npc: Npc) {
        when {
            // The city's Tegdak (slice_goblin_archaeologist_post_quest shows this one at stage 11).
            state == COMPLETE -> talkTegdakAfter(npc)
            state == TEGDAK -> {
                runQuestSection(npc, dialogue, "Talking to Tegdak", speakers = speakers)
                if (state == TEGDAK) {
                    invAddOrDrop(objRepo, AsohObjs.trowel)
                    invAddOrDrop(objRepo, AsohObjs.specimen_brush)
                    setState(ARTEFACTS_STAGE)
                }
            }
            state == ARTEFACTS_STAGE && ARTEFACTS.any { carries(it.clean) } -> handIn(npc)
            state == ARTEFACTS_STAGE && ARTEFACTS.any { carries(it.dirty) } -> uncleanArtefact(npc)
            state == ARTEFACTS_STAGE -> noArtefacts(npc, delivered = ARTEFACTS.any { stage(it) == HANDED_IN })
            state == SCRIBE ->
                runQuestSection(npc, dialogue, "Talking to Tegdak after handing in all six artefacts", speakers = speakers)
            else -> runQuestSection(npc, dialogue, "Talking to Tegdak (2)", speakers = speakers)
        }
    }

    private suspend fun ProtectedAccess.useOnTegdak(npc: Npc, obj: Int) {
        when {
            state == ARTEFACTS_STAGE && ARTEFACTS.any { it.clean.id == obj } -> handIn(npc)
            state == ARTEFACTS_STAGE && ARTEFACTS.any { it.dirty.id == obj } -> uncleanArtefact(npc)
            else -> runQuestSection(npc, dialogue, "Using an item that isn't an artefact on Tegdak", speakers = speakers)
        }
    }

    /** "If there is (no) inventory space:" under a lost trowel / brush: the new one follows the line. */
    private fun ProtectedAccess.replacementHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player doesn't have a trowel:" to { !carries(AsohObjs.trowel) },
                    "If the player doesn't have a specimen brush:" to { !carries(AsohObjs.specimen_brush) },
                    "If the player does not have a specimen brush:" to { !carries(AsohObjs.specimen_brush) },
                    "If there is no inventory space:" to { inv.freeSpace() == 0 },
                    "If the player does not have inventory space:" to { inv.freeSpace() == 0 },
                    "If there is inventory space:" to { inv.freeSpace() > 0 },
                    "If the player has inventory space:" to { inv.freeSpace() > 0 },
                ),
        )

    private fun ProtectedAccess.replace(obj: ObjType) {
        if (!carries(obj) && inv.freeSpace() > 0) invAdd(inv, obj)
    }

    private suspend fun ProtectedAccess.uncleanArtefact(npc: Npc) {
        val hooks = replacementHooks()
        runQuestSection(npc, dialogue, "Talking to Tegdak with an unclean artefact", hooks, speakers)
        replace(AsohObjs.specimen_brush)
    }

    /**
     * No artefact on you: his question, then the lost trowel and the lost brush each on their own
     * (the transcript lists them as two separate checks; the "delivering at least one" version
     * points back to the same ones with `above`).
     */
    private suspend fun ProtectedAccess.noArtefacts(npc: Npc, delivered: Boolean) {
        val opening =
            dialogue.section(if (delivered) DELIVERED_SOME else DELIVERED_NONE).takeWhile { it is Node.Line }
        val checks = dialogue.section(DELIVERED_NONE).filterIsInstance<Node.Cond>()
        val trowel = checks.first { it.text == "If the player doesn't have a trowel:" }
        val brush = checks.first { it.text == "If the player doesn't have a specimen brush:" }
        startDialogue(npc) {
            QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, opening)
            QuestDialogueRunner(replacementHooks(), speakers).run(this, listOf(trowel))
            replace(AsohObjs.trowel)
            QuestDialogueRunner(replacementHooks(), speakers).run(this, listOf(brush))
            replace(AsohObjs.specimen_brush)
        }
    }

    /**
     * Handing in every cleaned artefact you carry in one conversation: per artefact its own lines,
     * then (Wiki, written out under the armour shard and pointed to with `above` by the rest) the
     * sixth artefact's ending, "I have another one." for the next, or the end.
     */
    private suspend fun ProtectedAccess.handIn(npc: Npc) {
        val nodes = dialogue.section(HAND_IN)
        val opening = nodes.takeWhile { it !is Node.Cond }
        val perArtefact = nodes.filterIsInstance<Node.Cond>()
        val shard = perArtefact.first()
        fun after(text: String) = shard.children.filterIsInstance<Node.Cond>().first { it.text == text }.children
        val sixth = after(SIXTH)
        val another = after(ANOTHER).filterNot { it is Node.Action && it.tag == "above" }
        startDialogue(npc) {
            val runner = QuestDialogueRunner(SimpleQuestHooks(), speakers)
            runner.run(this, opening)
            while (true) {
                val artefact = ARTEFACTS.firstOrNull { carries(it.clean) } ?: break
                invDel(inv, artefact.clean, 1)
                setStage(artefact, HANDED_IN)
                val lines = perArtefact.first { it.text == artefact.condition }.children.filterNot { it is Node.Cond }
                runner.run(this, lines)
                when {
                    ARTEFACTS.all { stage(it) == HANDED_IN } -> {
                        setState(SCRIBE)
                        val follows = SimpleQuestHooks(actions = mapOf(FOLLOWS to { startZanik() }))
                        QuestDialogueRunner(follows, speakers).run(this, sixth)
                        break
                    }
                    ARTEFACTS.any { carries(it.clean) } -> runner.run(this, another)
                    else -> break
                }
            }
        }
    }

    /* The goblin scribe: Zanik follows you (slice_zanik_at_dig 0) or waits at the dig (1). */

    private fun wantsZanik(player: Player): Boolean =
        player.questState(ANOTHER_SLICE_OF_HAM) in SCRIBE..HAM_FIGHT && player.vars[AsohVarbits.zanik_at_dig] == 0

    private fun ProtectedAccess.zanikWith(): Boolean = followers.has(player, ZANIK_KEY)

    /** Wiki: she follows "if you don't have a follower already"; otherwise she stays at the dig. */
    private fun ProtectedAccess.startZanik() {
        if (followers.has(player) && !zanikWith()) return
        followers.start(player, ZANIK_KEY, AsohNpcs.zanik_follower)
        VarPlayerIntMapSetter.set(player, AsohVarbits.zanik_at_dig, 0)
    }

    private fun ProtectedAccess.zanikToDig() {
        followers.stop(player, ZANIK_KEY)
        VarPlayerIntMapSetter.set(player, AsohVarbits.zanik_at_dig, 1)
    }

    private fun ProtectedAccess.zanikHooks(): SimpleQuestHooks =
        SimpleQuestHooks(actions = mapOf(FOLLOWS to { startZanik() }, RETURNS to { zanikToDig() }))

    private suspend fun ProtectedAccess.talkZanikAtDig(npc: Npc) {
        val section =
            when {
                state < SCRIBE -> "Talking to Zanik"
                state == SCRIBE -> "Picking up Zanik from the railway"
                state == OLDAK -> "Picking up Zanik from the railway (2)"
                else -> "Getting Zanik from the railway"
            }
        runQuestSection(npc, dialogue, section, zanikHooks(), speakers)
    }

    private suspend fun ProtectedAccess.talkZanikFollower(npc: Npc) {
        val section =
            when {
                state == SCRIBE -> "Talking to Zanik (2)"
                state == OLDAK -> "Talking to Zanik (3)"
                inGoblinVillage(player.coords) -> "Talking with Zanik in Goblin Village"
                else -> "Talking to Zanik in Dorgesh-Kaa"
            }
        runQuestSection(npc, dialogue, section, zanikHooks(), withZanik())
    }

    private suspend fun ProtectedAccess.talkScribe(npc: Npc) {
        if (state == SCRIBE) {
            runQuestSection(npc, dialogue, "Talking to the goblin scribe with Zanik", speakers = withZanik())
            if (state == SCRIBE) setState(OLDAK)
        } else {
            runQuestSection(npc, dialogue, "Talking to the goblin scribe again", speakers = withZanik())
        }
    }

    /** Zanik's lines while she follows come from her follower (its chathead). */
    private fun withZanik(): Map<String, NpcType> =
        speakers + ("Zanik" to AsohNpcs.zanik_follower)

    /* Oldak's Moving-Over-Distance Sphere to the Goblin Village (his own talk and shop: [Oldak]). */

    private suspend fun ProtectedAccess.talkOldak(npc: Npc) {
        when (state) {
            SCRIBE -> runQuestSection(npc, dialogue, "Talking to Oldak with Zanik", speakers = withZanik())
            OLDAK -> {
                val hooks = SimpleQuestHooks(actions = mapOf(TELEPORTS to { toGoblinVillage() }))
                runQuestSection(npc, dialogue, "Talking to Oldak", hooks, withZanik())
            }
            else -> {
                runQuestSection(npc, dialogue, "Returning to Oldak again", speakers = withZanik())
                toGoblinVillage()
            }
        }
    }

    private fun ProtectedAccess.toGoblinVillage() {
        telejumpNear(GOBLIN_VILLAGE_ARRIVAL)
        if (state == OLDAK) setState(GENERALS)
    }

    private fun inGoblinVillage(coords: CoordGrid): Boolean =
        coords.level == 0 && coords.x in GOBLIN_VILLAGE_X && coords.z in GOBLIN_VILLAGE_Z

    /* The goblin generals and the H.A.M. ambush (the village's copy at 2434-2459,5409-5438). */

    private fun ProtectedAccess.wantsGenerals(): Boolean =
        (state == GENERALS && zanikWith()) || state == HAM_FIGHT || state in GENERALS_AGAIN until COMPLETE

    private suspend fun ProtectedAccess.talkGenerals(npc: Npc) {
        when {
            state <= HAM_FIGHT -> {
                // Zanik's speech, the attack from the tower (again if you left the ambush).
                runQuestSection(npc, dialogue, "The goblin generals", speakers = withZanik())
                if (state == GENERALS) setState(HAM_FIGHT)
                telejumpNear(AMBUSH_ARRIVAL)
                startAmbush(player)
            }
            else -> rescueTalk(npc)
        }
    }

    /** "Who is in charge here?": the general of the goblin's own colour, the other one's goblin disagrees. */
    private suspend fun ProtectedAccess.talkVillageGoblin(npc: Npc, green: Boolean) {
        val opposing = if (green) AsohNpcs.red_goblin else AsohNpcs.green_goblin
        val hooks = SimpleQuestHooks(rewrites = { text -> pickColour(text, green) })
        val voices = withZanik() + ("Goblin (opposing armour colour)" to opposing)
        runQuestSection(npc, dialogue, "Talking to goblins around the village", hooks, voices)
    }

    /** "[Wartface/Bentnoze]" etc.: the first name for a green goblin (Wartface's), the second for red. */
    private fun pickColour(text: String, green: Boolean): String =
        COLOUR_PAIR.replace(text) { m -> if (green) m.groupValues[1] else m.groupValues[2] }

    private fun inAmbush(coords: CoordGrid): Boolean =
        coords.x in AMBUSH_X && coords.z in AMBUSH_Z && coords.level in 0..2

    /** The H.A.M. archer and mage on the tower (personal spawns, aggressive); a relog brings back the living. */
    private fun startAmbush(player: Player) {
        val killed = snipersKilled.getOrPut(player.ownerKey) { ConcurrentHashMap.newKeySet() }
        for ((key, type, at) in listOf(Triple(ARCHER_KEY, AsohNpcs.ham_archer, ARCHER_AT), Triple(MAGE_KEY, AsohNpcs.ham_mage, MAGE_AT))) {
            if (key in killed) continue
            spawns.spawn(player, key, type, at, AMBUSH_LIFETIME, attack = true, onKilled = { owner -> sniperKilled(owner, key) })
        }
        player.timer(AsohTimers.ambush, 1)
    }

    private fun sniperKilled(player: Player, key: String) {
        val killed = snipersKilled.getOrPut(player.ownerKey) { ConcurrentHashMap.newKeySet() }
        killed += key
        if (ARCHER_KEY in killed && MAGE_KEY in killed) player.weakQueue(AsohQueues.snipers_dead, 1)
    }

    /** Wiki: walking into the village centre in their sights, an arrow forces you back (authored area). */
    private suspend fun ProtectedAccess.ambushTick() {
        if (state != HAM_FIGHT || !inAmbush(player.coords)) return
        timer(AsohTimers.ambush, 1)
        val c = player.coords
        if (player.vars[AsohVarbits.hiding] == 1) {
            // Wiki: come out from behind the crates (step away or attack) and they shoot again.
            if (c != hiddenAt[player.ownerKey] || player.interaction != null) unhide() else snipers().forEach { it.resetMode() }
        }
        if (c.level == 0 && c.x in CENTRE_X && c.z in CENTRE_Z && arrowQueued.add(player.ownerKey)) {
            player.strongQueue(AsohQueues.centre_arrow, 1)
        }
    }

    // transient: the tile you hid on; a relog respawns the snipers, who attack again (hide again).
    private val hiddenAt = ConcurrentHashMap<Long, CoordGrid>()

    // transient: an arrow already queued for this player (cleared when it plays).
    private val arrowQueued: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    private fun ProtectedAccess.snipers(): List<Npc> =
        listOfNotNull(spawns.active(player, ARCHER_KEY), spawns.active(player, MAGE_KEY))

    /** Wiki: "take cover behind the box so you won't take damage"; hide again whenever it gets too hot. */
    private fun ProtectedAccess.hideFromSnipers() {
        if (state != HAM_FIGHT) return
        hiddenAt[player.ownerKey] = player.coords
        VarPlayerIntMapSetter.set(player, AsohVarbits.hiding, 1)
        snipers().forEach { it.resetMode() }
    }

    private fun ProtectedAccess.unhide() {
        hiddenAt.remove(player.ownerKey)
        VarPlayerIntMapSetter.set(player, AsohVarbits.hiding, 0)
        snipers().forEach { it.opPlayer2(player, aiInteractions) }
    }

    /** Both snipers down: Sigmund takes Zanik, the generals give you the mace and the sergeants. */
    private suspend fun ProtectedAccess.snipersDead() {
        if (state != HAM_FIGHT) return
        snipersKilled.remove(player.ownerKey)
        hiddenAt.remove(player.ownerKey)
        VarPlayerIntMapSetter.set(player, AsohVarbits.hiding, 0)
        followers.stop(player, ZANIK_KEY)
        setState(GENERALS_AGAIN)
        giveMace()
        // Back with the generals (the ambush copy ends), then Sigmund's escape as they tell it.
        telejumpNear(GOBLIN_VILLAGE_ARRIVAL)
        runQuestSection(null, dialogue, "Upon defeating the two H.A.M. members", speakers = withZanik())
    }

    private fun ProtectedAccess.giveMace() {
        invAddOrDrop(objRepo, AsohObjs.ancient_mace)
        VarPlayerIntMapSetter.set(player, AsohVarbits.received_mace, 1)
    }

    private fun ProtectedAccess.hasMace(): Boolean =
        carries(AsohObjs.ancient_mace) ||
            AsohObjs.ancient_mace in player.worn ||
            player.invMap[invs.bank]?.let { AsohObjs.ancient_mace in it } == true

    /** "How can I rescue Zanik?" (the generals' menu's other topics are their own quests'). */
    private suspend fun ProtectedAccess.rescueTalk(npc: Npc) {
        var buying = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player lost the ancient mace:" to { !hasMace() },
                        "If the player doesn't have 1,000 coins:" to { invTotal(inv, AsohObjs.coins) < MACE_PRICE },
                        "If the player has 1,000 coins:" to { (invTotal(inv, AsohObjs.coins) >= MACE_PRICE).also { buying = it } },
                    )
            )
        runQuestBranch(npc, dialogue, "Talking to the generals", "How can I rescue Zanik?", hooks, speakers)
        if (buying && !hasMace() && invTotal(inv, AsohObjs.coins) >= MACE_PRICE) {
            invDel(inv, AsohObjs.coins, MACE_PRICE)
            giveMace()
        }
        if (state == GENERALS_AGAIN) setState(SERGEANTS)
    }

    /*
     * The H.A.M. base (Quest Helper's base 2393-2414,5525-5560): a scripted set path, not patrol AI
     * (simplified per Ryan 12-09: stealth rooms are scripted set-path triggers). Hide behind the marked crate (2408,5538) and the guards go
     * by; step out in front of the end guard (2412,5537) and a following sergeant takes him on; then
     * the ladder down (2413,5526). Out past the crates before hiding, or to the end guard with no
     * sergeant, and you are caught. Patrolling guards: not built (ENABLE_PATROL stays off).
     */

    private suspend fun ProtectedAccess.talkSergeant(npc: Npc) {
        val c = player.coords
        when {
            inBase(c) -> talkBaseSergeant(npc)
            c.z >= UNDERGROUND_Z ->
                runQuestSection(npc, dialogue, "Talking to the Sergeants in the Lumbridge Swamp Caves", speakers = sergeantVoice(npc))
            else -> talkSwampSergeant(npc)
        }
    }

    private suspend fun ProtectedAccess.talkSwampSergeant(npc: Npc) {
        if (state == SERGEANTS) {
            runQuestSection(npc, dialogue, "Talking to the Sergeants in the Lumbridge Swamp", speakers = speakers)
            setState(BASE)
        } else {
            runQuestSection(npc, dialogue, "Talking to the Sergeants on the surface again", speakers = sergeantVoice(npc))
        }
    }

    /** "Sergeant Mossfists/Slimetoes": whichever one you talk to. */
    private fun sergeantVoice(npc: Npc): Map<String, NpcType> =
        speakers + ("Sergeant Mossfists/Slimetoes" to npc.type)

    private fun inBase(coords: CoordGrid): Boolean =
        coords.level == 0 && coords.x in BASE_X && coords.z in BASE_Z

    private suspend fun ProtectedAccess.climbIntoBase() {
        if (state < BASE) {
            // Authored (not Wiki): the ladder leads into the H.A.M. base before the sergeants come.
            mes("You should talk to the goblin sergeants first.")
            return
        }
        telejumpNear(BASE_ARRIVAL)
        if (state == BASE) {
            enterBase(player)
            runQuestSection(null, dialogue, "The under-underground", speakers = speakers)
        }
    }

    /** The sergeants beside you and the guard at the end of the corridor; the sneak starts over. */
    private fun enterBase(player: Player) {
        sneak[player.ownerKey] = Sneak()
        spawns.spawn(player, MOSSFISTS_KEY, AsohNpcs.mossfists, MOSSFISTS_AT, BASE_LIFETIME)
        spawns.spawn(player, SLIMETOES_KEY, AsohNpcs.slimetoes, SLIMETOES_AT, BASE_LIFETIME)
        spawns.spawn(player, END_GUARD_KEY, AsohNpcs.ham_guard, END_GUARD_AT, BASE_LIFETIME)
        player.timer(AsohTimers.base, 1)
    }

    private fun ProtectedAccess.leaveBase(to: CoordGrid) {
        clearBase(player)
        telejumpNear(to)
    }

    private fun clearBase(player: Player) {
        sneak.remove(player.ownerKey)
        for (key in listOf(MOSSFISTS_KEY, SLIMETOES_KEY, END_GUARD_KEY)) spawns.despawn(player, key)
    }

    private suspend fun ProtectedAccess.talkBaseSergeant(npc: Npc) {
        val sneak = sneak[player.ownerKey]
        val voice = sergeantVoice(npc)
        when {
            sneak == null -> runQuestSection(npc, dialogue, "With both sergeants", speakers = voice)
            sneak.engaged ->
                runQuestSection(npc, dialogue, "Talking to either of the sergeants while they are fighting the guards", speakers = voice)
            sneak.following == 1 -> {
                val hooks =
                    SimpleQuestHooks(
                        options = mapOf("Wait here" to { sneak.following = 0 }, "Follow me" to { sneak.following = 2 })
                    )
                runQuestSection(npc, dialogue, "With one sergeant", hooks, voice)
            }
            else -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                "Both of you follow me" to { sneak.following = 2 },
                                "One of you wait here" to { sneak.following = 1 },
                                "Both of you wait here" to { sneak.following = 0 },
                            )
                    )
                runQuestSection(npc, dialogue, "With both sergeants", hooks, voice)
            }
        }
    }

    private suspend fun ProtectedAccess.hideBehindCrate() {
        val sneak = sneak[player.ownerKey] ?: return
        if (state != BASE || sneak.passed) return
        VarPlayerIntMapSetter.set(player, AsohVarbits.hiding, 1)
        delay(HIDE_TICKS)
        VarPlayerIntMapSetter.set(player, AsohVarbits.hiding, 0)
        sneak.passed = true
        // Authored (not Wiki): the patrol going by while you hide.
        mes("The guards walk past the crates and around the corner.")
    }

    /** Each tick in the base: the open corridor past the crates and the end guard (authored areas). */
    private suspend fun ProtectedAccess.baseTick() {
        if (state != BASE || !inBase(player.coords)) return
        timer(AsohTimers.base, 1)
        val sneak = sneak[player.ownerKey] ?: return
        val c = player.coords
        if (sneak.engaged) return shout(sneak)
        if (c.x !in END_X || c.z !in END_Z) return
        when {
            sneak.caughtQueued -> return
            !sneak.passed -> {
                sneak.caughtQueued = true
                player.strongQueue(AsohQueues.caught, 1)
            }
            sneak.following == 0 -> {
                sneak.caughtQueued = true
                player.strongQueue(AsohQueues.caught_end, 1)
            }
            else -> engageEndGuard(sneak)
        }
    }

    private suspend fun ProtectedAccess.caught(section: String) {
        if (state != BASE || !inBase(player.coords)) return
        // Out first, then the box: the throw-out never waits on the player closing it.
        leaveBase(SWAMP_LADDER_FOOT)
        runQuestSection(null, dialogue, section, speakers = speakers)
    }

    /** A following sergeant runs at the end guard: their shouts, and the way to the ladder is open. */
    private fun ProtectedAccess.engageEndGuard(sneak: Sneak) {
        sneak.engaged = true
        val guard = spawns.active(player, END_GUARD_KEY)
        val sergeant = spawns.active(player, MOSSFISTS_KEY) ?: spawns.active(player, SLIMETOES_KEY)
        if (guard != null && sergeant != null) sergeant.telejump(collision, guard.coords.translate(1, 0, 0))
        shout(sneak)
    }

    /**
     * "The distraction": every guard line and sergeant line in turn, a pair every [SHOUT_TICKS]
     * (transcript order; the timing is authored).
     */
    private fun ProtectedAccess.shout(sneak: Sneak) {
        val tick = sneak.fightTicks++
        if (tick % SHOUT_TICKS != 0) return
        val turn = tick / SHOUT_TICKS
        spawns.active(player, END_GUARD_KEY)?.say(GUARD_SHOUTS[turn % GUARD_SHOUTS.size])
        val sergeant = spawns.active(player, MOSSFISTS_KEY) ?: spawns.active(player, SLIMETOES_KEY)
        sergeant?.say(SERGEANT_SHOUTS[turn % SERGEANT_SHOUTS.size])
    }

    private suspend fun ProtectedAccess.climbToRailway() {
        val sneak = sneak[player.ownerKey]
        when {
            state > BASE -> telejumpNear(RAILWAY_ROOM_ARRIVAL)
            state == BASE && inRailwayRoomReached() -> {
                telejumpNear(RAILWAY_ROOM_ARRIVAL)
                spawnSigmund(player)
            }
            state == BASE && sneak?.engaged == true -> {
                clearBase(player)
                telejumpNear(RAILWAY_ROOM_ARRIVAL)
                runQuestSection(null, dialogue, "Climbing down to the railway", speakers = withZanik())
                spawnSigmund(player)
            }
            state == BASE -> caught("If the guard at the end spots the player")
            else -> mes("Nothing interesting happens.")
        }
    }

    /*
     * Sigmund (Quest Helper's final room 2532-2553,5509-5520): he prays against the style that
     * hits him (slice_sigmund_melee/_ranged/_magic, his line each time) and takes nothing through
     * it; the ancient mace's special takes his prayers away for good (slice_sigmund_noprayer).
     */

    private fun inRailwayRoom(c: CoordGrid): Boolean = c.level == 0 && c.x in FINAL_X && c.z in FINAL_Z

    /** Once you have been down (the scene played), the ladder takes you straight back to him. */
    private fun ProtectedAccess.inRailwayRoomReached(): Boolean = player.ownerKey in sigmundMet

    // transient: who has seen the "Climbing down" scene this session; a relog in the room respawns Sigmund.
    private val sigmundMet: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile private var diagPlayer: Player? = null

    private fun spawnSigmund(player: Player) {
        sigmundMet += player.ownerKey
        diagPlayer = player
        player.mes("DIAG spawnSigmund (previous active=${spawns.active(player, SIGMUND_KEY)?.uid})")
        spawns.spawn(player, SIGMUND_KEY, AsohNpcs.sigmund_showdown, SIGMUND_AT, SIGMUND_LIFETIME, attack = true) { owner ->
            // A normal queue: a weak one is cleared by the fight's own clicks (ifClose), and the
            // killing blow lands mid-combat.
            owner.mes("DIAG onKilled sigmund: state hp=${owner.hitpoints} delayed=${owner.isDelayed}")
            owner.strongQueue(AsohQueues.sigmund_dead, 1)
        }
    }

    private fun sigmundPrays(npc: Npc, hit: HitBuilder) {
        diagPlayer?.mes("DIAG hit sigmund uid=${npc.uid} vis=${npc.visType.internalName} hp=${npc.hitpoints} type=${hit.type}")
        if (!hit.isFromPlayer) return
        val (form, line) =
            when (hit.type) {
                HitType.Melee -> AsohNpcs.sigmund_melee to "If Sigmund is attacked with melee"
                HitType.Ranged -> AsohNpcs.sigmund_ranged to "If Sigmund is attacked with Ranged"
                HitType.Magic -> AsohNpcs.sigmund_magic to "If Sigmund is attacked with Magic"
                HitType.Typeless -> return
            }
        if (npc.visType.id != form.id) {
            npc.transmog(npcTypes[form], Int.MAX_VALUE)
            dialogue.section(line).filterIsInstance<Node.Line>().firstOrNull()?.let { npc.say(it.text) }
        }
        hit.damage = 0
    }

    private fun maceSpecial(event: AncientMaceSpecialEvent) {
        val npc = event.target
        if (npc.type.id != AsohNpcs.sigmund_showdown.id) return
        if (npc.visType.id == AsohNpcs.sigmund_noprayer.id) return
        npc.transmog(npcTypes[AsohNpcs.sigmund_noprayer], Int.MAX_VALUE)
        dialogue.section("Attacking him with the ancient mace special").filterIsInstance<Node.Line>().firstOrNull()?.let {
            npc.say(it.text)
        }
    }

    /** "Defeating Sigmund": his last words and Zanik's cry, then the tracks (state 10). */
    private suspend fun ProtectedAccess.sigmundDefeated() {
        player.mes("DIAG sigmundDefeated state=$state")
        if (state != BASE) return
        setState(SIGMUND)
        startDialogue { QuestDialogueRunner(SimpleQuestHooks(), withZanik()).run(this, finale().first) }
    }

    /** The finale split at Zanik's "Untie me" (before) and the grand opening (after). */
    private fun finale(): Pair<List<Node>, List<Node>> {
        val nodes = dialogue.section("Defeating Sigmund")
        val split = nodes.indexOfFirst { it is Node.Box }
        return nodes.take(split) to nodes.drop(split)
    }

    private suspend fun ProtectedAccess.untieZanik() {
        when (state) {
            BASE -> {
                // "Got you!": Sigmund stops you (Wiki walkthrough: about 10 damage).
                player.queueHit(delay = 1, type = HitType.Typeless, damage = UNTIE_DAMAGE)
                runQuestSection(null, dialogue, "Attempting to untie Zanik during the fight", speakers = speakers)
            }
            SIGMUND -> {
                spawns.despawn(player, SIGMUND_KEY)
                sigmundMet.remove(player.ownerKey)
                telejumpNear(CITY_ARRIVAL)
                startDialogue { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, finale().second) }
                completeQuest(ANOTHER_SLICE_OF_HAM)
            }
            else -> mes("Nothing interesting happens.")
        }
    }

    /** Tegdak in the city after the quest: the finds, and the mace bought back for 1,000 coins. */
    private suspend fun ProtectedAccess.talkTegdakAfter(npc: Npc) {
        var buying = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // Land of the Goblins is not built: Zanik's branch.
                        "If the player has not completed Land of the Goblins:" to { true },
                        "If the player has completed Land of the Goblins:" to { false },
                        "If the player does not have enough coins:" to { invTotal(inv, AsohObjs.coins) < MACE_PRICE },
                        "If the player does not have any free inventory spaces:" to {
                            invTotal(inv, AsohObjs.coins) >= MACE_PRICE && inv.freeSpace() == 0
                        },
                        "If the player has enough coins and 1 free inventory space:" to {
                            (invTotal(inv, AsohObjs.coins) >= MACE_PRICE && inv.freeSpace() > 0).also { buying = it }
                        },
                    ),
                visibility = mapOf("I lost the ancient goblin mace" to { !hasMace() }),
            )
        runQuestSection(npc, tegdakDialogue, "Standard dialogue", hooks, speakers + ("Tegdak" to AsohNpcs.tegdak_after))
        if (buying && !hasMace() && invTotal(inv, AsohObjs.coins) >= MACE_PRICE && inv.freeSpace() > 0) {
            invDel(inv, AsohObjs.coins, MACE_PRICE)
            invAdd(inv, AsohObjs.ancient_mace)
        }
    }

    /**
     * The journal's quick-guide step (1-based) for each stage; the dig's by where you are and what
     * you carry: to the railway (2), Tegdak (4), digging (5), cleaning (6), handing in (7).
     */
    private fun journalStep(player: Player): Int? {
        val carrying = { obj: ObjType -> obj in player.inv }
        return when (player.questState(ANOTHER_SLICE_OF_HAM)) {
            TEGDAK -> if (inRailway(player.coords)) 4 else 2
            ARTEFACTS_STAGE ->
                when {
                    ARTEFACTS.any { carrying(it.clean) } -> 7
                    ARTEFACTS.any { carrying(it.dirty) } -> 6
                    else -> 5
                }
            SCRIBE -> if (player.vars[AsohVarbits.zanik_at_dig] == 0) 9 else 8
            OLDAK -> 10
            GENERALS -> 11
            HAM_FIGHT -> 12
            GENERALS_AGAIN -> 14
            SERGEANTS -> 16
            BASE -> 18
            SIGMUND -> 27
            else -> null
        }
    }

    private fun inRailway(coords: CoordGrid): Boolean =
        coords.level == 0 && coords.x in RAILWAY_X && coords.z in RAILWAY_Z

    public class Artefact(
        public val varbit: VarBitType,
        public val hotspot: LocType,
        public val dirty: ObjType,
        public val clean: ObjType,
        /** Its "If the artefact is ..." line in Tegdak's hand-in. */
        public val condition: String,
    )

    public companion object {
        public const val TEGDAK: Int = 1
        public const val ARTEFACTS_STAGE: Int = 2
        public const val SCRIBE: Int = 3
        public const val OLDAK: Int = 4
        public const val GENERALS: Int = 5
        public const val HAM_FIGHT: Int = 6
        public const val GENERALS_AGAIN: Int = 7
        public const val SERGEANTS: Int = 8
        public const val BASE: Int = 9
        public const val SIGMUND: Int = 10
        public const val COMPLETE: Int = 11

        public const val BURIED: Int = 0
        public const val DUG: Int = 1
        public const val HANDED_IN: Int = 2

        public const val REQUIRED_ATTACK: Int = 15
        public const val REQUIRED_PRAYER: Int = 25
        public const val REWARD_XP: Double = 3000.0

        public const val ZANIK_KEY: String = "asoh_zanik"
        private const val FOLLOWS = "Zanik starts following the player."
        private const val RETURNS = "Zanik returns to the railway"
        private const val TELEPORTS = "The player finally teleports to Goblin Village"
        /** Authored (not Wiki): outside the generals' hut (Quest Helper's Goblin Village step 2955,3501). */
        public val GOBLIN_VILLAGE_ARRIVAL: CoordGrid = CoordGrid(2955, 3501, 0)
        /** Authored: the surface Goblin Village, for Zanik's lines there. */
        private val GOBLIN_VILLAGE_X = 2940..2970
        private val GOBLIN_VILLAGE_Z = 3490..3520

        public const val MACE_PRICE: Int = 1000
        private const val SIGMUND_KEY = "asoh_sigmund"
        private const val SIGMUND_LIFETIME = 6000
        private const val UNTIE_DAMAGE = 10
        /** Quest Helper's final room and its Sigmund step tile (2543,5511). */
        private val FINAL_X = 2532..2553
        private val FINAL_Z = 5509..5520
        private val SIGMUND_AT = CoordGrid(2543, 5513, 0)
        /** The train: 50 ticks from boarding to the other station (Wiki). */
        private const val TRAIN_TICKS = 50
        private const val PLATFORM_RADIUS = 8
        /** The platforms (Wiki maps 2480,5535 and 2438,5535); their doorways out. */
        public val DK_PLATFORM: CoordGrid = CoordGrid(2484, 5535, 0)
        public val KELD_PLATFORM: CoordGrid = CoordGrid(2438, 5535, 0)
        private val DK_PLATFORM_EXIT = CoordGrid(2489, 5536, 0)
        /** Outside Keldagrim's station (slice_dwarf_station_entrance 2942,10179). */
        public val KELDAGRIM_ARRIVAL: CoordGrid = CoordGrid(2942, 10181, 0)
        /** The Lumbridge Swamp Caves lie at z 9536+ (the surface below 4000). */
        private const val UNDERGROUND_Z = 9000
        private const val SHOUT_TICKS = 3
        /** "Guards engaging in combat with the sergeants" and "Sergeants when in combat with the guards". */
        private val GUARD_SHOUTS = listOf("Goblin!", "Kill it!", "Goblins!", "Die goblin!")
        private val SERGEANT_SHOUTS = listOf("Quick! Me keep human busy!", "Ha ha ha!", "Take that!")
        private const val MOSSFISTS_KEY = "asoh_mossfists"
        private const val SLIMETOES_KEY = "asoh_slimetoes"
        private const val END_GUARD_KEY = "asoh_end_guard"
        private const val BASE_LIFETIME = 3000
        /** Authored: how long the patrol takes to go by the crates. */
        private const val HIDE_TICKS = 8
        /** Quest Helper's base zone. */
        private val BASE_X = 2393..2414
        private val BASE_Z = 5525..5560
        /** Below the slice_ladder (2397,5557) you climb down to; the sergeants beside you (authored). */
        public val BASE_ARRIVAL: CoordGrid = CoordGrid(2397, 5556, 0)
        private val MOSSFISTS_AT = CoordGrid(2398, 5555, 0)
        private val SLIMETOES_AT = CoordGrid(2396, 5555, 0)
        /** Authored: the end guard below Quest Helper's lure tile (2412,5537). */
        private val END_GUARD_AT = CoordGrid(2412, 5533, 0)
        /** Authored: the corridor east of the marked crate (2408,5538), in the end guard's sight. */
        private val END_X = 2410..2414
        private val END_Z = 5527..5540
        /** Beside the H.A.M. ladder in the Lumbridge Swamp Caves (slice_ladder_swamp 3171,9568). */
        public val SWAMP_LADDER_FOOT: CoordGrid = CoordGrid(3171, 9567, 0)
        /** Beside the base's ladder down (slice_laddertop 2413,5526). */
        public val BASE_LADDER_FOOT: CoordGrid = CoordGrid(2413, 5527, 0)
        /** Below the railway room's ladder (slice_ladder_train 2544,5509): Quest Helper's final room. */
        public val RAILWAY_ROOM_ARRIVAL: CoordGrid = CoordGrid(2544, 5510, 0)
        private const val ARCHER_KEY = "asoh_archer"
        private const val MAGE_KEY = "asoh_mage"
        private const val AMBUSH_LIFETIME = 1000
        private val COLOUR_PAIR = Regex("""\[(Wartface|Bentnoze)/(Wartface|Bentnoze)\]""")
        /** The Goblin Village's copy for the ambush (Quest Helper's goblinVillage area). */
        private val AMBUSH_X = 2434..2459
        private val AMBUSH_Z = 5409..5438
        /** Where the generals' scene leaves you: the village's north-west (Quest Helper's path start). */
        public val AMBUSH_ARRIVAL: CoordGrid = CoordGrid(2438, 5429, 0)
        /** Authored: the open centre in the snipers' sights (the safe path runs west, behind the houses). */
        private val CENTRE_X = 2444..2455
        private val CENTRE_Z = 5418..5432
        /** The tower ladder (slice_goblin_ladder_bottom / _top at 2442,5417). */
        public val TOWER_TOP: CoordGrid = CoordGrid(2443, 5417, 2)
        public val TOWER_FOOT: CoordGrid = CoordGrid(2441, 5417, 0)
        /** Quest Helper's sniper step 2447,5417 (2); the archer beside the mage (authored). */
        public val MAGE_AT: CoordGrid = CoordGrid(2447, 5417, 2)
        public val ARCHER_AT: CoordGrid = CoordGrid(2446, 5416, 2)

        private const val HAND_IN = "Talking to Tegdak with an artefact"
        private const val DELIVERED_NONE = "Talking to Tegdak without any artefacts and not delivering any before"
        private const val DELIVERED_SOME = "Talking to Tegdak without any artefacts and delivering at least one"
        private const val SIXTH = "If that was the sixth artefact handed in:"
        private const val ANOTHER = "If the player has another cleaned artefact:"

        /** The dig's doorway out (slice_underground_wall_exit_goblin; the other is the platform's). */
        private const val RAILWAY_EXIT_X = 2521
        private const val RAILWAY_EXIT_Z = 5607
        /** Quest Helper's railway area. */
        private val RAILWAY_X = 2505..2523
        private val RAILWAY_Z = 5527..5630
        /** Inside the railway, south of its doorway (QH's railway area). */
        public val RAILWAY_ARRIVAL: CoordGrid = CoordGrid(2521, 5606, 0)
        /** Dorgesh-Kaan's middle level, east of the railway doorway (2695,5277). */
        public val CITY_ARRIVAL: CoordGrid = CoordGrid(2696, 5277, 1)

        public val ARTEFACTS: List<Artefact> by lazy {
            listOf(
                Artefact(AsohVarbits.artifact_1, AsohLocs.hotspot_1, AsohObjs.dirty_1, AsohObjs.clean_1, "If the artefact is an armour shard:"),
                Artefact(AsohVarbits.artifact_2, AsohLocs.hotspot_2, AsohObjs.dirty_2, AsohObjs.clean_2, "If the artefact is a shield fragment:"),
                Artefact(AsohVarbits.artifact_3, AsohLocs.hotspot_3, AsohObjs.dirty_3, AsohObjs.clean_3, "If the artefact is a helmet fragment:"),
                Artefact(AsohVarbits.artifact_4, AsohLocs.hotspot_4, AsohObjs.dirty_4, AsohObjs.clean_4, "If the artefact is a sword fragment:"),
                Artefact(AsohVarbits.artifact_5, AsohLocs.hotspot_5, AsohObjs.dirty_5, AsohObjs.clean_5, "If the artefact is an axe head:"),
                Artefact(AsohVarbits.artifact_6, AsohLocs.hotspot_6, AsohObjs.dirty_6, AsohObjs.clean_6, "If the artefact is a mace:"),
            )
        }

        public val ANOTHER_SLICE_OF_HAM: QuestDef =
            QuestDef(
                name = "Another Slice of H.A.M.",
                varbit = { AsohVarbits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "3,000 Mining XP",
                        "3,000 Prayer XP",
                        "Ancient mace",
                        "The ability to buy Goblin Village teleport spheres",
                        "Free access to the Dorgesh-Kaan-Keldagrim train system",
                    ),
                scrollObj = { AsohObjs.clean_6 },
                listRow = "quest_anothersliceofham",
            )
    }
}

internal object AsohNpcs : NpcReferences() {
    val urtag = find("dorgesh_urtaq")
    /** slice_dwarf_alvijar's child for slice_quest 0-10 (Talk-to). */
    val alvijar = find("slice_dwarf_alvijar_there")
    /** At the dig (slice_goblin_archaeologist_post_quest is his post-quest form in the city). */
    val tegdak = find("slice_goblin_archaeologist")
    /** slice_zanik_archaeology's child while slice_zanik_at_dig is 1. */
    val zanik_dig = find("slice_zanik_multi_there")
    val zanik_follower = find("slice_zanik_follower")
    val wartface = find("general_wartface_green")
    val bentnoze = find("general_bentnoze_red")
    val grubfoot = find("slice_cutscene_grubfoot")
    val sigmund_village = find("slice_sigmund_village")
    val ham_archer = find("slice_ham_archer")
    val ham_mage = find("slice_ham_mage")
    val ham_guard = find("slice_ham_guard")
    val sigmund_showdown = find("slice_sigmund_showdown")
    val sigmund_melee = find("slice_sigmund_melee")
    val sigmund_ranged = find("slice_sigmund_ranged")
    val sigmund_magic = find("slice_sigmund_magic")
    val sigmund_noprayer = find("slice_sigmund_noprayer")
    /** The forms that pray (the hit modifier is keyed by the visible form). */
    val sigmund_praying = listOf(sigmund_showdown, sigmund_melee, sigmund_ranged, sigmund_magic)
    val tegdak_after = find("slice_goblin_archaeologist_post_quest")
    val mossfists = find("slice_sergeant_mossfists")
    val slimetoes = find("slice_sergeant_slimetoes")
    val base_sergeants = listOf(mossfists, slimetoes)
    val swamp_sergeants = listOf(find("slice_sergeant_mossfists_swamp"), find("slice_sergeant_slimetoes_swamp"))
    val cave_sergeants = listOf(find("slice_sergeant_mossfists_cave"), find("slice_sergeant_slimetoes_cave"))
    val red_goblin = find("goblin_red_soldier_2")
    val green_goblin = find("goblin_green_soldier_2")
    /**
     * The Goblin Village's soldiers, each with whether its armour is green (Wartface's): the world
     * spawns only red ones (goblin_red_soldier_2-8); green ones would pass true.
     */
    val village_goblins =
        listOf(
            find("goblin_red_soldier_2") to false,
            find("goblin_red_soldier_3") to false,
            find("goblin_red_soldier_4") to false,
            find("goblin_red_soldier_5") to false,
            find("goblin_red_soldier_6") to false,
            find("goblin_red_soldier_7") to false,
            find("goblin_red_soldier_8") to false,
        )
    val scribe = find("dorgesh_male_scribe")
    val builders =
        listOf(find("slice_dwarf_miner1"), find("slice_dwarf_miner2"), find("slice_dwarf_miner3"), find("slice_dwarf_miner4"))
}

internal object AsohLocs : LocReferences() {
    val station_entrance = find("slice_goblin_station_entrance")
    val railway_exit = find("slice_underground_wall_exit_goblin")
    val specimen_table = find("slice_table_01")
    val tower_ladder_bottom = find("slice_goblin_ladder_bottom")
    val tower_ladder_top = find("slice_goblin_ladder_top")
    /** The tower's cover (slice_large_crates 2444,5416 level 2; slice_hiding_crates its hiding form). */
    val tower_crates = listOf(find("slice_large_crates"), find("slice_hiding_crates"))
    val swamp_ladder = find("slice_ladder_laddertop_swamp")
    val base_exit_ladder = find("slice_ladder")
    val stealth_crate = find("slice_stealth_crate_stacked")
    val base_laddertop = find("slice_laddertop")
    val railway_ladder = find("slice_ladder_train")
    val zanik_tied_up = find("slice_zanik_tied_up")
    val dwarf_station_entrance = find("slice_dwarf_station_entrance")
    val dwarf_platform_exit = find("slice_underground_wall_exit_dwarf")
    val hotspot_1 = find("slice_artifact_hotspot_01")
    val hotspot_2 = find("slice_artifact_hotspot_02")
    val hotspot_3 = find("slice_artifact_hotspot_03")
    val hotspot_4 = find("slice_artifact_hotspot_04")
    val hotspot_5 = find("slice_artifact_hotspot_05")
    val hotspot_6 = find("slice_artifact_hotspot_06")
}

internal object AsohObjs : ObjReferences() {
    val trowel = find("trowel")
    val specimen_brush = find("specimen_brush")
    val ancient_mace = find("ancient_goblin_mace")
    val coins = find("coins")
    val dirty_1 = find("slice_artifact_1_dirty")
    val dirty_2 = find("slice_artifact_2_dirty")
    val dirty_3 = find("slice_artifact_3_dirty")
    val dirty_4 = find("slice_artifact_4_dirty")
    val dirty_5 = find("slice_artifact_5_dirty")
    val dirty_6 = find("slice_artifact_6_dirty")
    val clean_1 = find("slice_artifact_1_clean")
    val clean_2 = find("slice_artifact_2_clean")
    val clean_3 = find("slice_artifact_3_clean")
    val clean_4 = find("slice_artifact_4_clean")
    val clean_5 = find("slice_artifact_5_clean")
    val clean_6 = find("slice_artifact_6_clean")
}

internal object AsohVarbits : VarBitReferences() {
    val quest = find("slice_quest")
    val artifact_1 = find("slice_artifact_1")
    val artifact_2 = find("slice_artifact_2")
    val artifact_3 = find("slice_artifact_3")
    val artifact_4 = find("slice_artifact_4")
    val artifact_5 = find("slice_artifact_5")
    val artifact_6 = find("slice_artifact_6")
    val zanik_at_dig = find("slice_zanik_at_dig")
    val received_mace = find("slice_received_mace")
    val hiding = find("slice_hiding")
}

internal object AsohQueues : QueueReferences() {
    val snipers_dead = find("asoh_snipers_dead")
    val sigmund_dead = find("asoh_sigmund_dead")
    val caught = find("asoh_caught")
    val caught_end = find("asoh_caught_end")
    val centre_arrow = find("asoh_centre_arrow")
}

internal object AsohTimers : TimerReferences() {
    val ambush = find("asoh_ambush")
    val base = find("asoh_base")
    val train = find("asoh_train")
}
