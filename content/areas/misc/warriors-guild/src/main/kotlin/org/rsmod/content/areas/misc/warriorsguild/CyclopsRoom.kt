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
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Warriors' Guild cyclops rooms (rsmod-backlog#1455 part B): the top floor's (Kamfreena) and the
 * basement's (Lorelai), their doors, the tokens they cost and the defenders their cyclopes drop. Wiki
 * pages "Warriors' Guild" (Cyclopes), "Defender", "Warrior guild token", "Attack cape",
 * "Transcript:Kamfreena" and "Transcript:Lorelai".
 *
 * - A door lets in a player who carries at least 100 tokens, or wears an Attack cape or max cape.
 *   "Ten tokens are spent upon entering the room, and another ten every minute inside. If the player
 *   runs out of tokens, they have a minute left before being teleported outside of the room." The
 *   cape: no tokens; taken off inside, "they will be pulled out of the area once out of combat" (Wiki
 *   "Attack cape"). Going out always works.
 * - The top floor's door (`warguild_door_armour_l`/`_r`) is the same two loc types as the animation
 *   room's door on the ground floor: there this script passes the player through either way.
 * - Top floor: the defender that can drop (1/50) is the one after the best the player has when they
 *   go in ([Defenders.bestOwned]: carried, worn or banked), at most rune, fixed for the visit: "Every
 *   time the player obtains a defender, they have to leave the room, and then re-enter."
 * - Basement: Lorelai's door opens once she has seen a rune defender; its cyclopes drop the dragon
 *   defender (1/100).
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
    private val random: GameRandom,
) : PluginScript() {
    /** Players inside, admitted at a door (or re-admitted at login). Not saved. */
    private val visits = WeakHashMap<Player, Visit>()

    private class Visit(val room: Room, val tier: Int, val free: Boolean) {
        /** Out of tokens: the Wiki's last minute before being moved out. */
        var timeUp: Boolean = false

        /** The cape came off: out as soon as the player is out of combat. */
        var capeOff: Boolean = false
    }

    override fun ScriptContext.startup() {
        onOpLoc1(WarriorsGuildLocs.door_l) { topDoor(it.loc) }
        onOpLoc1(WarriorsGuildLocs.door_r) { topDoor(it.loc) }
        onOpLoc1(WarriorsGuildLocs.basement_door) { basementDoor(it.loc) }
        onPlayerTimer(WarriorsGuildTimers.cyclops) { tick() }
        onPlayerLogin { if (Room.at(player.coords) != null) player.timer(WarriorsGuildTimers.cyclops, 1) }
        playerDeath.registerReset { player -> leave(player) }
        onEvent<HeldEquipEvents.WearposChange> { capeChanged(player) }
        onEvent<NpcKilledEvent> { onKill(npc, hero) }
        for (cyclops in WarriorsGuildNpcs.cyclopes + WarriorsGuildNpcs.basementCyclopes) {
            onModifyNpcHit(cyclops) { if (hit.type != HitType.Melee) hit.damage = 0 }
        }

        onOpNpc1(WarriorsGuildNpcs.kamfreena) { startDialogue(it.npc) { kamfreena() } }
        onOpNpc3(WarriorsGuildNpcs.kamfreena) { startDialogue(it.npc) { claimTokens() } }
        onOpNpcU(WarriorsGuildNpcs.kamfreena) { startDialogue(it.npc) { shownKamfreena(it.objType) } }
        onAiTimer(WarriorsGuildNpcs.kamfreena) { npc.say(OVERHEADS[random.of(0, OVERHEADS.lastIndex)]) }

        onOpNpc1(WarriorsGuildNpcs.lorelai) { startDialogue(it.npc) { lorelai() } }
        onOpNpc3(WarriorsGuildNpcs.lorelai) { startDialogue(it.npc) { claimTokens() } }
        onOpNpcU(WarriorsGuildNpcs.lorelai, Defenders.obj(Defenders.RUNE)) { startDialogue(it.npc) { shownRune() } }
        onOpNpcU(WarriorsGuildNpcs.lorelai, Defenders.obj(Defenders.DRAGON)) { startDialogue(it.npc) { shownDragon() } }
        // The other forms (manager, 12-28): rune (t)/(l) as rune, dragon (t)/(l) as dragon. Avernic counts as
        // dragon but the Wiki has no line naming it, so she unlocks without the player's "Rune Defender" line.
        for ((form, tier) in WarriorsGuildObjs.defenderForms) {
            when {
                tier == Defenders.RUNE -> onOpNpcU(WarriorsGuildNpcs.lorelai, form) { startDialogue(it.npc) { shownRune() } }
                form.internalName?.startsWith("dragon_") == true ->
                    onOpNpcU(WarriorsGuildNpcs.lorelai, form) { startDialogue(it.npc) { shownDragon() } }
                tier == Defenders.DRAGON -> onOpNpcU(WarriorsGuildNpcs.lorelai, form) { startDialogue(it.npc) { shownAvernic() } }
            }
        }
        // Wiki "Transcript:Lorelai", Talk-to Rory: Lorelai answers.
        onOpNpc1(WarriorsGuildNpcs.rory) {
            startDialogue {
                Room.Basement.says(
                    this,
                    "Ahh I see you've met Rory. As a young Cyclops he's not ready for combat yet so he keeps me " +
                        "company.",
                )
            }
        }
    }

    // --- the doors ---

    /**
     * The top floor's door: its own tile is the room's side. On any other floor (the animation room's
     * door) it is a plain door.
     */
    private suspend fun ProtectedAccess.topDoor(door: BoundLocInfo) {
        val entering = player.coords != door.coords && !onDoorSide(player.coords, door)
        if (door.coords.level != Room.Top.level || !entering) {
            delay(1)
            telejump(if (entering) door.coords else beyond(door))
            if (door.coords.level == Room.Top.level) leave(player)
            return
        }
        val owned = Defenders.bestOwned(player)
        val free = wearsFreeCape(player)
        if (!mayEnter(free)) return
        // In first, then her words (the Wiki gives no order): a walk-away mid-talk can't undo the entry.
        if (!enter(Room.Top, Defenders.topFloorTier(owned), free, door.coords)) return
        val earned = player.vars[WarriorsGuildVarBits.defenderEarned]
        if (owned > earned) VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.defenderEarned, owned)
        startDialogue { kamfreenaAtDoor(owned, earned) }
    }

    /** Lorelai's door: its own tile is the antechamber's side (the wall is on its east edge). */
    private suspend fun ProtectedAccess.basementDoor(door: BoundLocInfo) {
        val inside = beyond(door)
        if (!onDoorSide(player.coords, door)) {
            delay(1)
            telejump(door.coords)
            leave(player)
            return
        }
        val unlocking = player.vars[WarriorsGuildVarBits.basementAccess] == 0
        if (unlocking) {
            if (carriedBest(player) < Defenders.RUNE) {
                startDialogue {
                    // Her line from "Can I fight them?" (the Wiki gives none for the door itself).
                    Room.Basement.says(
                        this,
                        "You'll need to display your skills as a Warrior before I can allow you to enter the room.",
                    )
                }
                return
            }
            VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.basementAccess, 1)
        }
        val free = wearsFreeCape(player)
        val entered = mayEnter(free) && enter(Room.Basement, Defenders.DRAGON, free, inside)
        // Her "I'll release some cyclops" only when the player goes in (the unlock is saved either way).
        if (!unlocking || !entered) return
        startDialogue {
            Room.Basement.says(
                this,
                "I see you have a worthy defender! I'll release some cyclops to help you get an upgrade. They " +
                    "are quite mean and strong though...",
            )
        }
    }

    /** At least 100 tokens carried, or the cape. */
    private fun ProtectedAccess.mayEnter(free: Boolean): Boolean {
        if (free || tokens(player) >= ENTRY_TOKENS) return true
        // Authored (not Wiki): the Wiki names the rule but no message.
        mes("You need at least $ENTRY_TOKENS Warrior guild tokens to enter.")
        return false
    }

    /** Takes the entry's 10 tokens (none with the cape), steps in and starts the visit's minute. */
    private suspend fun ProtectedAccess.enter(room: Room, tier: Int, free: Boolean, dest: CoordGrid): Boolean {
        if (!free) {
            if (invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE).failure) return false
            mes(CRUMBLE)
        }
        visits[player] = Visit(room, tier, free)
        player.timer(WarriorsGuildTimers.cyclops, MINUTE_TICKS)
        delay(1)
        telejump(dest)
        return true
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
        val visit = visits[player]
        val room = visit?.room ?: Room.at(player.coords)
        if (room == null || !room.contains(player.coords)) {
            leave(player)
            return
        }
        if (visit == null) {
            resume(room)
            return
        }
        if (visit.capeOff) {
            if (inCombat(player)) return
            moveOut(room, "You must keep your attack skillcape or max cape equipped to stay in the area.")
            return
        }
        if (visit.free) return
        if (visit.timeUp) {
            moveOut(room, "Next time, please leave as soon as your time is up.")
            return
        }
        if (tokens(player) >= TOKENS_PER_MINUTE) {
            invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE)
            mes(CRUMBLE)
            return
        }
        visit.timeUp = true
        startDialogue { room.says(this, "Your time is up, please make your way to the exit.") }
    }

    /**
     * Inside with no visit (a login): the cape, or pay the minute now, or out. The top floor's tier is from
     * the lower of the best owned now and the best owned at the last door ([WarriorsGuildVarBits.defenderEarned]),
     * so a defender got inside doesn't raise it without going out and back in. The basement needs Lorelai's
     * unlock: without it, out with no charge.
     */
    private suspend fun ProtectedAccess.resume(room: Room) {
        if (room == Room.Basement && player.vars[WarriorsGuildVarBits.basementAccess] == 0) {
            moveOut(room, "Your time is up, please make your way to the exit.")
            return
        }
        val tier =
            if (room == Room.Top) {
                val earned = player.vars[WarriorsGuildVarBits.defenderEarned]
                Defenders.topFloorTier(minOf(Defenders.bestOwned(player), earned))
            } else {
                Defenders.DRAGON
            }
        val free = wearsFreeCape(player)
        if (!free) {
            if (tokens(player) < TOKENS_PER_MINUTE) {
                moveOut(room, "Your time is up, please make your way to the exit.")
                return
            }
            invDel(player.inv, WarriorsGuildObjs.tokens, TOKENS_PER_MINUTE)
            mes(CRUMBLE)
        }
        visits[player] = Visit(room, tier, free)
        player.timer(WarriorsGuildTimers.cyclops, MINUTE_TICKS)
    }

    private suspend fun ProtectedAccess.moveOut(room: Room, line: String) {
        leave(player)
        telejump(room.exit)
        startDialogue { room.says(this, line) }
    }

    private fun leave(player: Player) {
        visits.remove(player)
        player.clearTimer(WarriorsGuildTimers.cyclops)
    }

    /** The cape off: out once out of combat. Back on before that: stays (the Wiki says nothing else). */
    private fun capeChanged(player: Player) {
        val visit = visits[player] ?: return
        if (!visit.free) return
        if (wearsFreeCape(player)) {
            if (!visit.capeOff) return
            visit.capeOff = false
            player.timer(WarriorsGuildTimers.cyclops, MINUTE_TICKS)
            return
        }
        visit.capeOff = true
        player.timer(WarriorsGuildTimers.cyclops, 1)
    }

    private fun tokens(player: Player): Int =
        player.inv.objs.sumOf { if (it?.id == WarriorsGuildObjs.tokens.id) it.count else 0 }

    private fun wearsFreeCape(player: Player): Boolean {
        val cape = player.back ?: return false
        return WarriorsGuildObjs.freeCapes.any { it.id == cape.id }
    }

    /** The best defender carried or worn (Lorelai looks at what the player has on them). */
    private fun carriedBest(player: Player): Int =
        (player.inv.objs + player.worn.objs).maxOfOrNull { if (it == null) Defenders.NONE else Defenders.tierOf(it.id) }
            ?: Defenders.NONE

    /** "Once out of combat": no hit given or taken within the active-combat delay. */
    private fun inCombat(player: Player): Boolean =
        player.vars[varps.lastcombat] + constants.combat_activecombat_delay > player.currentMapClock

    // --- drops ---

    private fun onKill(npc: Npc, hero: Player) {
        val visit = visits[hero] ?: return
        if (visit.room.cyclopes.none { it.id == npc.id }) return
        if (random.of(1, visit.room.defenderChance) != 1) return
        val duration = hero.lootDropDuration ?: constants.lootdrop_duration
        objRepo.add(Defenders.obj(visit.tier), npc.coords, duration, hero)
    }

    // --- Kamfreena ---

    private suspend fun Dialogue.kamfreenaAtDoor(owned: Int, earned: Int) {
        suspend fun line(text: String) = Room.Top.says(this, text)
        when {
            owned == Defenders.NONE && earned == Defenders.NONE -> {
                line("Well, since you haven't shown me a defender to prove your prowess as a warrior,")
                line(
                    "I'll release some cyclopes which might drop bronze defenders for you to start off with, unless " +
                        "you show me another. Have fun in there."
                )
            }
            owned == Defenders.NONE -> {
                line("I remember you....")
                line("You don't have the defender you earned last time.")
                chatPlayer(sad, "Err... no, don't have it on me. I kind of... lost it.")
                line(
                    "Sorry, but as you've lost any that you earned before I can only let you in to kill the " +
                        "cyclopes that drop the bronze defenders. Go on in when you're ready."
                )
            }
            owned == Defenders.DRAGON -> {
                line(
                    "I see you have one of the dragon defenders already! Well done, but you can only get more " +
                        "dragon defenders from the basement."
                )
                line(
                    "If you'd rather stay up here, I've released the cyclopes that can drop rune defenders. Enter " +
                        "when you're ready."
                )
            }
            owned == Defenders.RUNE -> {
                line("Ahh I see that you have one of the rune defenders already! Well done.")
                line(
                    "You should speak to my apprentice Lorelai in the basement and test yourself against even " +
                        "stronger Cyclopes!"
                )
                line(
                    "The Cyclopes up here will continue to have a chance of dropping rune defenders. Have fun in " +
                        "there."
                )
            }
            else -> {
                line("Ahh I see that you have one of the defenders already! Well done.")
                line("I'll release some cyclopes which might drop the next defender for you. Have fun in there.")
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

    private suspend fun Dialogue.shownKamfreena(obj: UnpackedObjType) {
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

    // --- Lorelai ---

    private suspend fun Dialogue.lorelai() {
        chatNpc(happy, "Hello! I'm Lorelai. Welcome to the Warriors' Guild basement!")
        chatPlayer(quiz, "What are you doing down here?")
        chatNpc(neutral, "I'm training this group of special Cyclopes to be stronger and more powerful for Kamfreena.")
        lorelaiOptions()
    }

    private suspend fun Dialogue.lorelaiOptions() {
        val topic =
            choice4(
                "What's special about these Cyclopes?",
                Topic.From,
                "How exactly are you training them?",
                Topic.How,
                "Can I fight them?",
                Topic.Why,
                "Bye!",
                Topic.Bye,
            )
        when (topic) {
            Topic.From -> {
                chatPlayer(quiz, "What's special about these Cyclopes?")
                chatNpc(
                    neutral,
                    "They have a chance of dropping a new, more powerful defender. Kamfreena doesn't want just " +
                        "anyone getting their hands on one so she moved them down here and tasked me with training " +
                        "them.",
                )
                lorelaiOptions()
            }
            Topic.How -> {
                // The transcript has no player line before her answer here.
                chatNpc(happy, "With a punishing routine of combat, fighting and the odd death!")
                chatPlayer(quiz, "So, you just let them fight each other and hope they get stronger?")
                chatNpc(
                    neutral,
                    "Of course not, that would just be cruel! Kamfreena and I only allow the most worthy of " +
                        "adventurers to fight these cyclopes.",
                )
                canIFight()
            }
            Topic.Why -> canIFight()
            Topic.Bye -> seeYou()
        }
    }

    private suspend fun Dialogue.canIFight() {
        chatPlayer(happy, "I am a mighty adventurer! Can I fight them?")
        if (player.vars[WarriorsGuildVarBits.basementAccess] != 0) {
            chatNpc(neutral, "Yes, you have already proved yourself to me, the door is unlocked.")
            return
        }
        chatNpc(neutral, "You'll need to display your skills as a Warrior before I can allow you to enter the room.")
        chatPlayer(quiz, "How can I do that?")
        chatNpc(
            neutral,
            "Bring me a Rune Defender and I shall unlock the door for you, this shows me you have dedicated " +
                "enough time to fighting the Cyclops upstairs.",
        )
        val shows = choice2("I have a Rune Defender here.", true, "Bye!", false)
        if (!shows) {
            seeYou()
            return
        }
        chatPlayer(happy, "I have a Rune Defender here, please let me in!")
        if (carriedBest(player) < Defenders.RUNE) {
            chatNpc(angry, "And the Wise Old Man is my Dad... come back when you have the Rune Defender!")
            return
        }
        unlock()
    }

    private suspend fun Dialogue.shownRune() {
        if (player.vars[WarriorsGuildVarBits.basementAccess] != 0) {
            chatNpc(neutral, "You've already proved yourself to me, the door is unlocked.")
            return
        }
        chatPlayer(happy, "I have a Rune Defender here, please let me in!")
        unlock()
    }

    private suspend fun Dialogue.shownDragon() {
        chatNpc(
            happy,
            "Congratulations you've found a Dragon defender! You're welcome to go back inside and try " +
                "to get more.",
        )
    }

    private suspend fun Dialogue.shownAvernic() {
        if (player.vars[WarriorsGuildVarBits.basementAccess] != 0) {
            chatNpc(neutral, "You've already proved yourself to me, the door is unlocked.")
            return
        }
        unlock()
    }

    private suspend fun Dialogue.unlock() {
        VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.basementAccess, 1)
        chatNpc(
            happy,
            "Very well, I've unlocked the door but you'll still need 100 tokens from upstairs before you can " +
                "enter as well as 10 for every minute you want to stay inside. Have fun in there!",
        )
    }

    private suspend fun Dialogue.seeYou() {
        chatPlayer(neutral, "Bye!")
        chatNpc(happy, "See you around.")
    }

    // --- both ---

    /**
     * Part B gives no owed tokens (they come with the rooms that earn them, part C): the Wiki's "not
     * earned" branch, the same for Kamfreena and Lorelai.
     */
    private suspend fun Dialogue.claimTokens() {
        chatPlayer(quiz, "May I claim my tokens please?")
        chatNpc(
            neutral,
            "I'm afraid you have not earned any tokens yet. Try some of the activities around the guild to earn " +
                "some.",
        )
        chatPlayer(neutral, "Ok, I'll go see what I can find.")
    }

    private enum class Topic {
        From,
        How,
        Why,
        Bye,
    }

    /** The two cyclops rooms, read from the cache map (route-traced walls; see the part B paper). */
    enum class Room(
        val level: Int,
        val speakerName: String,
        val defenderChance: Int,
        /** Where a player is moved out to. */
        val exit: CoordGrid,
    ) {
        /**
         * The guild's top floor less the stair landing west of the door (the landing's walls run along
         * x 2847 and z 3542; the door is at 2847,3540-3541 with its wall on the west edge).
         */
        Top(2, "Kamfreena", 50, CoordGrid(2846, 3540, 2)) {
            override val speaker: NpcType
                get() = WarriorsGuildNpcs.kamfreena

            override val cyclopes: List<NpcType>
                get() = WarriorsGuildNpcs.cyclopes

            override fun contains(coords: CoordGrid): Boolean {
                if (coords.level != level || coords.x !in 2838..2876 || coords.z !in 3534..3556) return false
                return !(coords.x <= 2846 && coords.z <= 3542)
            }
        },

        /**
         * The basement room east and south of Lorelai's antechamber (x 2905-2911, z 9966-9973); her door
         * is at 2911,9968 with its wall on the east edge.
         */
        Basement(0, "Lorelai", 100, CoordGrid(2911, 9968, 0)) {
            override val speaker: NpcType
                get() = WarriorsGuildNpcs.lorelai

            override val cyclopes: List<NpcType>
                get() = WarriorsGuildNpcs.basementCyclopes

            override fun contains(coords: CoordGrid): Boolean {
                if (coords.level != level || coords.x !in 2905..2940 || coords.z !in 9957..9973) return false
                return !(coords.x <= 2911 && coords.z >= 9966)
            }
        };

        abstract val speaker: NpcType
        abstract val cyclopes: List<NpcType>

        abstract fun contains(coords: CoordGrid): Boolean

        suspend fun says(dialogue: Dialogue, text: String) {
            dialogue.chatNpcSpecific(speakerName, speaker, dialogue.neutral, text)
        }

        companion object {
            fun at(coords: CoordGrid): Room? = entries.firstOrNull { it.contains(coords) }
        }
    }

    companion object {
        const val ENTRY_TOKENS: Int = 100
        const val TOKENS_PER_MINUTE: Int = 10
        const val MINUTE_TICKS: Int = 100
        private const val ADAMANT: Int = 6

        /** Authored (not Wiki): the Wiki says tokens "crumble away" but gives no message. */
        const val CRUMBLE: String = "Ten of your tokens crumble away."

        private val METAL_NAMES: List<String> =
            listOf("Bronze", "Iron", "Steel", "Black", "Mithril", "Adamant", "Rune", "Dragon")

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
