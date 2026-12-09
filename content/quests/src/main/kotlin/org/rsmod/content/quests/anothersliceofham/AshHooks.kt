package org.rsmod.content.quests.anothersliceofham

import jakarta.inject.Inject
import org.rsmod.annotations.InternalApi
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Another Slice of H.A.M.'s scenes, owned by world. The spec's anchor wires them in:
 * ```
 * class AnotherSliceOfHAM @Inject constructor(private val spec: QuestSpecRunner, private val ash: AshHooks) : PluginScript() {
 *     override fun ScriptContext.startup() {
 *         with(ash) { bindScenes(ANOTHER_SLICE_OF_H_A_M) }
 *         with(spec) { bind(ANOTHER_SLICE_OF_H_A_M, SPEC, AnotherSliceOfHAM::class.java, ash.hooks(ANOTHER_SLICE_OF_H_A_M)) }
 *     }
 * }
 * ```
 * The spec calls `hook:ham_bush` after the generals' first talk (stage 5, and again at stage 6 to
 * re-enter after leaving the village) and `hook:swamp_sneak`
 * from the base ladder in the swamp caves (stage 9). Everything inside the Wiki's three instances
 * is here: they run on their static template regions (Quest Helper zones), per player.
 *
 * Stages (Quest Helper, `slice_quest`): 5 generals, 6 H.A.M.-bush, 7 generals again, 8 sergeants,
 * 9 the base and Sigmund, 10 untie Zanik, 11 complete.
 *
 * Wiki mechanics kept: the snipers shoot you in the open and can only be killed with Ranged or
 * Magic; a bronze crossbow and 50 bolts wait at the top of the ladder; leaving the village resets
 * the snipers. In the base one sergeant stays behind to draw the first two guards, you hide behind
 * the crate for the third, and the last guard attacks the sergeant that follows you; any guard that
 * sees you throws you out. Sigmund prays against the style he was last hit with (that style then
 * does nothing) until the ancient mace's special hits him; untying Zanik mid-fight gets you hit.
 * Tiles the Wiki doesn't give are authored and marked.
 */
