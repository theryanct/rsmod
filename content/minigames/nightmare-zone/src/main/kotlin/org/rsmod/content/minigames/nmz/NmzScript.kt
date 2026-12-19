package org.rsmod.content.minigames.nmz

import jakarta.inject.Inject
import org.rsmod.annotations.InternalApi
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.region.RegionRepository
import org.rsmod.api.repo.region.RegionTemplate
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.region.Region
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Nightmare Zone (OSRS Wiki: Nightmare Zone; Transcript:Dominic Onion), solo dreams.
 * - Dominic Onion sets up a dream (Talk-to's "Can I choose a dream?", or Dream): Practice (one
 *   unlocked boss, no points), Endurance (every unlocked boss in turn, Wiki table order) or Rumble
 *   (up to four unlocked bosses at once, endless), each normal or hard. Ryan's minigame rules: no
 *   fees (the Wiki's 1k-16k coffer charges are waived, as boss entry costs are).
 * - At least five of the listed quests must be complete (Wiki); a boss is unlocked by its quest.
 * - Drinking from the full lobby vial starts the dream in an instance of the arena map (the King
 *   Black Dragon's lair). Kills score the Wiki's "Points gained" (normal / hard), through the
 *   minigame points multiplier, capped at 1,048,575 a dream (the 20-bit current points).
 * - The dream ends on the arena vial (wake), a lost fight (death), a finished Endurance or
 *   Practice, logout or leaving the arena: the points are banked to nzone_rewardpoints exactly once,
 *   where the dream is removed. A login still marked in a dream banks the saved current points.
 * - Deaths are safe (no item loss: the death code drops nothing), but respawn in Lumbridge first;
 *   the player is then returned to the lobby.
 * Not built: group / spectator dreams, customisable rumbles, power-ups, the potion barrels and
 * their effects (overload, absorption), quest-specific boss mechanics (e.g. the dagannoth
 * mother's colours: her air form only).
 */
class NmzScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val regionRepo: RegionRepository,
    private val random: GameRandom,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    // persisted via nzone_in_dream + nzone_currentpoints: a login inside a dream banks and returns.
    private val dreams = HashMap<Int, DreamState>()
    /** Practice boss picked per player (the vial holds the mode; this the boss). */
    private val practiceBoss = HashMap<Int, NmzBoss>() // transient: a lost pick empties the vial on drink.

    private val typesByName: Map<String, UnpackedNpcType> by lazy {
        npcTypes.values.filter { it.internalName?.startsWith("nzone_") == true }.associateBy { it.internalName!! }
    }

    override fun ScriptContext.startup() {
        onOpNpc1(NmzNpcs.dominic) { talkToDominic(it.npc) }
        onOpNpc3(NmzNpcs.dominic) { dreamOp(it.npc) }
        onOpLoc1(NmzLocs.vial_full) { drink() }
        // Authored (not Wiki).
        onOpLoc1(NmzLocs.vial_empty) { mes("The vial is empty. Dominic Onion can prepare a dream for you.") }
        onOpLoc1(NmzLocs.arena_vial) { wake() }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onPlayerSoftTimer(NmzTimers.tick) { tick(player) }
        onPlayerLogout { loggedOut(player) }
        onPlayerLogin { loginCheck(player) }
    }

    /* Dominic Onion (Transcript:Dominic Onion) */

    private suspend fun ProtectedAccess.talkToDominic(npc: Npc) {
        startDialogue(npc) {
            if (vars[NmzVarBits.purchased] != 0) {
                chatNpc(neutral, "You haven't started that dream I created for you. Can I help you with something?")
            } else {
                chatNpc(neutral, "Welcome to the Nightmare Zone! Would you like me to create a dream for you?")
            }
            while (true) {
                val prepared = vars[NmzVarBits.purchased] != 0
                val choice =
                    choice5(
                        if (prepared) "I want to change my dream." else "Can I choose a dream?",
                        1,
                        "Who are you?",
                        2,
                        "What is this place?",
                        3,
                        "Can you tell me about the dreams?",
                        4,
                        "I'll come back another time.",
                        5,
                    )
                when (choice) {
                    1 -> {
                        if (prepared) {
                            chatPlayer(neutral, "I want to change my dream.")
                            emptyVial()
                            chatNpc(
                                neutral,
                                "Okay, I've emptied the vial. I have not taken any money from you for that dream, " +
                                    "since you never started it.",
                            )
                            continue
                        }
                        chatPlayer(quiz, "Can I choose a dream?")
                        chooseDream()
                        return@startDialogue
                    }
                    2 -> whoAreYou()
                    3 -> whatIsThisPlace()
                    4 -> aboutDreams()
                    else -> {
                        chatPlayer(neutral, "I'll come back another time.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /** Dream (op 3): straight to the dream menu, or offer to discard the prepared dream. */
    private suspend fun ProtectedAccess.dreamOp(npc: Npc) {
        startDialogue(npc) {
            if (vars[NmzVarBits.purchased] == 0) {
                chooseDream()
                return@startDialogue
            }
            chatNpc(neutral, "I've already created a dream for you. Do you want me to cancel it?")
            val cancel = choice2("Yes, please cancel it.", true, "No, don't cancel it.", false, title = "Discard the dream you set up?")
            if (cancel) {
                chatPlayer(neutral, "Yes, please cancel it.")
                emptyVial()
                chatNpc(
                    neutral,
                    "Okay, I've emptied the vial. I have not taken any money from you for that dream, since you " +
                        "never started it.",
                )
            } else {
                chatPlayer(neutral, "No, don't cancel it.")
                chatNpc(neutral, "Okay. Drink from the vial when you're ready to start the dream.")
            }
        }
    }

    private suspend fun Dialogue.chooseDream() {
        if (NmzBosses.questsDone(player) < NmzBosses.QUESTS_REQUIRED) {
            // Wiki: the chatbox line when the requirement is not met.
            access.mes("Your brain is insufficiently trained for Nightmare Zone.")
            return
        }
        chatNpc(
            neutral,
            "Certainly. You can practice for free, but the larger dreams require more skill to imbue the potions and " +
                "so there's a fee for those.",
        )
        val previous = Dream.of(vars[NmzVarBits.previous])
        val mode =
            if (previous != null && previous.mode != Mode.Practice) {
                choice4(
                    "Practice", Mode.Practice,
                    "Endurance", Mode.Endurance,
                    "Rumble", Mode.Rumble,
                    "Previous: ${previous.label}", null,
                    title = "Which dream would you like to experience?",
                )
            } else {
                choice3(
                    "Practice", Mode.Practice,
                    "Endurance", Mode.Endurance,
                    "Rumble", Mode.Rumble,
                    title = "Which dream would you like to experience?",
                )
            }
        val dream =
            if (mode == null) {
                checkNotNull(previous)
            } else {
                val hard = choice2("Normal", false, "Hard", true, title = "${mode.label} - choose a difficulty mode.")
                Dream(mode, hard)
            }
        if (dream.mode == Mode.Practice) {
            val boss = pickBoss() ?: return
            practiceBoss[player.uid.packed] = boss
        }
        VarPlayerIntMapSetter.set(player, NmzVarBits.purchased, dream.code)
        if (dream.mode == Mode.Rumble) {
            chatNpc(
                neutral,
                "I've prepared your dream. Step into the enclosure, invite up to 4 players to join you, then drink " +
                    "from the vial to begin.",
            )
        } else {
            chatNpc(neutral, "I've prepared your dream. Drink from the vial in the enclosure when you're ready to fight.")
        }
    }

    /** Practice's boss list (the cache's nzone_lists is replaced by a paged menu). */
    private suspend fun Dialogue.pickBoss(): NmzBoss? {
        val bosses = NmzBosses.unlocked(player)
        if (bosses.size <= 1) return bosses.firstOrNull()
        val title = "Choose a boss to practice against."
        var page = 0
        while (true) {
            val more = bosses.size > (page + 1) * 4
            val options = bosses.drop(page * 4).take(4).map<NmzBoss, Pair<String, NmzBoss?>> { it.name to it }.toMutableList()
            if (more) options += "More..." to null else if (page > 0) options += "Back to the start" to null
            val o = options
            val pick: NmzBoss? =
                when (o.size) {
                    1 -> o[0].second
                    2 -> choice2(o[0].first, o[0].second, o[1].first, o[1].second, title)
                    3 -> choice3(o[0].first, o[0].second, o[1].first, o[1].second, o[2].first, o[2].second, title)
                    4 ->
                        choice4(
                            o[0].first, o[0].second, o[1].first, o[1].second,
                            o[2].first, o[2].second, o[3].first, o[3].second, title,
                        )
                    else ->
                        choice5(
                            o[0].first, o[0].second, o[1].first, o[1].second, o[2].first, o[2].second,
                            o[3].first, o[3].second, o[4].first, o[4].second, title,
                        )
                }
            if (pick != null) return pick
            page = if (more) page + 1 else 0
        }
    }

    private fun ProtectedAccess.emptyVial() {
        VarPlayerIntMapSetter.set(player, NmzVarBits.purchased, 0)
        practiceBoss.remove(player.uid.packed)
    }

    private suspend fun Dialogue.whoAreYou() {
        chatPlayer(quiz, "Who are you?")
        chatNpc(neutral, "My name's Dominic Onion but you can call me Dom, or Mr Onion.")
        chatPlayer(quiz, "Mr Oni...Dom, how did you get that name?")
        chatNpc(
            neutral,
            "Well that's a long story...but I can tell you that it involved my parents, 3 blurberry specials, and a " +
                "chinchompa.",
        )
        chatPlayer(confused, "...and a chinchompa?")
        chatNpc(
            happy,
            "Oh yes, Nigel played a crucial role in the whole debacle. It's all very amusing now that I think back to " +
                "it.",
        )
        chatPlayer(neutral, "Right...")
        chatNpc(happy, "Good times...")
    }

    private suspend fun Dialogue.whatIsThisPlace() {
        chatPlayer(quiz, "What is this place?")
        chatNpc(happy, "This is the Nightmare Zone!")
        chatPlayer(confused, "Wwwwhat?!")
        chatNpc(neutral, "Don't worry, it's not as bad as it sounds...most of the time.")
        chatPlayer(neutral, "That's comforting.")
        for (line in PLACE_LINES) chatNpc(neutral, line)
    }

    private suspend fun Dialogue.aboutDreams() {
        chatPlayer(quiz, "Can you tell me about the dreams?")
        for (line in DREAM_LINES_1) chatNpc(neutral, line)
        chatPlayer(quiz, "Are all dreams the same or are there different options?")
        for (line in DREAM_LINES_2) chatNpc(neutral, line)
    }

    /* Dreams */

    internal enum class Mode(val label: String) {
        Practice("Practice"),
        Endurance("Endurance"),
        Rumble("Rumble"),
    }

    /** The vial's dream: [code] in nzone_purchaseddream / nzone_previousdream (1-6). */
    internal data class Dream(val mode: Mode, val hard: Boolean) {
        val code: Int
            get() = mode.ordinal * 2 + (if (hard) 2 else 1)

        val label: String
            get() = "${mode.label} (${if (hard) "hard" else "normal"})"

        companion object {
            fun of(code: Int): Dream? {
                if (code !in 1..6) return null
                return Dream(Mode.entries[(code - 1) / 2], (code - 1) % 2 == 1)
            }
        }
    }

    private class Fight(val boss: NmzBoss, val phase: Int)

    private class DreamState(val region: Region, val dream: Dream, val bosses: List<NmzBoss>) {
        var points = 0
        var next = 0
        var vial: LocInfo? = null
        val fights = HashMap<Npc, Fight>()
        /** Bosses to raise: game ticks left, then spawn (a beat between kills). */
        val pending = ArrayList<Pair<Int, Fight>>()
        var endIn = -1

        fun at(static: CoordGrid): CoordGrid =
            region.southWest.translate(static.x - SW_X, static.z - SW_Z, static.level)

        fun inside(coords: CoordGrid): Boolean =
            coords.x in region.southWest.x..region.northEast.x && coords.z in region.southWest.z..region.northEast.z
    }

    private fun template(): RegionTemplate =
        RegionTemplate.create {
            for (x in 0 until 8) {
                for (z in 0 until 8) {
                    this[x, z, 0] = ZoneKey(SW_X / 8 + x, SW_Z / 8 + z, 0)
                }
            }
        }

    private fun ProtectedAccess.drink() {
        val dream = Dream.of(vars[NmzVarBits.purchased]) ?: return
        // A dream the player is no longer in (its loop stopped): end and bank it first.
        dreams[player.uid.packed]?.let { if (!it.inside(player.coords)) endDream(player) }
        if (dreams.containsKey(player.uid.packed)) return
        val bosses =
            when (dream.mode) {
                Mode.Practice -> listOfNotNull(practiceBoss[player.uid.packed])
                else -> NmzBosses.unlocked(player)
            }
        if (bosses.isEmpty()) {
            emptyVial()
            return
        }
        val region = regionRepo.add(template())
        if (region == null) {
            // Authored (not Wiki).
            mes("Dominic can't conjure a dream right now. Try again in a few seconds.")
            return
        }
        val state = DreamState(region, dream, bosses)
        dreams[player.uid.packed] = state
        VarPlayerIntMapSetter.set(player, NmzVarBits.purchased, 0)
        VarPlayerIntMapSetter.set(player, NmzVarBits.previous, dream.code)
        VarPlayerIntMapSetter.set(player, NmzVarBits.current_points, 0)
        VarPlayerIntMapSetter.set(player, NmzVarps.in_dream, 1)
        state.vial =
            runCatching {
                    locRepo.add(state.at(ARENA_VIAL), NmzLocs.arena_vial, Int.MAX_VALUE, LocAngle.West, LocShape.CentrepieceStraight)
                }
                .getOrNull()
        telejump(state.at(ARRIVAL))
        ifOpenOverlay(NmzInterfaces.game)
        // Authored (not Wiki).
        mes("You drink the dream potion and fall into a deep sleep...")
        when (dream.mode) {
            Mode.Rumble -> repeat(RUMBLE_MAX) { state.pending += SPAWN_DELAY + it to Fight(randomBoss(state), 0) }
            else -> state.pending += SPAWN_DELAY to Fight(bosses[0], 0)
        }
        state.next = 1
        player.softTimer(NmzTimers.tick, LOOP_TICKS)
    }

    private fun randomBoss(state: DreamState): NmzBoss = state.bosses[random.of(0, state.bosses.lastIndex)]

    private fun spawn(player: Player, state: DreamState, fight: Fight) {
        val type = typesByName[fight.boss.npcName(fight.phase, state.dream.hard)] ?: return
        val tile = state.at(SPAWNS[random.of(0, SPAWNS.lastIndex)])
        val npc = Npc(type, tile)
        npcRepo.add(npc, NPC_LIFETIME)
        state.fights[npc] = fight
        npc.opPlayer2(player, aiInteractions)
    }

    private fun killed(npc: Npc, hero: Player) {
        val state = dreams[hero.uid.packed] ?: return
        val fight = state.fights.remove(npc) ?: return
        if (fight.phase < fight.boss.phases.lastIndex) {
            // The next phase rises where the last fell.
            val next = Fight(fight.boss, fight.phase + 1)
            val type = typesByName[next.boss.npcName(next.phase, state.dream.hard)] ?: return
            val raised = Npc(type, npc.coords)
            npcRepo.add(raised, NPC_LIFETIME)
            state.fights[raised] = next
            raised.opPlayer2(hero, aiInteractions)
            return
        }
        if (state.dream.mode != Mode.Practice) {
            state.points = (state.points + hero.minigamePoints(fight.boss.points(state.dream.hard))).coerceAtMost(POINTS_CAP)
            VarPlayerIntMapSetter.set(hero, NmzVarBits.current_points, state.points)
        }
        when (state.dream.mode) {
            Mode.Practice -> state.endIn = END_DELAY
            Mode.Endurance -> {
                val boss = state.bosses.getOrNull(state.next++)
                if (boss == null) state.endIn = END_DELAY else state.pending += SPAWN_DELAY to Fight(boss, 0)
            }
            Mode.Rumble -> state.pending += SPAWN_DELAY to Fight(randomBoss(state), 0)
        }
    }

    private fun tick(player: Player) {
        val state = dreams[player.uid.packed]
        if (state == null) {
            player.clearSoftTimer(NmzTimers.tick)
            return
        }
        if (!state.inside(player.coords)) {
            leftArena(player)
            return
        }
        if (state.endIn >= 0) {
            // Dying: the wake-up would cut the death short. The respawn ends the dream ([leftArena]).
            if (player.hitpoints <= 0) return
            state.endIn -= LOOP_TICKS
            if (state.endIn < 0) wakeUp(player, won = true)
            return
        }
        val due = state.pending.filter { it.first <= LOOP_TICKS }
        state.pending.removeAll(due.toSet())
        for (i in state.pending.indices) state.pending[i] = state.pending[i].first - LOOP_TICKS to state.pending[i].second
        for ((_, fight) in due) spawn(player, state, fight)
    }

    /* Leaving */

    /**
     * Ends the dream: despawns it and banks its points. The only place a dream is removed, so
     * points are banked exactly once whichever way it ended.
     */
    @OptIn(InternalApi::class)
    private fun endDream(player: Player): Int? {
        val state = dreams.remove(player.uid.packed) ?: return null
        for (npc in state.fights.keys.toList()) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
        state.fights.clear()
        state.vial?.let { runCatching { locRepo.del(it, Int.MAX_VALUE) } }
        player.clearSoftTimer(NmzTimers.tick)
        bank(player, state.points)
        launcher.launchLenient(player) { ifCloseSub(NmzInterfaces.game) }
        return state.points
    }

    private fun bank(player: Player, points: Int) {
        if (points > 0) {
            val total = (player.vars[NmzVarps.reward_points].toLong() + points).coerceAtMost(Int.MAX_VALUE.toLong())
            VarPlayerIntMapSetter.set(player, NmzVarps.reward_points, total.toInt())
        }
        VarPlayerIntMapSetter.set(player, NmzVarBits.current_points, 0)
        VarPlayerIntMapSetter.set(player, NmzVarps.in_dream, 0)
    }

    private fun ProtectedAccess.wake() {
        if (!dreams.containsKey(player.uid.packed)) return
        wakeUp(player, won = false)
    }

    @OptIn(InternalApi::class)
    private fun wakeUp(player: Player, won: Boolean) {
        val points = endDream(player) ?: return
        launcher.launchLenient(player) {
            telejump(LOBBY)
            // Authored (not Wiki).
            mes(if (won) "You have defeated every adversary in your dream, and wake up." else "You wake up.")
            if (points > 0) mes("You earned $points Nightmare Zone points. You now have ${vars[NmzVarps.reward_points]}.")
        }
    }

    /** Died (Lumbridge respawn) or otherwise left the arena: end the dream, back to the lobby. */
    @OptIn(InternalApi::class)
    private fun leftArena(player: Player) {
        val points = endDream(player) ?: return
        val died = player.coords.chebyshev(DEATH_RESPAWN) <= 4
        launcher.launchLenient(player) {
            if (died) telejump(LOBBY)
            // Authored (not Wiki).
            mes("You wake up from your dream.")
            if (points > 0) mes("You earned $points Nightmare Zone points. You now have ${vars[NmzVarps.reward_points]}.")
        }
    }

    private fun loggedOut(player: Player) {
        val inDream = dreams.containsKey(player.uid.packed)
        endDream(player)
        practiceBoss.remove(player.uid.packed)
        if (inDream && RegionRegistry.inWorkingArea(player.coords)) player.coords = LOBBY
    }

    /** A save taken mid-dream (then a crash): bank its saved points, back to the lobby. */
    private fun loginCheck(player: Player) {
        if (player.vars[NmzVarps.in_dream] == 0) return
        endDream(player)
        bank(player, player.vars[NmzVarBits.current_points])
        if (RegionRegistry.inWorkingArea(player.coords)) PathingEntityCommon.teleport(player, collision, LOBBY)
    }

    private fun CoordGrid.chebyshev(other: CoordGrid): Int =
        if (level != other.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

    internal companion object {
        /** The arena map (King Black Dragon's lair, map square 35_73). */
        const val SW_X = 2240
        const val SW_Z = 4672
        val ARRIVAL = CoordGrid(2272, 4688, 0)
        val ARENA_VIAL = CoordGrid(2270, 4686, 0)
        val SPAWNS =
            listOf(
                CoordGrid(2266, 4698, 0),
                CoordGrid(2272, 4700, 0),
                CoordGrid(2278, 4698, 0),
                CoordGrid(2268, 4693, 0),
                CoordGrid(2276, 4693, 0),
            )
        /** Outside the enclosure, by Dominic. */
        val LOBBY = CoordGrid(2608, 3113, 0)
        /** PlayerDeath's respawn (Lumbridge). */
        val DEATH_RESPAWN = CoordGrid(3221, 3218, 0)
        const val LOOP_TICKS = 2
        const val SPAWN_DELAY = 4
        const val END_DELAY = 4
        const val RUMBLE_MAX = 4
        const val POINTS_CAP = 1_048_575
        const val NPC_LIFETIME = Int.MAX_VALUE

        val PLACE_LINES =
            listOf(
                "Truth be told, that name wasn't my first choice, it's what the local folk have been calling it and so " +
                    "it sort of stuck.",
                "My original plan came to me in a vivid dream when I was younger you see, I saw myself running a " +
                    "successful business from a great structure in a strange land.",
                "Well, I say strange, but I'd never left Lunar Isle at the time and this place was very hot and dry, " +
                    "unlike anything I'd seen before.",
                "When I told my father about the dream he laughed and said I should become a banker like him and his " +
                    "father before him but in that moment I knew that it wasn't the life for me.",
                "I had to find out what this dream meant and if it was a vision of the future or not.",
                "Growing up, I studied hard to find out more about magic, especially oneiromancy and the interpretation " +
                    "of dreams.",
                "Having learned as much as I could on Lunar Isle I set out to find and learn from other great wizards " +
                    "I'd heard of in stories as a child.",
                "I set off to travel the world, discovering more about dreams to enable me to understand the dream I'd " +
                    "had as a child.",
                "I needed to know what this dream meant and if it was truly a vision of the future.",
                "If so I knew I had to try and find this location and build the huge tower I saw.",
                "I was going to call it 'Dom Onion's Tower', but I've not found this strange place or gathered enough " +
                    "money to build it just yet.",
                "That's why I've setup this small business venture in the mean time selling dreams to people. I just " +
                    "need a big enough crowd to kickstart my business.",
                "It's all part of my five year plan, and who knows, perhaps my dream will come true; I'll discover this " +
                    "place and build Dom Onion's Tower!",
            )

        val DREAM_LINES_1 =
            listOf(
                "Certainly. I can delve into your memories and search for the key events that have affected you on " +
                    "your adventures.",
                "I then take the essence of these memories and put that in the vial you see on the plinth.",
                "I imbue a bit of magic, then give the vial a bit of a shake, and when you drink it you'll be able to " +
                    "re-live an encounter close to the original.",
                "Don't worry though, when you're in a dream, you're perfectly safe even if it does seem very real.",
                "If you sucessfully overcome the dream or die trying, you'll leave the dream state and return to " +
                    "normal with your grey matter and appendages intact.",
            )

        val DREAM_LINES_2 =
            listOf(
                "Oh no, they can vary wildly! You can choose from one of three main options.",
                "Firstly, I can create a one-on-one encounter with an adversary you've defeated in your adventures. " +
                    "People like to practice in these dreams.",
                "Then there's a sort of Endurance dream, where you face enemies in encounter after encounter, and try " +
                    "to survive to the end.",
                "Finally here's one other option you get, and that's how difficult the encounters are. As well as the " +
                    "normal dreams, the bravest adventurers can choose a harder version*.",
            )
    }
}
