package org.rsmod.content.areas.misc.warriorsguild

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.player.back
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.CoreRandom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Warriors' Guild cyclops room on the top floor (rsmod-backlog#1455 part B): its door,
 * Kamfreena, the tokens it costs and the defenders its cyclopes drop. Wiki pages "Warriors' Guild"
 * (Cyclopes), "Defender", "Warrior guild token", "Attack cape" and "Transcript:Kamfreena".
 *
 * - The door (`warguild_door_armour_l`/`_r`, the same loc types as the animation room's door on the
 *   ground floor, which this script also passes the player through) lets in a player who carries at
 *   least 100 tokens, or wears an Attack cape or max cape. "Ten tokens are spent upon entering the
 *   room, and another ten every minute inside. If the player runs out of tokens, they have a minute
 *   left before being teleported outside of the room." The cape: no tokens; taken off inside, "they
 *   will be pulled out of the area once out of combat" (Wiki "Attack cape").
 * - The defender that can drop (1/50) is the one after the best the player has when they go in
 *   ([Defenders.bestOwned]: carried, worn or banked), at most rune. It is fixed for the visit:
 *   "Every time the player obtains a defender, they have to leave the room, and then re-enter."
 * - Cyclopes take melee hits only ("Cyclopes must be fought in melee combat").
 * - The visit is not saved. A player who logs in inside pays the minute at once, or is moved out with
 *   the "time is up" line (the manager's call, 12-28: the Wiki is silent), unless they wear the cape.
 *
 * Ours (authored, not Wiki): the refusal when a player carries fewer than 100 tokens, and the message
 * when tokens crumble. The Wiki gives neither text.
 */
class CyclopsRoom
@Inject
constructor(
    private val objRepo: ObjRepository,
    private val playerDeath: PlayerDeath,
    @CoreRandom private val random: GameRandom,
) : PluginScript() {
    /** Players inside, admitted at the door (or re-admitted at login). Not saved. */
    private val visits = WeakHashMap<Player, Visit>()

    private class Visit(val tier: Int, var free: Boolean) {
        /** Out of tokens: the Wiki's last minute before being moved out. */
        var timeUp: Boolean = false

        /** The cape came off: out as soon as the player is out of combat. */
        var capeOff: Boolean = false
    }

    override fun ScriptContext.startup() {
        onOpLoc1(WarriorsGuildLocs.door_l) { door(it.loc) }
        onOpLoc1(WarriorsGuildLocs.door_r) { door(it.loc) }
        onPlayerTimer(WarriorsGuildTimers.cyclops) { tick() }
        onPlayerLogin { if (TopFloor.contains(player.coords)) player.timer(WarriorsGuildTimers.cyclops, 1) }
        playerDeath.registerReset { player -> leave(player) }
        onEvent<HeldEquipEvents.WearposChange> { capeChanged(player) }
        onEvent<NpcKilledEvent> { onKill(npc, hero) }
        for (cyclops in WarriorsGuildNpcs.cyclopes) {
            onModifyNpcHit(cyclops) { if (hit.type != HitType.Melee) hit.damage = 0 }
        }
        onOpNpc1(WarriorsGuildNpcs.kamfreena) { startDialogue(it.npc) { kamfreena() } }
        onOpNpc3(WarriorsGuildNpcs.kamfreena) {
            startDialogue(it.npc) {
                chatPlayer(quiz, "May I claim my tokens please?")
                claimTokens()
            }
        }
        onOpNpcU(WarriorsGuildNpcs.kamfreena) { startDialogue(it.npc) { shown(it.objType) } }
        onAiTimer(WarriorsGuildNpcs.kamfreena) { npc.say(OVERHEADS[random.of(0, OVERHEADS.lastIndex)]) }
    }

    // --- the door ---

    private suspend fun ProtectedAccess.door(door: BoundLocInfo) {
        val inside = door.coords
        val outside = beyond(door)
        val entering = player.coords != inside && !onDoorSide(player.coords, door)
        if (door.coords.level != TopFloor.LEVEL || !entering) {
            delay(1)
            telejump(if (entering) inside else outside)
            if (door.coords.level == TopFloor.LEVEL) leave(player)
            return
        }
        val free = wearsFreeCape(player)
        if (!free && tokens(player) < ENTRY_TOKENS) {
            // Authored (not Wiki): the Wiki names the rule but no message.
            mes("You need at least $ENTRY_TOKENS Warrior guild tokens to enter.")
            return
        }
        val owned = Defenders.bestOwned(player)
        val earned = player.vars[WarriorsGuildVarBits.defenderEarned]
        startDialogue { kamfreenaAtDoor(owned, earned) }
        if (!free) {
            if (invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE).failure) return
            mes(CRUMBLE)
        }
        if (owned > earned) VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.defenderEarned, owned)
        delay(1)
        telejump(inside)
        visits[player] = Visit(Defenders.topFloorTier(owned), free)
        player.timer(WarriorsGuildTimers.cyclops, MINUTE_TICKS)
    }

    /** True when [coords] is on the door tile's side of the wall (judged against the wall line). */
    private fun onDoorSide(coords: CoordGrid, door: BoundLocInfo): Boolean =
        when (door.angle) {
            LocAngle.West -> coords.x >= door.coords.x
            LocAngle.North -> coords.z <= door.coords.z
            LocAngle.East -> coords.x <= door.coords.x
            LocAngle.South -> coords.z >= door.coords.z
        }

    /** The tile across the wall from the door's own tile. */
    private fun beyond(door: BoundLocInfo): CoordGrid =
        when (door.angle) {
            LocAngle.West -> door.coords.translateX(-1)
            LocAngle.North -> door.coords.translateZ(1)
            LocAngle.East -> door.coords.translateX(1)
            LocAngle.South -> door.coords.translateZ(-1)
        }

    // --- the visit ---

    private suspend fun ProtectedAccess.tick() {
        if (!TopFloor.contains(player.coords)) {
            leave(player)
            return
        }
        val visit = visits[player] ?: return resume()
        if (visit.capeOff) {
            if (inCombat(player)) return
            moveOut("You must keep your attack skillcape or max cape equipped to stay in the area.")
            return
        }
        if (visit.free) return
        if (visit.timeUp) {
            moveOut("Next time, please leave as soon as your time is up.")
            return
        }
        if (tokens(player) >= TOKENS_PER_MINUTE) {
            invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE)
            mes(CRUMBLE)
            return
        }
        visit.timeUp = true
        startDialogue { kamfreenaSays("Your time is up, please make your way to the exit.") }
    }

    /** Inside with no visit (a login): the cape, or pay the minute now, or out. */
    private suspend fun ProtectedAccess.resume() {
        val owned = Defenders.bestOwned(player)
        if (wearsFreeCape(player)) {
            admit(owned, free = true)
            return
        }
        if (tokens(player) >= TOKENS_PER_MINUTE) {
            invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE)
            mes(CRUMBLE)
            admit(owned, free = false)
            return
        }
        moveOut("Your time is up, please make your way to the exit.")
    }

    private fun ProtectedAccess.admit(owned: Int, free: Boolean) {
        visits[player] = Visit(Defenders.topFloorTier(owned), free)
        player.timer(WarriorsGuildTimers.cyclops, MINUTE_TICKS)
    }

    private suspend fun ProtectedAccess.moveOut(line: String) {
        leave(player)
        telejump(TopFloor.EXIT)
        startDialogue { kamfreenaSays(line) }
    }

    private fun leave(player: Player) {
        visits.remove(player)
        player.clearTimer(WarriorsGuildTimers.cyclops)
    }

    private fun capeChanged(player: Player) {
        val visit = visits[player] ?: return
        if (!visit.free || wearsFreeCape(player)) return
        visit.capeOff = true
        player.timer(WarriorsGuildTimers.cyclops, 1)
    }

    private fun tokens(player: Player): Int =
        player.inv.objs.sumOf { if (it?.id == WarriorsGuildObjs.tokens.id) it.count else 0 }

    private fun wearsFreeCape(player: Player): Boolean {
        val cape = player.back ?: return false
        return WarriorsGuildObjs.freeCapes.any { it.id == cape.id }
    }

    /** "Once out of combat": no hit given or taken within the active-combat delay. */
    private fun inCombat(player: Player): Boolean =
        player.vars[varps.lastcombat] + constants.combat_activecombat_delay > player.currentMapClock

    // --- drops ---

    private fun onKill(npc: Npc, hero: Player) {
        if (WarriorsGuildNpcs.cyclopes.none { it.id == npc.id }) return
        val visit = visits[hero] ?: return
        if (random.of(1, DEFENDER_CHANCE) != 1) return
        val duration = hero.lootDropDuration ?: constants.lootdrop_duration
        objRepo.add(Defenders.obj(visit.tier), npc.coords, duration, hero)
    }

    // --- Kamfreena ---

    private suspend fun Dialogue.kamfreenaSays(text: String) {
        chatNpcSpecific("Kamfreena", WarriorsGuildNpcs.kamfreena, neutral, text)
    }

    private suspend fun Dialogue.kamfreenaAtDoor(owned: Int, earned: Int) {
        when {
            owned == Defenders.NONE && earned == Defenders.NONE -> {
                kamfreenaSays("Well, since you haven't shown me a defender to prove your prowess as a warrior,")
                kamfreenaSays(
                    "I'll release some cyclopes which might drop bronze defenders for you to start off with, unless " +
                        "you show me another. Have fun in there."
                )
            }
            owned == Defenders.NONE -> {
                kamfreenaSays("I remember you....")
                kamfreenaSays("You don't have the defender you earned last time.")
                chatPlayer(sad, "Err... no, don't have it on me. I kind of... lost it.")
                kamfreenaSays(
                    "Sorry, but as you've lost any that you earned before I can only let you in to kill the " +
                        "cyclopes that drop the bronze defenders. Go on in when you're ready."
                )
            }
            owned == Defenders.DRAGON -> {
                kamfreenaSays(
                    "I see you have one of the dragon defenders already! Well done, but you can only get more " +
                        "dragon defenders from the basement."
                )
                kamfreenaSays(
                    "If you'd rather stay up here, I've released the cyclopes that can drop rune defenders. Enter " +
                        "when you're ready."
                )
            }
            owned == Defenders.RUNE -> {
                kamfreenaSays("Ahh I see that you have one of the rune defenders already! Well done.")
                kamfreenaSays(
                    "You should speak to my apprentice Lorelai in the basement and test yourself against even " +
                        "stronger Cyclopes!"
                )
                kamfreenaSays(
                    "The Cyclopes up here will continue to have a chance of dropping rune defenders. Have fun in " +
                        "there."
                )
            }
            else -> {
                kamfreenaSays("Ahh I see that you have one of the defenders already! Well done.")
                kamfreenaSays("I'll release some cyclopes which might drop the next defender for you. Have fun in there.")
            }
        }
    }

    private suspend fun Dialogue.kamfreena() {
        chatNpc(
            neutral,
            "Why hello there! I'm Kamfreena. Like the look of my pets? I think they're eyeing you up.",
        )
        chatPlayer(laugh, "That was a really bad pun.")
        chatNpc(
            sad,
            "Sorry... I don't get to see the rest of the guild much, stuck up here. The Cyclopes don't talk " +
                "much you see.",
        )
        chatPlayer(quiz, "Shouldn't that be cyclopses?")
        chatNpc(neutral, "Nope! Cyclopes is the plural of cyclops. One cyclops, many cyclopes.")
        chatPlayer(neutral, "Oh, right, thanks.")
        kamfreenaOptions()
    }

    private suspend fun Dialogue.kamfreenaOptions() {
        val topic =
            choice4(
                "Where are they from?",
                Topic.From,
                "How did they get here?",
                Topic.How,
                "Why are they here?",
                Topic.Why,
                "Bye!",
                Topic.Bye,
            )
        when (topic) {
            Topic.From -> {
                chatPlayer(quiz, "Where are they from?")
                chatNpc(neutral, "They're from the far east lands.")
                kamfreenaOptions()
            }
            Topic.How -> {
                chatPlayer(quiz, "How did they get here?")
                chatNpc(
                    neutral,
                    "Ahh.. our guildmaster, Harrallak, went on an expedition there. He brought them back with him.",
                )
                kamfreenaOptions()
            }
            Topic.Why -> {
                why()
                kamfreenaOptions()
            }
            Topic.Bye -> {
                chatPlayer(neutral, "Bye!")
                chatNpc(happy, "See you back here soon I hope!")
            }
        }
    }

    private suspend fun Dialogue.why() {
        chatPlayer(quiz, "Why are they here?")
        chatNpc(neutral, "For the warriors to train on of course! They also drop a rather nice blade.")
        chatPlayer(quiz, "Oh? What would that be?")
        chatNpc(neutral, "Defenders.")
        chatPlayer(confused, "Err what are they?")
        chatNpc(neutral, "It's a blade you can defend with using your shield hand, like I have.")
        chatPlayer(happy, "Wow!")
        chatNpc(
            neutral,
            "For every 10 tokens you collect around the guild, you can spend one minute in with my pets. As you " +
                "get defenders you can show them to me to earn even better ones... but remember if you lose " +
                "them you'll have",
        )
        chatNpc(neutral, "to start at bronze again. I'd advise keeping a spare in your bank.")
        chatPlayer(happy, "Okay!")
        chatNpc(neutral, "Oh, by the way, you'll need to earn 100 tokens before I'll let you in!")
        chatPlayer(neutral, "Right, I'd better go play some games then!")
    }

    /**
     * Part B drops no owed tokens (they come with the rooms that earn them, part C): the Wiki's "not
     * earned" branch.
     */
    private suspend fun Dialogue.claimTokens() {
        chatNpc(
            neutral,
            "I'm afraid you have not earned any tokens yet. Try some of the activities around the guild to earn " +
                "some.",
        )
        chatPlayer(neutral, "Ok, I'll go see what I can find.")
    }

    private suspend fun Dialogue.shown(obj: UnpackedObjType) {
        val tier = Defenders.tierOf(obj.id)
        if (tier == Defenders.NONE) {
            chatNpc(neutral, "I don't need that.")
            return
        }
        // Her transcript's own wording, "a Iron" included.
        val article = if (tier == ADAMANT) "an" else "a"
        chatPlayer(happy, "I have $article ${METAL_NAMES[tier - 1]} defender, please let me in to kill some more Cyclopes!")
        for (line in SHOWN[tier - 1]) chatNpc(happy, line)
    }

    private enum class Topic {
        From,
        How,
        Why,
        Bye,
    }

    companion object {
        const val ENTRY_TOKENS: Int = 100
        const val TOKENS_PER_MINUTE: Int = 10
        const val MINUTE_TICKS: Int = 100
        const val DEFENDER_CHANCE: Int = 50
        private const val ADAMANT: Int = 6

        private val METAL_NAMES: List<String> =
            listOf("Bronze", "Iron", "Steel", "Black", "Mithril", "Adamant", "Rune", "Dragon")

        /** Authored (not Wiki): the Wiki says tokens "crumble away" but gives no message. */
        const val CRUMBLE: String = "Ten of your tokens crumble away."

        /** Kamfreena's answer when shown each defender, bronze to dragon (her transcript). */
        private val SHOWN: List<List<String>> =
            listOf(
                listOf("Bronze eh? The next cyclopes are ready, toddle in when you're ready."),
                listOf("Wow, iron eh? The next cyclopes are ready, toddle in when you're ready."),
                listOf("Strong as steel eh? The next cyclopes are ready, toddle in when you're ready."),
                listOf(
                    "Black, hmmm, about half way to Rune then! Keep going! Cyclopes have been released. Enter " +
                        "when you're ready."
                ),
                listOf(
                    "Mithril? Getting good at this aren't you! Okay, I've released those cyclopes that sometimes " +
                        "drop adamant defenders. Enter when you're ready."
                ),
                listOf(
                    "An adamant defender eh? Trying for the Rune defender I'm betting. Okay, I've released those " +
                        "cyclopes. Enter when you're ready."
                ),
                listOf(
                    "Well done, you truly are a brilliant warrior! You should speak to my apprentice Lorelai in " +
                        "the basement for an additional challenge.",
                    "If you'd rather stay up here, I've released the cyclopes. Enter when you're ready.",
                ),
                listOf(
                    "Well done! You can only get more Dragon defenders from the basement.",
                    "If you'd rather stay up here, I've released the cyclopes that can drop rune defenders. Enter " +
                        "when you're ready.",
                ),
            )

        /** Wiki "Transcript:Kamfreena", overheads: one at random every 50 ticks. */
        val OVERHEADS: List<String> =
            listOf(
                "Life isn't fair, that doesn't mean you can't win.",
                "Be master of your mind rather than mastered by your mind.",
                "A reflection on a pool of water does not reveal its depth.",
                "When you aim for perfection, you discover it's a moving target.",
                "He who speaks in anger makes his anger heard, but his words forgotten.",
                "Patience and persistence can bring down the tallest trees.",
            )
    }
}

/**
 * The cyclops room's floor: the top floor of the guild (level 2) less the stair landing west of the
 * door, read from the cache map (the landing's walls run along x 2847 and z 3542; the door is at
 * 2847,3540-3541 with its wall on the west edge).
 */
object TopFloor {
    const val LEVEL: Int = 2

    /** The landing tile outside the door (the door's wall is on its west edge). */
    val EXIT: CoordGrid = CoordGrid(2846, 3540, LEVEL)

    fun contains(coords: CoordGrid): Boolean {
        if (coords.level != LEVEL || coords.x !in 2838..2876 || coords.z !in 3534..3556) return false
        return !(coords.x <= 2846 && coords.z <= 3542)
    }
}