// launchLenient: the kill callbacks run outside any script, so they start one for the owner.
@OptIn(InternalApi::class)
@Singleton
class AshHooks
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val spawns: TempSpawns,
    private val objRepo: ObjRepository,
    private val launcher: ProtectedAccessLauncher,
) {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(AshHooks::class.java, DIALOGUE) }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Sigmund" to AshNpcs.sigmund_village,
            "Zanik" to AshNpcs.zanik,
            "General Wartface" to AshNpcs.wartface,
            "General Bentnoze" to AshNpcs.bentnoze,
            "Grubfoot" to AshNpcs.grubfoot,
            "Guard" to AshNpcs.guard,
            "Sergeant Mossfists" to AshNpcs.mossfists,
            "Sergeant Slimetoes" to AshNpcs.slimetoes,
            "Sergeant Mossfists/Slimetoes" to AshNpcs.mossfists,
        )
    }

    private lateinit var quest: QuestDef

    /** Per-player scene state (players are the keys; cleared when a scene ends). */
    private class Sneak {
        var phase = Phase.ENTERED
        var ticks = 0
        val waiting = HashSet<String>()
        val engaged = HashMap<String, String>()
        /** Each patrol guard's next [ROUTE] index. */
        val leg = HashMap<String, Int>()
        var hidden = false
    }

    private enum class Phase { ENTERED, FIRST_PAIR, THIRD, LAST, DONE }

    private val sneaks = HashMap<Player, Sneak>() // transient: a relog mid-sneak restarts it (the ladder sends you back to the swamp)
    private val bushWarned = HashSet<Player>() // transient: only gates a one-time warning box per visit
    private val sigmundPrayer = HashMap<Npc, HitType>()
    private val maceStripped = HashSet<Npc>()
    private val lastEnergy = HashMap<Player, Int>() // transient: re-read when the fight (re)starts

    fun hooks(quest: QuestDef): QuestSpecHooks {
        this.quest = quest
        return QuestSpecHooks().apply {
            action(HAM_BUSH) { startHamBush() }
            action(SWAMP_SNEAK) { enterBase() }
            action(SIGMUND) { enterShowdown() }
        }
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@AshHooks.quest = quest
        onPlayerTimer(AshTimers.tick) { sceneTick() }
        // H.A.M.-bush: Ranged or Magic only (Wiki).
        for (sniper in listOf(AshNpcs.ham_archer, AshNpcs.ham_mage)) {
            onModifyNpcHit(sniper) {
                if (hit.isFromPlayer && hit.type == HitType.Melee) hit.damage = 0
            }
        }
        // Sigmund's prayers: the style he prays against does nothing until the mace strips them.
        for (form in AshNpcs.sigmund_forms) {
            onModifyNpcHit(form) { if (hit.isFromPlayer) sigmundHit(npc, hit.type)?.let { hit.damage = 0 } }
        }
        with(QuestTalk) {
            for (sergeant in listOf(AshNpcs.mossfists, AshNpcs.slimetoes)) {
                register(npcTypes, sergeant, quest, wants = { sneaks.containsKey(player) }) { talkSergeant(it) }
            }
        }
        bindLoc(AshLocs.stealth_crate, "Hide-behind", "Hide behind", "Search") { hideAtCrate() }
        bindLoc(AshLocs.laddertop, "Climb-down") { climbToShowdown() }
        bindLoc(AshLocs.zanik_tied, "Untie") { untieZanik() }
    }

    private fun ScriptContext.bindLoc(loc: LocType, vararg labels: String, action: suspend ProtectedAccess.() -> Unit) {
        val bound = labels.any { label -> onLocOpLabel(locTypes, loc, label) { action() } }
        check(bound) { "ASH: ${loc.internalName} has none of the ops ${labels.toList()}" }
    }

    private fun ProtectedAccess.state(): Int = player.questState(quest)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(quest, value)

    // --- The H.A.M.-bush (stage 6) ---------------------------------------------------------------

    private suspend fun ProtectedAccess.startHamBush() {
        if (state() < BUSH) setState(BUSH)
        telejump(BUSH_START)
        spawnSnipers()
        timer(AshTimers.tick, 1)
    }

    private fun ProtectedAccess.spawnSnipers() {
        spawns.spawn(player, ARCHER_KEY, AshNpcs.ham_archer, ARCHER_POST, LIFETIME, attack = true, onKilled = { sniperDown(it) })
        spawns.spawn(player, MAGE_KEY, AshNpcs.ham_mage, MAGE_POST, LIFETIME, attack = true, onKilled = { sniperDown(it) })
        // Wiki: a bronze crossbow and 50 bronze bolts next to the ladder upstairs (not respawned
        // until the instance resets).
        objRepo.add(AshObjs.crossbow, WEAPON_SPOT, LIFETIME, receiver = player)
        objRepo.add(AshObjs.bronze_bolts, WEAPON_SPOT, LIFETIME, receiver = player, count = 50)
    }

    private fun despawnSnipers(player: Player) {
        spawns.despawn(player, ARCHER_KEY)
        spawns.despawn(player, MAGE_KEY)
    }

    private fun sniperDown(player: Player) {
        if (spawns.active(player, ARCHER_KEY) != null || spawns.active(player, MAGE_KEY) != null) return
        if (player.questState(quest) != BUSH) return
        player.setQuestState(quest, BUSH_DONE)
        launcher.launchLenient(player) {
            runQuestSection(null, dialogue, "Upon defeating the two H.A.M. members", speakers = speakers)
            invAddOrDrop(objRepo, AshObjs.mace)
            bushWarned -= player
            telejump(BUSH_EXIT)
        }
    }

    private suspend fun ProtectedAccess.bushTick(here: CoordGrid) {
        if (!inVillage(here)) {
            // Wiki: leaving the instance resets both snipers (and the crossbow).
            despawnSnipers(player)
            bushWarned -= player
            return
        }
        timer(AshTimers.tick, 1)
        if (spawns.active(player, ARCHER_KEY) == null && spawns.active(player, MAGE_KEY) == null) spawnSnipers()
        // Authored (the Wiki says "an arrow thuds into the ground"): the open square in front of
        // the tower; the box plays once per visit and pushes you back west.
        if (here.level == 0 && here.x in 2441..2452 && here.z in 5420..5426 && bushWarned.add(player)) {
            runQuestSection(null, dialogue, "Walking into the centre of the village")
            telejump(CoordGrid(2438, here.z, 0))
        }
    }

    // --- The H.A.M. base (stage 9) ---------------------------------------------------------------

    private suspend fun ProtectedAccess.enterBase() {
        telejump(BASE_START)
        despawnSneak(player)
        sneaks[player] = Sneak()
        spawns.spawn(player, MOSSFISTS_KEY, AshNpcs.mossfists, BASE_START.translate(1, 0), LIFETIME).follow(player)
        spawns.spawn(player, SLIMETOES_KEY, AshNpcs.slimetoes, BASE_START.translate(-1, 0), LIFETIME).follow(player)
        // Wiki: a guard sees the goblins and runs off for reinforcements.
        val scout = spawns.spawn(player, scoutKey(), AshNpcs.guard, BASE_START.translate(0, -3), LIFETIME)
        runQuestSection(scout, dialogue, "The under-underground", speakers = speakers)
        scout.walk(ROUTE.first())
        timer(AshTimers.tick, 1)
    }

    private fun Npc.follow(player: Player): Npc {
        mode = NpcMode.PlayerFollow
        facePlayer(player)
        return this
    }

    private fun Npc.hold() {
        resetMovement()
        mode = NpcMode.None
    }

    private fun despawnSneak(player: Player) {
        for (key in listOf(MOSSFISTS_KEY, SLIMETOES_KEY, scoutKey()) + GUARD_KEYS) spawns.despawn(player, key)
        sneaks.remove(player)
    }

    private suspend fun ProtectedAccess.talkSergeant(npc: Npc) {
        val sneak = sneaks[player] ?: return
        val key = if (npc.type.id == AshNpcs.mossfists.id) MOSSFISTS_KEY else SLIMETOES_KEY
        if (sneak.engaged.containsValue(key)) {
            runQuestSection(npc, dialogue, "Talking to either of the sergeants while they are fighting the guards", speakers = speakers)
            return
        }
        val free = listOf(MOSSFISTS_KEY, SLIMETOES_KEY).filter { it !in sneak.engaged.values }
        if (free.size == 2) {
            val hooks =
                SimpleQuestHooks(
                    options =
                        mapOf(
                            "Both of you follow me" to { setWaiting(sneak, free, false) },
                            "One of you wait here" to { setWaiting(sneak, listOf(key), true) },
                            "Both of you wait here" to { setWaiting(sneak, free, true) },
                        )
                )
            runQuestSection(npc, dialogue, "With both sergeants", hooks, speakers)
        } else {
            val hooks =
                SimpleQuestHooks(
                    options =
                        mapOf(
                            "Wait here" to { setWaiting(sneak, listOf(key), true) },
                            "Follow me" to { setWaiting(sneak, listOf(key), false) },
                        )
                )
            runQuestSection(npc, dialogue, "With one sergeant", hooks, speakers)
        }
    }

    private fun ProtectedAccess.setWaiting(sneak: Sneak, keys: List<String>, wait: Boolean) {
        for (key in keys) {
            val npc = spawns.active(player, key) ?: continue
            if (wait) {
                sneak.waiting += key
                npc.hold()
            } else {
                sneak.waiting -= key
                npc.follow(player)
            }
        }
    }

    private fun ProtectedAccess.hideAtCrate() {
        val sneak = sneaks[player] ?: return
        sneak.hidden = true
        mes("You hide behind the crate.") // Authored (not Wiki): Quest Helper's "hiding" varbit.
    }

    private suspend fun ProtectedAccess.sneakTick(here: CoordGrid) {
        val sneak = sneaks[player] ?: return
        if (!inBase(here)) {
            despawnSneak(player)
            return
        }
        timer(AshTimers.tick, 1)
        sneak.ticks++
        if (sneak.hidden && here != CRATE_HIDE) sneak.hidden = false
        when (sneak.phase) {
            Phase.ENTERED ->
                // Authored delay: the scout comes back with two guards (Wiki: "a few moments").
                if (sneak.ticks >= REINFORCEMENT_TICKS) {
                    spawns.despawn(player, scoutKey())
                    for (i in 0..1) spawns.spawn(player, GUARD_KEYS[i], AshNpcs.guard, ROUTE.first().translate(0, -i), LIFETIME)
                    sneak.phase = Phase.FIRST_PAIR
                }
            Phase.FIRST_PAIR -> {
                if (patrol(sneak, here, 0..1)) return
                if (sneak.engaged.keys.containsAll(GUARD_KEYS.subList(0, 2)) && here.z <= 5539 && here.x >= 2401) {
                    spawns.spawn(player, GUARD_KEYS[2], AshNpcs.guard, ROUTE.first(), LIFETIME)
                    sneak.phase = Phase.THIRD
                }
            }
            Phase.THIRD -> {
                if (patrol(sneak, here, 2..2)) return
                if (GUARD_KEYS[2] in sneak.engaged) {
                    spawns.spawn(player, GUARD_KEYS[3], AshNpcs.guard, LADDER_GUARD_POST, LIFETIME)
                    sneak.phase = Phase.LAST
                }
            }
            Phase.LAST -> lastGuard(sneak, here)
            Phase.DONE -> {}
        }
    }

    /**
     * Moves the patrol guards [range] along [ROUTE] towards the entrance. A guard that comes within
     * 2 tiles of a waiting sergeant fights him (and stays); one within 2 tiles of you while you're
     * neither in the side room nor behind the crate throws you out. Returns true when caught.
     */
    private suspend fun ProtectedAccess.patrol(sneak: Sneak, here: CoordGrid, range: IntRange): Boolean {
        for (i in range) {
            val key = GUARD_KEYS[i]
            val guard = spawns.active(player, key) ?: continue
            if (key in sneak.engaged) continue
            val sergeant = sneak.waiting.firstNotNullOfOrNull { k -> spawns.active(player, k)?.takeIf { it.coords.chebyshevDistance(guard.coords) <= 2 }?.let { k to it } }
            if (sergeant != null) {
                engage(sneak, key, guard, sergeant.first, sergeant.second)
                continue
            }
            val safe = inSideRoom(here) || (sneak.hidden && here == CRATE_HIDE)
            if (!safe && guard.coords.level == here.level && guard.coords.chebyshevDistance(here) <= 2) {
                caught("If the guards spot the player", guard)
                return true
            }
            var leg = sneak.leg.getOrDefault(key, 0)
            if (leg < ROUTE.size && guard.coords == ROUTE[leg]) sneak.leg[key] = ++leg
            if (leg >= ROUTE.size) {
                // Reached the entrance without meeting a sergeant: he goes back for more help.
                spawns.despawn(player, key)
                continue
            }
            if (guard.routeDestination.isEmpty()) guard.walk(ROUTE[leg])
        }
        return false
    }

    private fun ProtectedAccess.engage(sneak: Sneak, guardKey: String, guard: Npc, sergeantKey: String, sergeant: Npc) {
        sneak.engaged[guardKey] = sergeantKey
        guard.hold()
        sergeant.hold()
        guard.facePlayer(player)
        sergeant.say(GUARD_SHOUTS.first())
        val shout = dialogue.section("Guards engaging in combat with the sergeants").filterIsInstance<QuestDialogue.Node.Line>()
        if (shout.isNotEmpty()) guard.say(shout[sneak.engaged.size % shout.size].text)
    }

    private suspend fun ProtectedAccess.lastGuard(sneak: Sneak, here: CoordGrid) {
        val guard = spawns.active(player, GUARD_KEYS[3]) ?: return
        if (GUARD_KEYS[3] in sneak.engaged) return
        // Wiki: walk to the last guard with a sergeant following; he attacks the sergeant.
        val follower =
            listOf(MOSSFISTS_KEY, SLIMETOES_KEY)
                .filter { it !in sneak.waiting && it !in sneak.engaged.values }
                .firstNotNullOfOrNull { k -> spawns.active(player, k)?.takeIf { it.coords.chebyshevDistance(guard.coords) <= 3 }?.let { k to it } }
        if (follower != null) {
            engage(sneak, GUARD_KEYS[3], guard, follower.first, follower.second)
            sneak.phase = Phase.DONE
            return
        }
        if (guard.coords.chebyshevDistance(here) <= LAST_GUARD_SIGHT) caught("If the guard at the end spots the player", guard)
    }

    private suspend fun ProtectedAccess.caught(section: String, guard: Npc) {
        runQuestSection(guard, dialogue, section, speakers = speakers)
        despawnSneak(player)
        telejump(SWAMP_LADDER)
    }

    // --- Sigmund (stage 9 -> 10) and Zanik (10 -> 11) --------------------------------------------

    private suspend fun ProtectedAccess.climbToShowdown() {
        val sneak = sneaks[player]
        if (state() == SIGMUND_STAGE && sneak?.phase != Phase.DONE) {
            val guard = spawns.active(player, GUARD_KEYS[3])
            if (guard != null) {
                caught("If the guard at the end spots the player", guard)
            } else {
                // No sneak in progress (a relog or restart dropped it): start again from the swamp.
                despawnSneak(player)
                telejump(SWAMP_LADDER)
            }
            return
        }
        enterShowdown()
    }

    private suspend fun ProtectedAccess.enterShowdown() {
        despawnSneak(player)
        telejump(SHOWDOWN_START)
        if (state() != SIGMUND_STAGE) return
        runQuestSection(null, dialogue, "Climbing down to the railway", speakers = speakers)
        spawnSigmund()
    }

    private fun ProtectedAccess.spawnSigmund() {
        val sigmund = spawns.spawn(player, SIGMUND_KEY, AshNpcs.sigmund_showdown, SIGMUND_POST, LIFETIME, attack = true, onKilled = { sigmundBeaten(it) })
        sigmundPrayer.remove(sigmund)
        maceStripped.remove(sigmund)
        lastEnergy[player] = player.vars[varps.sa_energy]
        timer(AshTimers.tick, 1)
    }

    /** The style Sigmund blocks for this hit (damage 0), or null when it lands. */
    private fun sigmundHit(npc: Npc, type: HitType): HitType? {
        if (npc in maceStripped || type == HitType.Typeless) return null
        val praying = sigmundPrayer[npc]
        if (praying == type) return type
        // Wiki: he turns on the prayer against the style that just hit him.
        sigmundPrayer[npc] = type
        val (form, section) =
            when (type) {
                HitType.Melee -> AshNpcs.sigmund_melee to "If Sigmund is attacked with melee"
                HitType.Ranged -> AshNpcs.sigmund_ranged to "If Sigmund is attacked with Ranged"
                else -> AshNpcs.sigmund_magic to "If Sigmund is attacked with Magic"
            }
        npc.transmog(npcTypes[form], LIFETIME)
        firstLine(section)?.let { npc.say(it) }
        return null
    }

    private suspend fun ProtectedAccess.sigmundTick(here: CoordGrid) {
        val sigmund = spawns.active(player, SIGMUND_KEY)
        if (sigmund == null || !inShowdown(here)) {
            lastEnergy.remove(player)
            return
        }
        timer(AshTimers.tick, 1)
        val energy = player.vars[varps.sa_energy]
        val before = lastEnergy.put(player, energy) ?: energy
        // Wiki: the ancient mace's special strips his prayers for the rest of the fight, but only
        // once he is praying ("use it only after he starts using prayer").
        if (before - energy >= SPEC_SPENT && AshObjs.mace in player.worn && sigmundPrayer[sigmund] != null && maceStripped.add(sigmund)) {
            sigmund.transmog(npcTypes[AshNpcs.sigmund_noprayer], LIFETIME)
            firstLine("Attacking him with the ancient mace special")?.let { sigmund.say(it) }
        }
    }

    private fun sigmundBeaten(player: Player) {
        if (player.questState(quest) != SIGMUND_STAGE) return
        spawns.active(player, SIGMUND_KEY)?.let {
            sigmundPrayer.remove(it)
            maceStripped.remove(it)
        }
        player.setQuestState(quest, UNTIE)
        lastEnergy.remove(player)
        // Wiki: he teleports away; Zanik asks to be untied (the first lines of the section).
        launcher.launchLenient(player) { runSectionPart("Defeating Sigmund", 0 until UNTIE_SPLIT) }
    }

    private suspend fun ProtectedAccess.untieZanik() {
        if (state() == SIGMUND_STAGE && spawns.active(player, SIGMUND_KEY) == null) {
            // A relog or restart dropped the fight: Sigmund is back where he stood.
            spawnSigmund()
        }
        val sigmund = spawns.active(player, SIGMUND_KEY)
        if (state() == SIGMUND_STAGE && sigmund != null) {
            runQuestSection(sigmund, dialogue, "Attempting to untie Zanik during the fight", speakers = speakers)
            // Wiki: "you will be hit for around 10 Hitpoints of damage".
            player.queueHit(sigmund, 1, HitType.Melee, UNTIE_HIT)
            return
        }
        if (state() != UNTIE) return
        runSectionPart("Defeating Sigmund", UNTIE_SPLIT until Int.MAX_VALUE)
        completeQuest(quest)
        telejump(FINALE_EXIT)
    }

    private suspend fun ProtectedAccess.runSectionPart(section: String, nodes: IntRange) {
        val all = dialogue.section(section)
        val part = all.filterIndexed { i, _ -> i in nodes }
        if (part.isEmpty()) return
        startDialogue { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, part) }
    }

    private fun firstLine(section: String): String? =
        dialogue.section(section).filterIsInstance<QuestDialogue.Node.Line>().firstOrNull()?.text

    // --- The shared tick -------------------------------------------------------------------------

    private suspend fun ProtectedAccess.sceneTick() {
        val here = player.coords
        when (state()) {
            BUSH -> bushTick(here)
            SIGMUND_STAGE -> if (sneaks.containsKey(player)) sneakTick(here) else sigmundTick(here)
        }
    }

    private fun inVillage(c: CoordGrid): Boolean = c.x in 2434..2459 && c.z in 5409..5438

    private fun inBase(c: CoordGrid): Boolean = c.level == 0 && c.x in 2393..2414 && c.z in 5525..5560

    private fun inShowdown(c: CoordGrid): Boolean = c.level == 0 && c.x in 2532..2553 && c.z in 5509..5520

    /** Authored from the Wiki's route map: the side room off the corridor at 2400,5542. */
    private fun inSideRoom(c: CoordGrid): Boolean = c.level == 0 && c.x in 2399..2402 && c.z in 5541..5543

    private fun scoutKey(): String = "ash_scout"

    companion object {
        const val HAM_BUSH = "ham_bush"
        const val SWAMP_SNEAK = "swamp_sneak"
        const val SIGMUND = "sigmund"

        const val DIALOGUE = "another_slice_of_h_a_m"

        // Quest Helper stages.
        private const val BUSH = 6
        private const val BUSH_DONE = 7
        private const val SIGMUND_STAGE = 9
        private const val UNTIE = 10

        private const val LIFETIME = 3000
        private const val REINFORCEMENT_TICKS = 8 // Authored.
        private const val LAST_GUARD_SIGHT = 4 // Authored.
        private const val SPEC_SPENT = 250 // a special's cost, in tenths of a percent
        private const val UNTIE_HIT = 10
        private const val UNTIE_SPLIT = 2 // "Bah! ..." and Zanik's "Untie me" come before the untie.

        private const val ARCHER_KEY = "ash_ham_archer"
        private const val MAGE_KEY = "ash_ham_mage"
        private const val MOSSFISTS_KEY = "ash_mossfists"
        private const val SLIMETOES_KEY = "ash_slimetoes"
        private const val SIGMUND_KEY = "ash_sigmund"
        private val GUARD_KEYS = listOf("ash_guard_0", "ash_guard_1", "ash_guard_2", "ash_guard_3")
        private val GUARD_SHOUTS = listOf("Quick! Me keep human busy!")

        // Quest Helper points (the Wiki instances' static templates).
        private val BUSH_START = CoordGrid(2438, 5429, 0)
        private val MAGE_POST = CoordGrid(2447, 5417, 2)
        private val ARCHER_POST = CoordGrid(2445, 5417, 2) // Authored: beside the mage.
        private val WEAPON_SPOT = CoordGrid(2441, 5417, 2) // Authored: west of the ladder top (Wiki: "just to the west").
        private val BUSH_EXIT = CoordGrid(2957, 3507, 0) // Goblin Village, by the generals (Quest Helper 2957,3512).
        private val BASE_START = CoordGrid(2397, 5553, 0) // Wiki route map start.
        private val SWAMP_LADDER = CoordGrid(3170, 9569, 0) // Quest Helper: the base ladder at 3171,9568.
        private val CRATE_HIDE = CoordGrid(2408, 5537, 0) // Quest Helper crate 2408,5538, its south side.
        private val LADDER_GUARD_POST = CoordGrid(2412, 5529, 0) // Authored: by the ladder (Quest Helper 2413,5526).

        /** The guards' route, ladder end to entrance (the Wiki route map, reversed). */
        private val ROUTE =
            listOf(
                CoordGrid(2412, 5528, 0),
                CoordGrid(2412, 5536, 0),
                CoordGrid(2401, 5536, 0),
                CoordGrid(2397, 5538, 0),
                CoordGrid(2397, 5551, 0),
            )
        private val SHOWDOWN_START = CoordGrid(2537, 5512, 0) // Authored: inside the final room (Quest Helper zone).
        private val SIGMUND_POST = CoordGrid(2543, 5511, 0) // Quest Helper.
        private val FINALE_EXIT = CoordGrid(2696, 5277, 1) // Authored: the Dorgesh-Kaan station door (Quest Helper 2695,5277).
    }
}

