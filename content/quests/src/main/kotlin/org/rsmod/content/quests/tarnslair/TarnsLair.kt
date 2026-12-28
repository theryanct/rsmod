package org.rsmod.content.quests.tarnslair

import jakarta.inject.Inject
import jakarta.inject.Provider
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseSlayerLvl
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.interfaces.bank.openBank
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.hauntedmine.HauntedMine.Companion.HAUNTED_MINE
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Lair of Tarn Razorlor (OSRS Wiki miniquest, "Tarn's Lair"). Progress is the cache varbit
 * `lotr_instance_entered` (the client's quest list reads it for dbrow
 * `miniquest_lairoftarnrazorlor`, end state 3; Quest Helper: killed Tarn = 2):
 * - 1 entered Tarn's room (Slayer 40; Tarn wakes the terror dogs and becomes a mutant);
 * - 2 killed Tarn (the mutant, then his ghost): 5,000 Slayer xp; the door north opens;
 * - 3 took Tarn's diary in the next room: miniquest complete. The diary on a salve amulet makes a
 *   salve amulet(e).
 *
 * The lair: the Haunted Mine's lair door (Enter shows once Haunted Mine is complete) leads in.
 * Every passageway ("Enter") pairs with another: the numbered ones `_Na`/`_Nb` with each other,
 * the rest by hand ([PAIRS]); the player arrives on the far side of its partner (its tile plus a
 * step the way it faces, 0 W, 1 N, 2 E, 3 S, as the cache's 19a/19b and 17a/17b show). Pillars and
 * floor edges ("Jump-to") move the player onto them. Traps, as the Wiki's table: floor spikes hit
 * 7-8 and wall spears 7-10 as you pass (Search disarms one for [DISARM_TICKS]); the log swinging
 * over pillars 04-07 hits 15-20 and knocks you to the floor below unless the flagstone near them
 * was pressed in the last [FLAGSTONE_TICKS]. Odovacar banks for 100 coins.
 *
 * Simplified (authored): the fight is not an instance (Tarn and two terror dogs are the player's
 * own temp spawns in his room); trapdoors and the receding walls aren't modelled; the slayer
 * ring's teleport to the lair isn't added here; the camera pans are not played.
 */
class TarnsLair
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val spawns: TempSpawns,
    private val diaries: AchievementDiaries,
    private val collision: CollisionFlagMap,
    private val eventBus: EventBus,
    private val random: GameRandom,
    private val fights: Provider<QuestBossFight>,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TarnsLair::class.java, "tarns_lair") }
    private val odovacarDialogue by lazy { QuestDialogue.load(TarnsLair::class.java, "odovacar") }
    private val speakers by lazy {
        mapOf("Tarn" to npcTypes[TarnNpcs.tarn], "Mutant tarn" to npcTypes[TarnNpcs.mutant])
    }

    private val locsAt: Map<CoordGrid, LairLoc> by lazy {
        LAIR_LOCS.associateBy { CoordGrid(it.x, it.z, it.level) }
    }

    /** Each passageway tile to its partner's tile. */
    private val partners: Map<CoordGrid, CoordGrid> by lazy { buildPartners() }

    /** Per player (uid): trap tile -> the map clock it re-arms at. */
    private val disarmed = HashMap<Int, HashMap<CoordGrid, Int>>() // transient: a disarmed trap re-arms anyway (OSRS)
    private val flagstone = HashMap<Int, Int>() // transient: the flagstone springs back within seconds
    /** Players inside the real ending's [completeQuest] (the kill already paid the xp). */
    private val finishing = HashSet<Int>() // transient: only set during one completeQuest call
    private val lastTile = HashMap<Int, CoordGrid>() // transient: the last tile checked for a trap

    override fun ScriptContext.startup() {
        // Both forms fight from specs mutant_tarn and tarn_ghost; each still goes when its FIGHT_TICKS are up.
        for (key in listOf("mutant_tarn", "tarn_ghost")) fights.get().start(this, key, leaves = true)
        // The Slayer xp comes when Tarn dies (Wiki); the real ending (picking up the diary) grants
        // nothing more. ::questcomplete, which skips the fight, grants the xp and the diary.
        QuestRewards.register(TARNS_LAIR) {
            if (player.uid.packed in finishing) return@register
            statAdvance(stats.slayer, SLAYER_XP)
        }
        QuestRewards.keepItems(TARNS_LAIR, QuestRewards.KeptItem(TarnObjs.diary))
        onLocOpLabel(locTypes, TarnLocs.entrance, "Enter") { enterLair() }
        val doors = LAIR_LOCS.filter { it.op == "Enter" }.map { it.name }.toSet()
        for (name in doors) onLocOpLabel(locTypes, TarnLairLocs.byName.getValue(name), "Enter") { passage(it) }
        val stairs = LAIR_LOCS.filter { it.op == "Climb" }.map { it.name }.toSet()
        for (name in stairs) onLocOpLabel(locTypes, TarnLairLocs.byName.getValue(name), "Climb") { passage(it) }
        val jumps = LAIR_LOCS.filter { it.op == "Jump-to" }.map { it.name }.toSet()
        for (name in jumps) onLocOpLabel(locTypes, TarnLairLocs.byName.getValue(name), "Jump-to") { jump(it) }
        val traps = LAIR_LOCS.filter { it.op == "Search" && "button" !in it.name }.map { it.name }.toSet()
        for (name in traps) onLocOpLabel(locTypes, TarnLairLocs.byName.getValue(name), "Search") { disarm(it) }
        for (button in listOf(TarnLairLocs.trap_button_lvl1, TarnLairLocs.trap_button_lvl2)) {
            onLocOpLabel(locTypes, button, "Search") { pressFlagstone(it) }
        }

        onNpcOpLabel(npcTypes, TarnNpcs.odovacar, "Talk-to") { talkOdovacar(it) }
        onNpcOpLabel(npcTypes, TarnNpcs.odovacar, "Bank") { payAndBank(collect = false) }
        onNpcOpLabel(npcTypes, TarnNpcs.odovacar, "Collect") { payAndBank(collect = true) }

        onOpObj3(TarnObjs.diary) { takeDiary(it.obj) }
        onOpHeldU(TarnObjs.diary, TarnObjs.salve) { upgradeSalve() }

        onEvent<NpcKilledEvent> {
            val id = npc.type.id
            if (id == TarnNpcs.dog_small.id || id == TarnNpcs.dog_large.id) {
                diaries.complete(hero, DiaryTask.MorytaniaTerrorDog)
            }
        }
        onPlayerSoftTimer(TarnTimers.traps) { player.trapTick() }
        onPlayerLogin { loginInLair(player) }
    }

    /* Getting in and out */

    private fun ProtectedAccess.enterLair() {
        telejump(collision.nearestWalkable(LAIR_ARRIVAL, 2))
        startTraps(player)
    }

    private suspend fun ProtectedAccess.passage(loc: BoundLocInfo) {
        startTraps(player)
        val here = CoordGrid(loc.coords.x, loc.coords.z, loc.coords.level)
        val info = locsAt[here] ?: return
        when (info.name) {
            "lotr_ruins_door_01",
            "lotr_ruins_door_boss_exit_2" -> {
                telejump(collision.nearestWalkable(MINE_EXIT, 2))
                stopTraps(player)
                return
            }
            "lotr_ruins_door_30" -> {
                if (player.baseSlayerLvl < SLAYER_LEVEL) {
                    startDialogue { mesbox(dialogue.firstLine(AURA_SECTION)) }
                    return
                }
                arrive(partners.getValue(here))
                enterTarnsRoom()
                return
            }
            "lotr_ruins_tran_door_closed" -> {
                if (state < KILLED) {
                    mes("The door won't open while Tarn still lives.") // Authored (not Wiki).
                    return
                }
                arrive(partners.getValue(here))
                placeDiary()
                return
            }
        }
        val to = partners[here] ?: return
        arrive(to)
    }

    /** Onto the far side of [partner]: its tile plus one step the way it faces. */
    private fun ProtectedAccess.arrive(partner: CoordGrid) {
        // PAIRS' hand rows (door 30, Tarn's north door) name a room tile, not a loc (CI 48135456339).
        val info = locsAt[partner] ?: return telejump(collision.nearestWalkable(partner, 3))
        val (dx, dz) = FACING[info.angle]
        telejump(collision.nearestWalkable(partner.translate(dx, dz), 3))
    }

    private fun ProtectedAccess.jump(loc: BoundLocInfo) {
        startTraps(player)
        val to = CoordGrid(loc.coords.x, loc.coords.z, loc.coords.level)
        val info = locsAt[to]
        telejump(to)
        if (info != null && info.name in LOG_PILLARS && !flagstoneDown(player)) {
            // The Wiki: 15-20 damage and knocked to the level below.
            mes("A swinging log knocks you off the pillar!") // Authored (not Wiki).
            player.queueHit(delay = 1, type = HitType.Typeless, damage = random.of(15, 20))
            telejump(collision.nearestWalkable(CoordGrid(to.x, to.z, 0), 4))
        }
    }

    private fun loginInLair(player: Player) {
        if (!inLair(player.coords)) return
        startTraps(player)
        // Tarn's room is his: a logout ends the fight, so come back in at his door.
        if (player.questState(TARNS_LAIR) < KILLED && inTarnsRoom(player.coords)) {
            player.coords = collision.nearestWalkable(OUTSIDE_TARN, 2)
        }
    }

    /* The fight */

    private suspend fun ProtectedAccess.enterTarnsRoom() {
        if (state >= KILLED) return
        if (spawns.active(player, MUTANT_KEY) != null || spawns.active(player, GHOST_KEY) != null) return
        if (state < ENTERED) player.setQuestState(TARNS_LAIR, ENTERED)
        // Back in after a logout with the mutant already slain: his ghost waits (a logout ends the
        // fight but doesn't bring the mutant back).
        if (player.vars[TarnVarps.mutant_slain] == 1) return mutantDown(player)
        // The fight starts when the player is in the room, whether or not the chat is read to the end.
        val owner = player
        commitOnClose({ startFight(owner) }) { runQuestSection(null, dialogue, "Upon entering Tarn's room", speakers = speakers) }
    }

    private fun startFight(owner: Player) {
        spawns.spawn(owner, MUTANT_KEY, npcTypes[TarnNpcs.mutant], TARN_AT, FIGHT_TICKS, attack = true, onKilled = { mutantDown(it) })
        for ((i, at) in DOGS_AT.withIndex()) {
            spawns.spawn(owner, "$DOG_KEY$i", npcTypes[TarnNpcs.dog_large], at, FIGHT_TICKS, attack = true)
        }
    }

    private fun mutantDown(player: Player) {
        VarPlayerIntMapSetter.set(player, TarnVarps.mutant_slain, 1)
        val ghost = spawns.spawn(player, GHOST_KEY, npcTypes[TarnNpcs.ghost], TARN_AT, FIGHT_TICKS, attack = true, onKilled = { ghostDown(it) })
        ghost.say(MUTANT_OVERHEAD)
    }

    private fun ghostDown(player: Player) {
        VarPlayerIntMapSetter.set(player, TarnVarps.mutant_slain, 0)
        for (i in DOGS_AT.indices) spawns.despawn(player, "$DOG_KEY$i")
        player.mes(dialogue.firstLine("Upon killing ghost Tarn"))
        player.statAdvance(stats.slayer, SLAYER_XP)
        if (player.questState(TARNS_LAIR) < KILLED) player.setQuestState(TARNS_LAIR, KILLED)
    }

    /* The diary */

    private fun ProtectedAccess.placeDiary() {
        if (state >= COMPLETE || TarnObjs.diary in inv) return
        val at = collision.nearestWalkable(DIARY_AT, 2)
        if (objRepo.findAll(at).any { it.type == TarnObjs.diary.id }) return
        objRepo.add(objTypes[TarnObjs.diary], at, DIARY_TICKS, receiver = player)
    }

    private fun ProtectedAccess.takeDiary(obj: Obj) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        if (!objRepo.del(obj, Int.MAX_VALUE)) return
        // Picking it up, not a reward: it lies on the floor of the room past Tarn's.
        invAdd(inv, TarnObjs.diary)
        if (state >= KILLED) finish()
    }

    private fun ProtectedAccess.finish() {
        // Wiki: the camera pans to the terror dog cages unlocking (not played).
        finishing += player.uid.packed
        try {
            completeQuest(TARNS_LAIR)
        } finally {
            finishing -= player.uid.packed
        }
    }

    private fun ProtectedAccess.upgradeSalve() {
        invDel(inv, TarnObjs.salve, 1)
        invAdd(inv, TarnObjs.salve_e)
        mes("You use the diary's knowledge to enchant the salve amulet.") // Authored (not Wiki).
    }

    /* Odovacar */

    private suspend fun ProtectedAccess.talkOdovacar(npc: Npc) {
        val coins = inv.count(objTypes[objs.coins]) >= FEE
        var wants: Boolean? = null
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has never paid Odovacar 100 coins:" to { false },
                        "If the player is an ultimate iron man/iron woman:" to { false },
                    ),
                options =
                    mapOf(
                        "Here's 100 coins. Let me access my account now." to { wants = false },
                        "Here's 100 coins. Let me collect my items now." to { wants = true },
                        "I'd like to access my bank account, please." to { if (coins) wants = false },
                        "I'd like to collect items." to { if (coins) wants = true },
                    ),
                rewrites = { it.withGender(isBodyTypeA()) },
            )
        val section = if (coins) WITH_COINS else WITHOUT_COINS
        runQuestSection(npc, odovacarDialogue, section, hooks)
        val collect = wants ?: return
        payAndBank(collect)
    }

    private fun ProtectedAccess.payAndBank(collect: Boolean) {
        if (inv.count(objTypes[objs.coins]) < FEE) {
            val what = if (collect) "collect your items" else "access your account"
            mes("You need $FEE coins to $what.") // Authored (not Wiki).
            return
        }
        invDel(inv, objs.coins, FEE)
        if (collect) ifOpenMainModal(interfaces.ge_collection_box) else player.openBank(eventBus)
    }

    private fun String.withGender(male: Boolean): String =
        replace("[chap/girl]", if (male) "chap" else "girl")
            .replace("[chap/lady]", if (male) "chap" else "lady")
            .replace("[sir/lady]", if (male) "sir" else "lady")
            .replace("[sir/madam]", if (male) "sir" else "madam")

    /* Traps */

    /** Every lair op starts it too: a teleport in (a test, later the slayer ring) has no door. */
    private fun startTraps(player: Player) {
        player.softTimer(TarnTimers.traps, 1)
    }

    private fun stopTraps(player: Player) {
        player.clearSoftTimer(TarnTimers.traps)
        disarmed.remove(player.uid.packed)
        lastTile.remove(player.uid.packed)
    }

    private fun Player.trapTick() {
        if (!inLair(coords)) return stopTraps(this)
        softTimer(TarnTimers.traps, 1)
        val here = coords
        if (lastTile.put(uid.packed, here) == here) return
        val trap = trapAt(here) ?: return
        val now = currentMapClock
        if ((disarmed[uid.packed]?.get(trap.first) ?: 0) > now) return
        val damage = if (trap.second) random.of(SPIKE_MIN, SPIKE_MAX) else random.of(SPEAR_MIN, SPEAR_MAX)
        mes(if (trap.second) SPIKE_MES else SPEAR_MES) // Authored (not Wiki).
        queueHit(delay = 1, type = HitType.Typeless, damage = damage)
    }

    /** The trap that fires on [tile]: its loc tile and whether it is a floor spike. */
    private fun trapAt(tile: CoordGrid): Pair<CoordGrid, Boolean>? {
        locsAt[tile]?.let { if ("floor_spike" in it.name) return tile to true }
        for ((dx, dz) in FACING) {
            val from = tile.translate(-dx, -dz)
            val loc = locsAt[from] ?: continue
            if ("spear_wall" in loc.name && FACING[loc.angle] == (dx to dz)) return from to false
        }
        return null
    }

    private fun ProtectedAccess.disarm(loc: BoundLocInfo) {
        startTraps(player)
        val tile = CoordGrid(loc.coords.x, loc.coords.z, loc.coords.level)
        disarmed.getOrPut(player.uid.packed) { HashMap() }[tile] = mapClock + DISARM_TICKS
        mes("You disarm the trap.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.pressFlagstone(loc: BoundLocInfo) {
        if (flagstoneDown(player)) {
            mes("That flagstone has already been pressed down. You'll need to wait until it reactivates.")
            return
        }
        if (loc.coords.x == FLAGSTONE.x && loc.coords.z == FLAGSTONE.z) flagstone[player.uid.packed] = mapClock + FLAGSTONE_TICKS
        mes("You press the flagstone down. You hear a click.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.flagstoneDown(player: Player): Boolean =
        (flagstone[player.uid.packed] ?: 0) > mapClock

    private val ProtectedAccess.state: Int
        get() = player.questState(TARNS_LAIR)

    private fun QuestDialogue.firstLine(section: String): String =
        section(section).firstNotNullOf { (it as? QuestDialogue.Node.Line)?.text ?: (it as? QuestDialogue.Node.Box)?.text }

    companion object {
        const val ENTERED = 1
        const val KILLED = 2
        const val COMPLETE = 3

        const val SLAYER_LEVEL = 40
        const val SLAYER_XP = 5000.0
        const val FEE = 100

        /** Inside the lair door 01 (3166,4546; faces north). */
        val LAIR_ARRIVAL = CoordGrid(3166, 4547, 0)
        /** South of the Haunted Mine's lair door (3424,9661; faces south). */
        val MINE_EXIT = CoordGrid(3424, 9660, 0)
        /** Below door 30 (3185,4602), the way into Tarn's room. */
        val OUTSIDE_TARN = CoordGrid(3185, 4601, 0)
        val TARN_AT = CoordGrid(3186, 4619, 0)
        val DOGS_AT = listOf(CoordGrid(3183, 4620, 0), CoordGrid(3189, 4620, 0))
        /** The room north of Tarn's (door 3186,4631). */
        val DIARY_AT = CoordGrid(3186, 4635, 0)
        /** Odovacar's world spawn (npcs_members_infobox.toml). */
        val ODOVACAR_AT = CoordGrid(3195, 4569, 0)
        /** The flagstone that stops the log over pillars 04-07 (Quest Helper's TarnRoute). */
        val FLAGSTONE = CoordGrid(3138, 4595, 1)

        private val LAIR_X = 3130..3205
        private val LAIR_Z = 4540..4650
        private val ROOM_X = 3176..3196
        private val ROOM_Z = 4611..4626

        fun inLair(at: CoordGrid): Boolean = at.x in LAIR_X && at.z in LAIR_Z

        fun inTarnsRoom(at: CoordGrid): Boolean = at.level == 0 && at.x in ROOM_X && at.z in ROOM_Z

        /** Facing steps by angle: 0 W, 1 N, 2 E, 3 S. */
        private val FACING = listOf(-1 to 0, 0 to 1, 1 to 0, 0 to -1)

        private val LOG_PILLARS = (4..7).map { "lotr_ruins_pillar_jump_0$it" }.toSet()

        private const val MUTANT_KEY = "tarn_mutant"
        private const val GHOST_KEY = "tarn_ghost"
        private const val DOG_KEY = "tarn_dog"
        private const val FIGHT_TICKS = 1500
        private const val DIARY_TICKS = 500
        private const val DISARM_TICKS = 100
        private const val FLAGSTONE_TICKS = 25
        private const val SPIKE_MIN = 7
        private const val SPIKE_MAX = 8
        private const val SPEAR_MIN = 7
        private const val SPEAR_MAX = 10
        private const val SPIKE_MES = "You step on a floor spike trap!"
        private const val SPEAR_MES = "Spears shoot out of the wall!"
        private const val AURA_SECTION = "Attempting to enter Tarn's room without 40 Slayer"
        private const val MUTANT_OVERHEAD = "Ha! I can't be slain that easily, fool!"
        private const val WITH_COINS = "With at least 100 coins in your inventory"
        private const val WITHOUT_COINS = "Without at least 100 coins in your inventory"

        /** Passageways paired by hand (the rest pair `_Na` with `_Nb`). */
        private val PAIRS: List<Pair<CoordGrid, CoordGrid>> =
            listOf(
                // lotr_ruins_door_up_no_water (L0) <-> lotr_ruins_stairs_lvl1 (L1)
                CoordGrid(3147, 4548, 0) to CoordGrid(3144, 4548, 1),
                CoordGrid(3158, 4553, 0) to CoordGrid(3158, 4556, 1),
                CoordGrid(3168, 4569, 0) to CoordGrid(3171, 4569, 1),
                CoordGrid(3184, 4553, 0) to CoordGrid(3184, 4556, 1),
                CoordGrid(3190, 4598, 0) to CoordGrid(3193, 4598, 1),
                // lotr_ruins_door_up_lvl1 (L1) <-> lotr_ruins_stairs_lvl2 / door_down_lvl2 (L2)
                CoordGrid(3141, 4551, 1) to CoordGrid(3141, 4554, 2),
                CoordGrid(3158, 4564, 1) to CoordGrid(3158, 4567, 2),
                CoordGrid(3177, 4577, 1) to CoordGrid(3180, 4577, 2),
                // door 30 <-> Tarn's room; his north door <-> the diary room
                CoordGrid(3185, 4602, 0) to CoordGrid(3186, 4611, 0),
                CoordGrid(3186, 4627, 0) to CoordGrid(3186, 4631, 0),
            )

        val TARNS_LAIR =
            QuestDef(
                name = "Lair of Tarn Razorlor",
                varbit = { TarnVarBits.entered },
                complete = COMPLETE,
                questPoints = 0,
                rewards = listOf("5,000 Slayer XP", "Tarn's diary"),
                scrollObj = { TarnObjs.diary },
                listRow = "miniquest_lairoftarnrazorlor",
            )
    }

    private fun buildPartners(): Map<CoordGrid, CoordGrid> {
        val map = HashMap<CoordGrid, CoordGrid>()
        val numbered = Regex("lotr_ruins_door_(\\d+)([ab])")
        val byNumber = HashMap<String, MutableMap<String, CoordGrid>>()
        for (loc in LAIR_LOCS) {
            val m = numbered.matchEntire(loc.name) ?: continue
            byNumber.getOrPut(m.groupValues[1]) { HashMap() }[m.groupValues[2]] = CoordGrid(loc.x, loc.z, loc.level)
        }
        for (pair in byNumber.values) {
            val a = pair["a"] ?: continue
            val b = pair["b"] ?: continue
            map[a] = b
            map[b] = a
        }
        for ((a, b) in PAIRS) {
            map[a] = b
            map[b] = a
        }
        return map
    }
}

// Every cache ref the lair uses outside the generated TarnLairLocs (re-check after cache updates).
internal object TarnLocs : LocReferences() {
    val entrance = find("lotr_entrance_door_unblocked")
}

internal object TarnNpcs : NpcReferences() {
    val tarn = find("lotr_tran_razorlor")
    val mutant = find("lotr_tran_razorlor_mutant")
    val ghost = find("lotr_tran_razorlor_ghost")
    val dog_small = find("lotr_terror_dog_small")
    val dog_large = find("lotr_terror_dog_large")
    val odovacar = find("lotr_banker")
}

internal object TarnObjs : ObjReferences() {
    val diary = find("lotr_diary")
    val salve = find("crystalshard_necklace")
    val salve_e = find("lotr_crystalshard_necklace_upgrade")
}

/**
 * Custom (skilling overflow range, 65494): 1 once mutant Tarn is slain and until his ghost is.
 * Saved, so a logout (or the test runner's mid-quest relog) mid-fight brings back the ghost, not
 * the mutant.
 */
object TarnVarpBuilds : VarpBuilder() {
    init {
        build("tarn_mutant_slain")
    }
}

internal object TarnVarps : VarpReferences() {
    val mutant_slain = find("tarn_mutant_slain")
}

internal object TarnVarBits : VarBitReferences() {
    val entered = find("lotr_instance_entered")
}

internal object TarnTimers : TimerReferences() {
    /** Custom timer (65651): the lair's floor and wall traps, every tick while inside. */
    val traps = find("lotr_traps")
}
