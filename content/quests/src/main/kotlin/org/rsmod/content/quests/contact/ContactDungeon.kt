package org.rsmod.content.quests.contact

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.poison.poisonValue
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.contact.Contact.Companion.CONTACT
import org.rsmod.content.quests.contact.Contact.Companion.FIGHT
import org.rsmod.content.quests.contact.Contact.Companion.INVESTIGATE
import org.rsmod.content.quests.contact.Contact.Companion.OSMAN_INSIDE
import org.rsmod.content.quests.contact.Contact.Companion.SCARAB_DEAD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Contact!'s Sophanem Dungeon (OSRS Wiki "Sophanem Dungeon", "Contact!" Traps table, "Giant
 * scarab"):
 * - Jex's temple trapdoor (open from state 40) -> the old bank cellar; its barricaded trapdoor ->
 *   the labyrinth (plane 2); the right ladder (2116,4365) -> Kaleef's chasm; the other eight drop
 *   to the lower level (plane 0) and back.
 * - It is dark: without a light the insects bite. Traps, checked each tick on the tile the player
 *   stepped onto: floor traps and wall (spear) traps hit 10% of current hp + 10, wall crushers 8,
 *   sand pits release a scarab swarm, a scarab on the wall drops the player to the lower level
 *   and puts out their light. "Evade" hops a floor trap; "Disable" gets past a wall trap.
 * - At 80, down the chasm ladder: cut scene 3, then the Giant Scarab (90), which summons locust
 *   riders and scarab mages and now and then puts out lights. Killed -> 110: Kaleef's keris on the
 *   ground (when none is owned) and Osman. Leaving or logging out mid-fight sets 80 again.
 *
 * Simplified: no instance (the boss is the player's own spawn); cut scenes are dialogue; trap and
 * fight messages are "Authored (not Wiki)".
 */
class ContactDungeon
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val locRepo: LocRepository,
    private val random: GameRandom,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
    private val scarabFight: QuestBossFight,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Contact::class.java, "contact") }

    // transient: a fight lives only while the player stays in the chasm; logging out resets it (login hook).
    private val fights = HashMap<Int, Fight>()

    // transient: the tile last checked for traps (a trap fires once per step onto it).
    private val lastTile = HashMap<Int, CoordGrid>()

    // transient: the player's live scarab swarm (one at a time from the sand pits).
    private val swarms = HashMap<Int, Npc>()

    private val hazards: Map<CoordGrid, Hazard> by lazy { scanHazards() }

    private class Fight(val boss: Npc) {
        val minions = ArrayList<Npc>()
        var ticks = 0
        /** Minions called so far (the next one's kind: [MINIONS] in turn) and the fight tick of the last. */
        var called = 0
        var calledAt = 0
    }

    private enum class Kind { Spike, Spear, Crusher, SandPit, Scarab }

    private class Hazard(val kind: Kind, val origin: CoordGrid, val angle: Int)

    override fun ScriptContext.startup() {
        // The Giant Scarab's fight: boss spec giant_scarab; its minions and its poison from afar are hooks here.
        scarabFight.start(this, "giant_scarab", hooks = mapOf("mystic_poison" to ::mysticPoison, "call_minion" to ::callMinion))
        bind(ContactLocs.temple_trapdoor, "Climb-down") { enterCellar() }
        bind(ContactLocs.cellar_ladder_up, "Climb-up") { climb(TEMPLE_LANDING) }
        bind(ContactLocs.cellar_trapdoor, "Climb-down") { enterDungeon() }
        bind(ContactLocs.dungeon_ladder_up, "Climb-up") { climb(CELLAR_LANDING) }
        bind(ContactLocs.chasm_ladder_down, "Climb-down") { descendChasm() }
        bind(ContactLocs.chasm_ladder_up, "Climb-up") { leaveChasm() }
        bind(ContactLocs.lower_ladder_down, "Climb-down") { climb(CoordGrid(it.coords.x, it.coords.z, 0)) }
        bind(ContactLocs.lower_ladder_up, "Climb-up") { climb(CoordGrid(it.coords.x, it.coords.z, MAZE_LEVEL)) }
        bind(ContactLocs.kaleef_vis, "Search") { searchKaleef() }
        bind(ContactLocs.floor_trap, "Evade") { evade(it) }
        bind(ContactLocs.wall_trap, "Disable") { disable(it) }
        onPlayerSoftTimer(ContactTimers.dungeon) { player.dungeonTick() }
        onEvent<NpcKilledEvent> { killed(this) }
        onPlayerLogin { player.loginReset() }
        // The fight's npcs go with the player (the state is kept: a login in the chasm restarts it).
        onPlayerLogout { endFight(player, "logged out", keepState = true) }
    }

    private fun ScriptContext.bind(
        loc: org.rsmod.game.type.loc.LocType,
        label: String,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        check(onLocOpLabel(locTypes, loc, label, action)) { "Contact!: ${loc.internalName} has no $label" }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(CONTACT)

    /* Ladders and trapdoors */

    private suspend fun ProtectedAccess.climb(dest: CoordGrid) {
        anim(ContactSeqs.climb)
        delay(2)
        telejumpNear(dest, radius = 2)
        startTimer()
    }

    private suspend fun ProtectedAccess.enterCellar() {
        if (state < INVESTIGATE) {
            mes("The trapdoor is locked.") // Authored (not Wiki): Jex opens it.
            return
        }
        climb(CELLAR_LANDING)
    }

    private suspend fun ProtectedAccess.enterDungeon() {
        if (state < INVESTIGATE) {
            mes("The trapdoor is barricaded shut.") // Authored (not Wiki).
            return
        }
        if (player.vars[ContactVarBits.been_downstairs] == 0) {
            VarPlayerIntMapSetter.set(player, ContactVarBits.been_downstairs, 1)
            play(null, "Talking to Sophanem Guard when entering the tunnels")
        }
        climb(DUNGEON_LANDING)
    }

    private suspend fun ProtectedAccess.descendChasm() {
        climb(CHASM_LANDING)
        ContactFightLog.note("descend: state $state at ${player.coords}")
        when (state) {
            OSMAN_INSIDE -> {
                // State first: closing the cut scene must not leave the fight unstarted.
                player.setQuestState(CONTACT, FIGHT)
                startFight()
                play(null, "Cut scene 3 - Osman and Maisa speak below Sophanem")
            }
            FIGHT -> startFight()
        }
    }

    private suspend fun ProtectedAccess.leaveChasm() {
        endFight(player, "climbed out")
        climb(CHASM_LADDER_TOP)
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String) {
        val nodes = dialogue.section(section)
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(SimpleQuestHooks(), SPEAKERS()).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    private fun SPEAKERS(): Map<String, NpcType> =
        mapOf("Osman" to ContactNpcs.osman, "Maisa" to ContactNpcs.maisa, "Bank Guard" to ContactNpcs.guard_male_vis)

    /* Kaleef */

    private suspend fun ProtectedAccess.searchKaleef() {
        VarPlayerIntMapSetter.set(player, ContactVarBits.found_kaleef, 1)
        if (invTotal(inv, ContactObjs.parchment) + invTotal(bank, ContactObjs.parchment) > 0) {
            mes("You search the body but find nothing else.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, ContactObjs.parchment)
        mes("You search the body and find a parchment.") // Authored (not Wiki).
    }

    /* Traps */

    private fun ProtectedAccess.startTimer() {
        if (inDungeon(player.coords)) player.softTimer(ContactTimers.dungeon, 1)
    }

    private fun Player.dungeonTick() {
        val here = coords
        if (!inDungeon(here)) {
            clearSoftTimer(ContactTimers.dungeon)
            lastTile.remove(uid.packed)
            endFight(this, "left the dungeon")
            return
        }
        if (!hasLight() && random.of(1, DARK_BITE_CHANCE) == 1) {
            mes("You are bitten by insects in the dark!") // Authored (not Wiki).
            queueHit(delay = 1, type = HitType.Typeless, damage = random.of(1, 3))
        }
        // Logged back in mid-fight inside the chasm: the Giant Scarab returns.
        if (questState(CONTACT) == FIGHT && inChasm(here) && fights[uid.packed] == null) spawnFight(this)
        fights[uid.packed]?.let { fightTick(this, it) }
        val previous = lastTile.put(uid.packed, here)
        if (previous == here) return
        val hazard = hazards[here] ?: return
        when (hazard.kind) {
            Kind.Spike -> trapHit("A spiked trap springs from the floor!")
            Kind.Spear -> trapHit("Spears shoot out of the wall!")
            Kind.Crusher -> {
                mes("The wall crushes you!") // Authored (not Wiki).
                queueHit(delay = 1, type = HitType.Typeless, damage = minOf(CRUSHER_DAMAGE, hitpoints))
            }
            Kind.SandPit -> releaseSwarm(this)
            Kind.Scarab -> scarabDrop(this)
        }
    }

    private fun Player.trapHit(text: String) {
        mes(text) // Authored (not Wiki).
        // Wiki "Contact!" Traps: 10% of current hitpoints (rounded down) plus 10.
        queueHit(delay = 1, type = HitType.Typeless, damage = minOf(hitpoints / 10 + 10, hitpoints))
    }

    private fun releaseSwarm(player: Player) {
        if (swarms[player.uid.packed]?.isSlotAssigned == true) return
        mes(player, "The ground cracks open and a swarm of scarabs pours out!") // Authored (not Wiki).
        val swarm = Npc(npcTypes[ContactNpcs.scarab_swarm], player.coords)
        npcRepo.add(swarm, SWARM_TICKS)
        swarms[player.uid.packed] = swarm
        swarm.opPlayer2(player, aiInteractions)
    }

    private fun scarabDrop(player: Player) {
        douse(player)
        mes(player, "A pit opens beneath you and you fall to the level below!") // Authored (not Wiki).
        launcher.launch(player) { telejumpNear(CoordGrid(coords.x, coords.z, 0), radius = 2) }
    }

    private fun mes(player: Player, text: String) = player.mes(text)

    /** Hops across a floor trap to the tile beyond it (from whichever side the player stands). */
    private suspend fun ProtectedAccess.evade(loc: BoundLocInfo) {
        val tiles = block(loc.coords, Kind.Spike)
        val minX = tiles.minOf { it.x }
        val maxX = tiles.maxOf { it.x }
        val minZ = tiles.minOf { it.z }
        val maxZ = tiles.maxOf { it.z }
        val x = coords.x
        val z = coords.z
        val dest =
            when {
                x < minX -> CoordGrid(maxX + 1, z, coords.level)
                x > maxX -> CoordGrid(minX - 1, z, coords.level)
                z < minZ -> CoordGrid(x, maxZ + 1, coords.level)
                else -> CoordGrid(x, minZ - 1, coords.level)
            }
        anim(ContactSeqs.evade)
        delay(1)
        lastTile[player.uid.packed] = dest
        telejump(dest)
        mes("You carefully avoid the trap.") // Authored (not Wiki).
    }

    /** Jams a wall trap and slips past its corridor (along it, away from the player's side). */
    private suspend fun ProtectedAccess.disable(loc: BoundLocInfo) {
        val tiles = block(loc.coords, Kind.Spear)
        val alongZ = loc.angleId % 2 == 0 // Facing east/west: the corridor runs north-south.
        val x = coords.x
        val z = coords.z
        val dest =
            if (alongZ) {
                if (z < tiles.minOf { it.z }) CoordGrid(x, tiles.maxOf { it.z } + 1, coords.level)
                else CoordGrid(x, tiles.minOf { it.z } - 1, coords.level)
            } else {
                if (x < tiles.minOf { it.x }) CoordGrid(tiles.maxOf { it.x } + 1, z, coords.level)
                else CoordGrid(tiles.minOf { it.x } - 1, z, coords.level)
            }
        anim(ContactSeqs.disable)
        delay(2)
        lastTile[player.uid.packed] = dest
        telejump(dest)
        mes("You jam the trap and slip past.") // Authored (not Wiki).
    }

    /** The connected hazard tiles of [kind] around [start] (one trap's footprint). */
    private fun block(start: CoordGrid, kind: Kind): Set<CoordGrid> {
        val out = HashSet<CoordGrid>()
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            if (c in out || (c != start && hazards[c]?.kind != kind) || out.size > MAX_BLOCK) continue
            out += c
            for ((dx, dz) in NEIGHBOURS) queue += c.translate(dx, dz)
        }
        return out
    }

    private fun scanHazards(): Map<CoordGrid, Hazard> {
        val kinds =
            mapOf(
                locTypes[ContactLocs.floor_trap].id to Kind.Spike,
                locTypes[ContactLocs.wall_trap].id to Kind.Spear,
                locTypes[ContactLocs.wall_crusher].id to Kind.Crusher,
                locTypes[ContactLocs.sand_pit].id to Kind.SandPit,
                locTypes[ContactLocs.scarab_trap].id to Kind.Scarab,
            )
        val out = HashMap<CoordGrid, Hazard>()
        for (x in MAZE_X) {
            for (z in MAZE_Z) {
                val c = CoordGrid(x, z, MAZE_LEVEL)
                for (loc in locRepo.findAll(c)) {
                    val kind = kinds[loc.id] ?: continue
                    val hazard = Hazard(kind, c, loc.angleId)
                    out.putIfAbsent(c, hazard)
                    // A wall trap's spears cross the corridor tile in front of it.
                    if (kind == Kind.Spear) {
                        val (dx, dz) = FACING[loc.angleId and 3]
                        out.putIfAbsent(c.translate(dx, dz), hazard)
                    }
                }
            }
        }
        return out
    }

    /* Light */

    private fun Player.hasLight(): Boolean =
        (ContactObjs.doused.keys + ContactObjs.permanent).any { light ->
            inv.objs.any { it.isType(light) } || worn.objs.any { it.isType(light) }
        }

    /** Puts out the player's open lights (Wiki: even a bullseye lantern); true if any went out. */
    private fun douse(player: Player): Boolean {
        var changed = false
        for ((slot, obj) in player.inv.objs.withIndex()) {
            if (obj == null) continue
            val unlit = ContactObjs.doused.entries.firstOrNull { obj.isType(it.key) }?.value ?: continue
            player.inv[slot] = InvObj(unlit, obj.count)
            changed = true
        }
        if (changed) player.mes("Your light goes out!") // Authored (not Wiki).
        return changed
    }

    /* The Giant Scarab */

    private fun ProtectedAccess.startFight() {
        spawnFight(player)
        startTimer()
    }

    private fun spawnFight(player: Player) {
        val existing = fights[player.uid.packed]
        if (existing != null && existing.boss.isSlotAssigned) {
            existing.boss.opPlayer2(player, aiInteractions)
            return
        }
        val boss = Npc(npcTypes[ContactNpcs.scarab_boss], BOSS_SPAWN)
        npcRepo.add(boss, FIGHT_TICKS)
        fights[player.uid.packed] = Fight(boss)
        ContactFightLog.spawned(boss)
        boss.opPlayer2(player, aiInteractions)
    }

    private fun fightTick(player: Player, fight: Fight) {
        if (!fight.boss.isSlotAssigned) return
        fight.ticks++
        fight.minions.removeAll { !it.isSlotAssigned }
        if (fight.ticks % DOUSE_TICKS == 0) douse(player)
    }

    /**
     * Spec hook `call_minion`, after each of its attacks: at most one minion every [SUMMON_TICKS] of the fight (ours), with
     * no more than [MAX_MINIONS] alive (ours), in the Wiki's order ("magic, then ranged, then melee, before repeating").
     */
    private fun callMinion(boss: Npc, player: Player) {
        val fight = fights[player.uid.packed]?.takeIf { it.boss === boss } ?: return
        fight.minions.removeAll { !it.isSlotAssigned }
        if (fight.ticks - fight.calledAt < SUMMON_TICKS || fight.minions.size >= MAX_MINIONS) return
        val type = MINIONS[fight.called % MINIONS.size]()
        fight.called++
        fight.calledAt = fight.ticks
        val minion = Npc(npcTypes[type], boss.coords.translate(random.of(-2, 2), random.of(-2, 2)))
        npcRepo.add(minion, FIGHT_TICKS)
        fight.minions += minion
        ContactFightLog.spawned(minion)
        ContactFightLog.note("called ${npcTypes[type].internalName}, ${fight.minions.size} alive")
        minion.opPlayer2(player, aiInteractions)
        player.mes("The Giant Scarab summons help!") // Authored (not Wiki).
    }

    /**
     * Spec hook `mystic_poison`, after each of its attacks. Wiki: out of melee distance "The vast scarab clacks its mandibles
     * and you are mystically poisoned", "negating the player's anti-poison timer", poison that hits for 9.
     */
    private fun mysticPoison(boss: Npc, player: Player) {
        if (tilesFrom(boss, player.coords) <= 1) return
        if (player.poisonValue < 0) player.setPoisonValue(0)
        player.applyPoison(MYSTIC_POISON)
        player.mes("The vast scarab clacks its mandibles and you are mystically poisoned.")
    }

    /** The tiles between [tile] and the nearest tile under [npc] (1 = beside it). */
    private fun tilesFrom(npc: Npc, tile: CoordGrid): Int {
        val size = npc.type.size
        val x = tile.x.coerceIn(npc.coords.x, npc.coords.x + size - 1)
        val z = tile.z.coerceIn(npc.coords.z, npc.coords.z + size - 1)
        return maxOf(kotlin.math.abs(tile.x - x), kotlin.math.abs(tile.z - z))
    }

    private fun endFight(player: Player, why: String, keepState: Boolean = false) {
        ContactFightLog.note("endFight($why): state ${player.questState(CONTACT)} at ${player.coords}")
        val fight = fights.remove(player.uid.packed)
        if (fight != null) {
            for (npc in fight.minions + fight.boss) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        }
        if (!keepState && player.questState(CONTACT) == FIGHT) player.setQuestState(CONTACT, OSMAN_INSIDE)
    }

    private fun killed(event: NpcKilledEvent) {
        val player = event.hero
        val fight = fights[player.uid.packed] ?: return
        if (event.npc !== fight.boss) return
        fights.remove(player.uid.packed)
        for (npc in fight.minions) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        if (player.questState(CONTACT) != FIGHT) return
        player.setQuestState(CONTACT, SCARAB_DEAD)
        val owns = ContactObjs.kerises.any { k -> player.inv.objs.any { it?.isType(k) == true } }
        if (!owns) objRepo.add(ContactObjs.keris, event.npc.coords, KERIS_TICKS, receiver = player)
        val osman = Npc(npcTypes[ContactNpcs.osman_cave], OSMAN_SPAWN)
        npcRepo.add(osman, OSMAN_TICKS)
        ContactBattles.osmans.put(player.uid.packed, osman)?.let { old ->
            if (old.isSlotAssigned) npcRepo.del(old, Int.MAX_VALUE)
        }
        player.mes("Osman steps out of the shadows.") // Authored (not Wiki).
    }

    private fun Player.loginReset() {
        ContactFightLog.note("loginReset: state ${questState(CONTACT)} at $coords")
        if (questState(CONTACT) == FIGHT) {
            // The old fight's npcs are gone with the logout (or stale): clear them either way.
            endFight(this, "logged in", keepState = inChasm(coords))
            // Still in the chasm: the Giant Scarab waits there again (the dungeon tick respawns it);
            // anywhere else the fight is over and the ladder starts it anew.
            if (inChasm(coords)) {
                softTimer(ContactTimers.dungeon, 1)
                return
            }
        }
        if (inDungeon(coords)) softTimer(ContactTimers.dungeon, 1)
    }

    companion object {
        private const val MAZE_LEVEL = 2
        private val MAZE_X = 2112..2175
        private val MAZE_Z = 4352..4415
        private val CHASM_X = 2240..2310
        private val CHASM_Z = 4280..4330

        val TEMPLE_LANDING = CoordGrid(3316, 2797, 0)
        val CELLAR_LANDING = CoordGrid(2766, 5131, 0)
        val DUNGEON_LANDING = CoordGrid(2166, 4409, MAZE_LEVEL)
        val CHASM_LADDER_TOP = CoordGrid(2116, 4366, MAZE_LEVEL)
        val CHASM_LANDING = CoordGrid(2297, 4296, 0)
        /** Quest Helper killGiantScarab marks the fight at 2272,4323; the scarab rises a few tiles off. */
        private val BOSS_SPAWN = CoordGrid(2276, 4320, 0)
        /** Quest Helper talkToOsmanChasm (2272,4323); 2290,4300 sat behind the chasm walls. */
        private val OSMAN_SPAWN = CoordGrid(2272, 4323, 0)


        private const val DARK_BITE_CHANCE = 6
        private const val CRUSHER_DAMAGE = 8
        private const val SWARM_TICKS = 200
        private const val FIGHT_TICKS = 3000
        private const val SUMMON_TICKS = 25
        /** Wiki: "the scarab will cycle through them in the order magic, then ranged, then melee". */
        private val MINIONS = listOf({ ContactNpcs.mage_summon }, { ContactNpcs.bow_summon }, { ContactNpcs.lance_summon })
        private const val MYSTIC_POISON = 9
        private const val MAX_MINIONS = 2
        private const val DOUSE_TICKS = 40
        private const val KERIS_TICKS = 300
        private const val OSMAN_TICKS = 500
        private const val MAX_BLOCK = 8

        private val NEIGHBOURS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

        /** A loc's facing by angle: 0 west, 1 north, 2 east, 3 south (the spear pairs face inward). */
        private val FACING = listOf(-1 to 0, 0 to 1, 1 to 0, 0 to -1)

        fun inChasm(c: CoordGrid): Boolean = c.x in CHASM_X && c.z in CHASM_Z && c.level == 0

        fun inDungeon(c: CoordGrid): Boolean =
            (c.x in MAZE_X && c.z in MAZE_Z && (c.level == MAZE_LEVEL || c.level == 0)) ||
                (c.x in CHASM_X && c.z in CHASM_Z && c.level == 0)
    }
}

/** Osman in the chasm after the fight (Contact! removes him when he "leaves the cavern"). */
internal object ContactBattles {
    // transient: the post-fight Osman spawn per player; a relog just leaves it to expire.
    val osmans = HashMap<Int, Npc>()
}

/** Test seam: the chasm fight's last transitions (why a fight started or ended), newest last. */
public object ContactFightLog {
    public val events: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    /** The Giant Scarabs and minions spawned, oldest first (a test finds them here). */
    public val spawned: MutableList<org.rsmod.game.entity.Npc> = java.util.Collections.synchronizedList(ArrayList())

    internal fun spawned(npc: org.rsmod.game.entity.Npc) {
        spawned += npc
        if (spawned.size > MAX) spawned.removeAt(0)
    }

    internal fun note(event: String) {
        events += event
        if (events.size > MAX) events.removeAt(0)
    }

    private const val MAX = 20
}

internal object ContactSeqs : SeqReferences() {
    val climb = find("human_reachforladder")
    val evade = find("human_jump_hurdle")
    val disable = find("human_pickuptable")
}

internal object ContactTimers : TimerReferences() {
    /** Custom timer (65631, skilling range): the Sophanem Dungeon's darkness, traps and fight. */
    val dungeon = find("contact_dungeon")
}