internal object AshNpcs : NpcReferences() {
    val ham_archer = find("slice_ham_archer")
    val ham_mage = find("slice_ham_mage")
    val guard = find("slice_ham_guard")
    val mossfists = find("slice_sergeant_mossfists")
    val slimetoes = find("slice_sergeant_slimetoes")
    val sigmund_village = find("slice_sigmund_village")
    val sigmund_showdown = find("slice_sigmund_showdown")
    val sigmund_melee = find("slice_sigmund_melee")
    val sigmund_ranged = find("slice_sigmund_ranged")
    val sigmund_magic = find("slice_sigmund_magic")
    val sigmund_noprayer = find("slice_sigmund_noprayer")
    val zanik = find("slice_zanik_follower")
    val wartface = find("general_wartface_green")
    val bentnoze = find("general_bentnoze_red")
    val grubfoot = find("slice_cutscene_grubfoot")
    val sigmund_forms = listOf(sigmund_showdown, sigmund_melee, sigmund_ranged, sigmund_magic, sigmund_noprayer)
}

internal object AshLocs : LocReferences() {
    val stealth_crate = find("slice_stealth_crate_stacked")
    val laddertop = find("slice_laddertop")
    val zanik_tied = find("slice_zanik_tied_up")
}

internal object AshObjs : ObjReferences() {
    val mace = find("ancient_goblin_mace")
    val crossbow = find("crossbow")
    val bronze_bolts = find("bolt")
}

internal object AshTimers : TimerReferences() {
    /** Custom timer (65797): the ASH scenes' per-tick checks. */
    val tick = find("slice_tick")
}
