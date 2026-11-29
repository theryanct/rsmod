package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.config.refs.components
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mage Training Arena, branch 1 (OSRS Wiki: Mage Training Arena, Entrance Guardian, Progress hat,
 * Transcript:Entrance Guardian, Transcript:Pizazz Hat).
 *
 * - The front Doorway (3363,3299) takes you in and out. Inside the building the points HUD
 *   (magictraining_main) shows your four pizazz totals; it closes when you leave the lobby by any
 *   route (checked each cycle, so teleports and logouts are covered too).
 * - Entrance Guardian: the Wiki transcript. The first conversation hands out the progress hat
 *   (and sets magictraining_entra_noob); after that "About the progress hat..." replaces a lost one.
 *   The hat's look follows your points (dull / energised at 300 of each / full at 600 of each).
 * - Progress hat Talk-to (held or worn): the Pizazz Hat's lines with your four totals.
 * - Room portals: Telekinetic (south, Magic 33), Alchemists' (north, 21), Enchanting (west, 7),
 *   Graveyard (east, 15). Arrival tiles are the cache's floor mats next to each room's Exit
 *   Teleport; every Exit Teleport brings you back to the mat in front of that room's portal. The
 *   rooms themselves are bare until their branches land. Authored (branch 5): the Telekinetic
 *   portal picks one of the theatre's ten mazes ([MtaTelekinetic.entry]).
 */
class MtaArenaScript
@Inject
constructor(
    private val eventBus: EventBus,
    private val playerList: PlayerList,
) : PluginScript() {
    private class Portal(
        val loc: LocType,
        val room: MtaRoom,
        val name: String,
        val level: Int,
        val arrival: CoordGrid,
        val lobby: CoordGrid,
    )

    private val portals =
        listOf(
            Portal(
                MtaLocs.tele_portal,
                MtaRoom.Telekinetic,
                "Telekinetic Theatre",
                TELEKINETIC_LEVEL,
                CoordGrid(3336, 9718, 0),
                CoordGrid(3363, 3316, 0),
            ),
            Portal(
                MtaLocs.alchem_portal,
                MtaRoom.Alchemist,
                "Alchemists' Playground",
                ALCHEMY_LEVEL,
                CoordGrid(3366, 9623, 2),
                CoordGrid(3363, 3320, 0),
            ),
            Portal(
                MtaLocs.encha_portal,
                MtaRoom.Enchantment,
                "Enchanting Chamber",
                ENCHANT_LEVEL,
                CoordGrid(3363, 9649, 0),
                CoordGrid(3361, 3318, 0),
            ),
            Portal(
                MtaLocs.grave_portal,
                MtaRoom.Graveyard,
                "Creature Graveyard",
                GRAVEYARD_LEVEL,
                CoordGrid(3363, 9639, 1),
                CoordGrid(3365, 3318, 0),
            ),
        )

    override fun ScriptContext.startup() {
        if (!isNpcOpBound(MtaNpcs.entrance_guardian, 1)) {
            onOpNpc1(MtaNpcs.entrance_guardian) { entranceGuardian(it.npc) }
        }
        if (!isLocOpBound(MtaLocs.doorway, 1)) onOpLoc1(MtaLocs.doorway) { doorway() }
        for (portal in portals) {
            if (!isLocOpBound(portal.loc, 1)) onOpLoc1(portal.loc) { enterRoom(portal) }
        }
        if (!isLocOpBound(MtaLocs.exit_portal, 1)) onOpLoc1(MtaLocs.exit_portal) { exitRoom() }
        for (hat in MtaHat.tiers) {
            if (!isHeldOpBound(hat, 1)) onOpHeld1(hat) { talkToHat() }
            onOpWorn2(hat) { talkToHat() }
        }
        onEvent<GameLifecycle.LateCycle> { updateHuds() }
        onPlayerLogout { MtaHud.forget(player) }
    }

    /* Lobby HUD */

    private fun updateHuds() {
        // Authored (branch 2): the HUDs use the same overlay slot, so one pass closes the wrong
        // one before opening the right one (the lobby points, the Alchemists' values table or,
        // branch 3, the Enchanting Chamber's points and bonus shape).
        for (player in playerList) {
            val inside = inLobby(player.coords)
            val inAlchemy = !inside && MtaAlchemy.inRoom(player.coords) // Authored
            val inEnchant = !inside && MtaEnchanting.inRoom(player.coords) // Authored (branch 3)
            val inGrave = !inside && MtaGraveyard.inRoom(player.coords) // Authored (branch 4)
            val inTele = !inside && MtaTelekinetic.inRoom(player.coords) // Authored (branch 5)
            if (!inTele && MtaTelekinetic.isHudOpen(player)) { // Authored (branch 5)
                player.ifCloseOverlay(MtaTeleInterfaces.hud, eventBus) // Authored (branch 5)
                MtaTelekinetic.hudClosed(player) // Authored (branch 5)
            } // Authored (branch 5)
            if (!inGrave && MtaGraveyard.isHudOpen(player)) { // Authored (branch 4)
                player.ifCloseOverlay(MtaGraveyardInterfaces.hud, eventBus) // Authored (branch 4)
                MtaGraveyard.hudClosed(player) // Authored (branch 4)
            } // Authored (branch 4)
            if (!inEnchant && MtaEnchanting.isHudOpen(player)) { // Authored (branch 3)
                player.ifCloseOverlay(MtaEnchantInterfaces.hud, eventBus) // Authored (branch 3)
                MtaEnchanting.hudClosed(player) // Authored (branch 3)
            } // Authored (branch 3)
            if (!inAlchemy && MtaAlchemy.isHudOpen(player)) { // Authored
                player.ifCloseOverlay(MtaAlchemyInterfaces.table, eventBus) // Authored
                MtaAlchemy.hudClosed(player) // Authored
            } // Authored
            if (inside && !MtaHud.isOpen(player)) {
                player.ifOpenOverlay(MtaInterfaces.hud, components.toplevel_target_overlay_hud, eventBus)
                MtaHud.opened(player)
            } else if (!inside && MtaHud.isOpen(player)) {
                player.ifCloseOverlay(MtaInterfaces.hud, eventBus)
                MtaHud.forget(player)
            }
            if (inAlchemy && !MtaAlchemy.isHudOpen(player)) { // Authored
                player.ifOpenOverlay(MtaAlchemyInterfaces.table, components.toplevel_target_overlay_hud, eventBus) // Authored
                MtaAlchemy.hudOpened(player) // Authored
            } // Authored
            if (inEnchant && !MtaEnchanting.isHudOpen(player)) { // Authored (branch 3)
                player.ifOpenOverlay(MtaEnchantInterfaces.hud, components.toplevel_target_overlay_hud, eventBus) // Authored (branch 3)
                MtaEnchanting.hudOpened(player) // Authored (branch 3)
            } // Authored (branch 3)
            if (inGrave && !MtaGraveyard.isHudOpen(player)) { // Authored (branch 4)
                player.ifOpenOverlay(MtaGraveyardInterfaces.hud, components.toplevel_target_overlay_hud, eventBus) // Authored (branch 4)
                MtaGraveyard.hudOpened(player) // Authored (branch 4)
            } // Authored (branch 4)
            if (inTele && !MtaTelekinetic.isHudOpen(player)) { // Authored (branch 5)
                player.ifOpenOverlay(MtaTeleInterfaces.hud, components.toplevel_target_overlay_hud, eventBus) // Authored (branch 5)
                MtaTelekinetic.hudOpened(player) // Authored (branch 5)
            } // Authored (branch 5)
        }
    }

    private fun inLobby(coords: CoordGrid): Boolean =
        coords.level <= 1 && coords.x in LOBBY_MIN_X..LOBBY_MAX_X && coords.z in LOBBY_MIN_Z..LOBBY_MAX_Z

    /* Getting in and out */

    private fun ProtectedAccess.doorway() {
        telejump(if (coords.z < DOORWAY_Z) INSIDE_DOORWAY else OUTSIDE_DOORWAY)
    }

    private fun ProtectedAccess.enterRoom(portal: Portal) {
        if (player.magicLvl < portal.level) {
            // Authored (not Wiki): the Wiki gives the level but not the refusal text.
            mes("You need a Magic level of ${portal.level} to enter the ${portal.name}.")
            return
        }
        // Authored (branch 2): the Wiki says coins and coin pouches can't be brought in; the
        // refusal text isn't documented, so this line is ours.
        if (portal.room == MtaRoom.Alchemist && carriesCoins()) { // Authored
            mes("You can't take coins into the Alchemists' Playground.") // Authored
            return // Authored
        } // Authored
        // Authored (branch 4): the 2024 change keeps convertible bones out of the Creature
        // Graveyard (only the room's own bones may become fruit there); the text is ours.
        if (portal.room == MtaRoom.Graveyard && MtaGraveyardObjs.plain_bones in inv) { // Authored
            mes("You can't take bones into the Creature Graveyard.") // Authored
            return // Authored
        } // Authored
        // Authored (branch 5): the Telekinetic Theatre puts you at a random free maze's mat.
        // ProtectedAccess.random (the game's GameRandom).
        if (portal.room == MtaRoom.Telekinetic) { // Authored (branch 5)
            telejump(MtaTelekinetic.entry(player, random)) // Authored (branch 5)
            return // Authored (branch 5)
        } // Authored (branch 5)
        telejump(portal.arrival)
    }

    private fun ProtectedAccess.exitRoom() {
        val room =
            when {
                coords.z >= TELEKINETIC_MIN_Z -> MtaRoom.Telekinetic
                coords.level == 0 -> MtaRoom.Enchantment
                coords.level == 1 -> MtaRoom.Graveyard
                else -> MtaRoom.Alchemist
            }
        telejump(portals.first { it.room == room }.lobby)
        if (room == MtaRoom.Alchemist) { // Authored (branch 2)
            // Deposits the coins and takes the arena items (the room's cycle check retries if this
            // can't run now). ProtectedAccess.random/bank: the game's GameRandom and your bank.
            MtaAlchemy.settle(player, bank, random.of(100), takeItems = true) // Authored
        } // Authored
        if (room == MtaRoom.Enchantment) { // Authored (branch 3)
            // Takes the shapes / orbs / dragonstones and pays the stored orb runes (the room's
            // cycle check retries if this can't run now). ProtectedAccess.random: GameRandom.
            MtaEnchanting.settle(player, bank, random, takeItems = true) // Authored (branch 3)
        } // Authored (branch 3)
        if (room == MtaRoom.Graveyard) { // Authored (branch 4)
            // Takes the room's bones and fruit and pays the owed runes (the room's cycle check
            // retries if this can't run now). ProtectedAccess.random: GameRandom.
            MtaGraveyard.settle(player, bank, random, takeItems = true) // Authored (branch 4)
        } // Authored (branch 4)
    }

    // Authored (branch 2).
    private fun ProtectedAccess.carriesCoins(): Boolean =
        invTotal(inv, MtaObjs.coins) > 0 || MtaAlchemyObjs.coin_pouches.any { it in inv }

    /* Entrance Guardian (Transcript:Entrance Guardian) */

    private suspend fun ProtectedAccess.entranceGuardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hi.")
            chatNpc(neutral, "Greetings. What wisdom do you seek?")
            if (vars[MtaVarbits.met_guardian] == 0) {
                firstVisit()
            } else {
                returningVisit()
            }
        }
    }

    private suspend fun Dialogue.firstVisit() {
        val choice =
            choice2("I'm new to this place. Where am I?", 1, "None, I don't really care.", 2)
        if (choice == 2) {
            chatPlayer(neutral, "None, I don't really care.")
            chatNpc(neutral, "You won't gain with that attitude.")
            return
        }
        chatPlayer(quiz, "I'm new to this place. Where am I?")
        chatNpc(
            neutral,
            "Well young one, you have entered the Magic Training Arena. It was built at the start " +
                "of the Fifth Age, when runestones were first discovered. It was made because of " +
                "the many pointless accidents caused by inexperienced",
        )
        chatNpc(neutral, "mages.")
        chatPlayer(quiz, "Who created it?")
        history()
        chatPlayer(quiz, "Interesting. So what can I do here?")
        chatNpc(
            neutral,
            "You may train up your skill in the magic arts by travelling through one of the " +
                "portals at the back of this entrance hall. By training up in one of these areas " +
                "you will be awarded special Pizazz Points unique to",
        )
        chatNpc(
            neutral,
            "each room. With these points you may claim a variety of items from my fellow " +
                "guardian up the stairs.",
        )
        chatPlayer(quiz, "How do you record the points I have earned?")
        chatNpc(
            neutral,
            "You really are full of questions! You will need a special Pizazz Progress Hat! I can " +
                "give you one if you so wish to train here.",
        )
        chatPlayer(happy, "Yes please!")
        if (player.inv.isFull()) {
            chatNpc(
                neutral,
                "Ah, I'm afraid I can't give it to you as you don't have room to carry it!",
            )
            return
        }
        access.giveHat()
        VarPlayerIntMapSetter.set(player, MtaVarbits.met_guardian, 1)
        chatNpc(
            neutral,
            "Here you go. Talk to the hat to find out your current Pizazz Point totals.",
        )
        chatPlayer(confused, "Talk to it?")
        chatNpc(
            neutral,
            "Well of course, it's a magic Pizazz Progress Hat! Mind your manners though, hats " +
                "have feelings too!",
        )
        chatPlayer(neutral, "Er... if you insist.")
        chatNpc(
            neutral,
            "Oh, and a word of warning: should you decide to leave the rooms by any method other " +
                "than the exit portals, you will be teleported to the entrance and have any items " +
                "that you picked up in the room removed.",
        )
        chatPlayer(quiz, "Can you explain the different portals?")
        portalsMenu()
    }

    private suspend fun Dialogue.returningVisit() {
        while (true) {
            val choice =
                choice4(
                    "Can you tell me about this place again?",
                    1,
                    "Can you explain the different portals?",
                    2,
                    "About the progress hat...",
                    3,
                    "Thanks, bye!",
                    4,
                )
            when (choice) {
                1 -> aboutAgain()
                2 -> {
                    chatPlayer(quiz, "Can you explain the different portals?")
                    portalsMenu()
                    return
                }
                3 -> aboutHat()
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you have learned.")
                    return
                }
            }
        }
    }

    private suspend fun Dialogue.history() {
        chatNpc(
            neutral,
            "Good question. It was originally made by the ancestors of the wizards in the Wizards " +
                "Tower. However, it was destroyed by melee and ranged warriors who took offence at " +
                "the use of this new 'Magic Art'. Recently,",
        )
        chatNpc(
            neutral,
            "the current denizens of the Wizards Tower have resurrected the arena including " +
                "various Guardians you will see as you look around. We are here to help and to " +
                "ensure things run smoothly.",
        )
    }

    private suspend fun Dialogue.aboutAgain() {
        chatPlayer(quiz, "Can you tell me about this place again?")
        chatNpc(
            neutral,
            "Very well. You have entered the magic training arena. It was built at the start of " +
                "the Fifth Age, when runestones were first discovered. It was built to put an end " +
                "to many pointless accidents involving inexperienced",
        )
        chatNpc(neutral, "mages.")
        chatPlayer(quiz, "Who created it?")
        history()
        chatPlayer(quiz, "Interesting. So what can I do here?")
        chatNpc(
            neutral,
            "You may train up your skill in the magic arts by travelling through one of the " +
                "portals at the back of this building. By training up in one of these areas you " +
                "will be awarded Pizazz Points unique to each room. With",
        )
        chatNpc(neutral, "these points you may claim a variety of items from my fellow guardian up the stairs.")
        chatPlayer(quiz, "How do you record the Pizazz Points I have earned?")
        chatNpc(neutral, "With the Pizazz Progress Hat I gave you, of course.")
        chatPlayer(neutral, "OK.")
        chatNpc(
            neutral,
            "Oh, and a word of warning: should you decide to log out whilst in any of the rooms " +
                "in the arena, you will be teleported to the entrance and have any items that you " +
                "picked up in the room removed.",
        )
    }

    private suspend fun Dialogue.aboutHat() {
        if (!access.ownsHat()) {
            chatNpc(neutral, "You want another one don't you.")
            chatPlayer(sad, "Sorry, can I?")
            if (player.inv.isFull()) {
                chatNpc(
                    neutral,
                    "Ah, I'm afraid I can't give it to you as you don't have room to carry it!",
                )
                return
            }
            access.giveHat()
            chatNpc(
                neutral,
                "Here you go. Talk to the hat to find out your current Pizazz Point totals.",
            )
            return
        }
        chatPlayer(quiz, "Yes. What's it for?")
        chatNpc(
            neutral,
            "Collect Pizazz Points from the various areas and the hat will remember your totals. " +
                "Talk to the hat at any time to find out what points you have. Go upstairs and " +
                "talk to the Rewards Guardian to claim items for the",
        )
        chatNpc(neutral, "points.")
    }

    private suspend fun Dialogue.portalsMenu() {
        chatNpc(
            neutral,
            "They lead to four areas to train your magic: The Telekinetic Theatre, The " +
                "Alchemists' Playground, The Enchanting Chamber, and The Creature Graveyard.",
        )
        while (true) {
            val choice =
                choice5(
                    "What's the Telekinetic Theatre?",
                    1,
                    "What's the Alchemists' Playground?",
                    2,
                    "What's the Enchanting Chamber?",
                    3,
                    "What's the Creature Graveyard?",
                    4,
                    "Thanks, bye!",
                    5,
                )
            when (choice) {
                1 -> telekineticTheatre()
                2 -> alchemistsPlayground()
                3 -> enchantingChamber()
                4 -> creatureGraveyard()
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you have learned.")
                    return
                }
            }
        }
    }

    private suspend fun Dialogue.telekineticTheatre() {
        chatPlayer(quiz, "What's the Telekinetic Theatre?")
        chatNpc(neutral, "In there you can earn Telekinetic Pizazz Points for trade upstairs.")
        chatPlayer(quiz, "What will I be doing in there?")
        chatNpc(
            neutral,
            "That depends on how much of a time-waster you are! You are required to use the " +
                "Telekinetic Grab spell in order to move a statue through a maze. Casting the " +
                "spell will move the statue towards you until it reaches",
        )
        chatNpc(
            neutral,
            "a wall. So by standing on the different sides of the maze you can move the statue " +
                "North, East, South or West. You will be rewarded Pizazz Points for each maze " +
                "successfully solved.",
        )
        chatNpc(
            neutral,
            "It will be clearer when you arrive and there's a Guardian through the portal that " +
                "will be able to tell you more. There's a book you can buy from the Rewards " +
                "Guardian upstairs that will explain it all.",
        )
    }

    private suspend fun Dialogue.alchemistsPlayground() {
        chatPlayer(quiz, "What's the Alchemists' Playground?")
        chatNpc(
            neutral,
            "In the playground you can earn Alchemist Pizazz Points for trading with the rewards " +
                "guardian upstairs.",
        )
        chatPlayer(quiz, "What's in there?")
        chatNpc(
            neutral,
            "You'll find eight cupboards containing items you can turn to gold using the low and " +
                "high alchemy spells. The money you earn will be taken from you upon leaving the " +
                "playground to pay for the upkeep of this training",
        )
        chatNpc(
            neutral,
            "arena and to help fund magic shops around Gielinor. You will be rewarded with 1 " +
                "Pizazz Point for every 100 coins deposited and a percentage of the money you " +
                "create. Keep in mind that you will not be able to take",
        )
        chatNpc(neutral, "more than 1000 coins back out with you.")
        chatPlayer(neutral, "Sounds simple.")
        chatNpc(
            neutral,
            "I am afraid not, for the cost of the items varies, as does their locations in the " +
                "cupboards. You'll see a list of item costs that will help you decide what you " +
                "should be converting to gold.",
        )
        chatNpc(
            neutral,
            "Fear not, it will be clearer when you arrive and there's a Guardian through the " +
                "portal that will be able to tell you more. You can also buy a book from the " +
                "Rewards Guardian upstairs that will explain it all.",
        )
    }

    private suspend fun Dialogue.enchantingChamber() {
        chatPlayer(quiz, "What's the Enchanting Chamber?")
        chatNpc(neutral, "In here you will be able to earn Enchantment Pizazz Points for trade upstairs.")
        chatPlayer(quiz, "What will I have to do?")
        chatNpc(
            neutral,
            "You will find yourself amongst various piles of shapes. You can pick up these shapes " +
                "and use one of your enchanting spells upon it to morph it into an orb. You'll " +
                "also see a hole in the centre of the room; put the orbs",
        )
        chatNpc(
            neutral,
            "in here and for every 20 we will credit you with a gift. You will get Pizazz Points " +
                "for every 10 shapes that you convert and the amount of points depends on the " +
                "spell you use.",
        )
        chatPlayer(quiz, "What's the difference between the shapes?")
        chatNpc(
            neutral,
            "Ah, you will be notified of a different shape that will give you a bonus Pizazz " +
                "Point when you convert that shape. You should also look out for dragon stones, as " +
                "these will give you more Pizazz Points when you",
        )
        chatNpc(neutral, "convert them.")
        chatNpc(
            neutral,
            "It will be clearer when you arrive and there's a Guardian through the portal that " +
                "will be able to tell you more. You can also buy a book from the Rewards Guardian " +
                "upstairs that will explain it all.",
        )
    }

    private suspend fun Dialogue.creatureGraveyard() {
        chatPlayer(quiz, "What's the Creature Graveyard?")
        chatNpc(neutral, "In here you will be able to earn Graveyard Pizazz Points for trade upstairs.")
        chatPlayer(quiz, "But what do I have to do in there?")
        chatNpc(
            neutral,
            "Patience young one. A great many creatures die in this world and much of their " +
                "remains can cause clutter. We have taken it upon ourselves to teleport many bones " +
                "from these creatures into this graveyard for a",
        )
        chatNpc(
            neutral,
            "use. It's up to you to practice your bones to bananas spell in order to put these " +
                "bones into immediate use - nutritious food for monsters! Just convert the bones " +
                "and put them in the holes in the walls. There is a",
        )
        chatNpc(
            neutral,
            "drawback to this room however, the bones often fall on people so you may want to eat " +
                "some of those bananas to stay alive. When people die we confiscate Pizazz Points " +
                "for the effort of teleporting incompetent mages.",
        )
        chatPlayer(quiz, "What else do I get from this besides bruises?")
        chatNpc(
            neutral,
            "As well as the Pizazz Points for giving us the bananas, you will be credited with " +
                "runestones for your efforts, and you may be able to save up for a new kind of " +
                "spell to use in the graveyard!",
        )
        chatNpc(
            neutral,
            "It will be clearer when you arrive and one of my fellow guardians through the portal " +
                "will be able to tell you more. You can also buy a book from the Rewards Guardian " +
                "upstairs that will explain it all.",
        )
    }

    private fun ProtectedAccess.ownsHat(): Boolean =
        MtaHat.tiers.any { it in inv || it in worn || invTotal(bank, it) > 0 }

    private fun ProtectedAccess.giveHat() {
        invAdd(inv, MtaHat.forPoints(MtaPoints.all(player)))
    }

    /* Progress hat (Transcript:Pizazz Hat) */

    private suspend fun ProtectedAccess.talkToHat() {
        MtaHat.refresh(this)
        val points = MtaPoints.all(player)
        // ProtectedAccess.random (the game's GameRandom).
        val opener = random.of(OPENERS.size)
        val reply = random.of(REPLIES.size)
        startDialogue {
            chatPlayer(quiz, OPENERS[opener])
            chatNpcSpecific(HAT_TITLE, MtaNpcs.pizazz_hat, neutral, REPLIES[reply].first)
            chatPlayer(quiz, REPLIES[reply].second)
            chatNpcSpecific(
                HAT_TITLE,
                MtaNpcs.pizazz_hat,
                neutral,
                "Ok, I suppose it's my job. You have: ${points[MtaRoom.Telekinetic.ordinal]} " +
                    "Telekinetic, ${points[MtaRoom.Alchemist.ordinal]} Alchemist, " +
                    "${points[MtaRoom.Enchantment.ordinal]} Enchantment, and " +
                    "${points[MtaRoom.Graveyard.ordinal]} Graveyard Pizazz Points.",
            )
            chatPlayer(happy, "Thank you!")
        }
    }

    private companion object {
        const val HAT_TITLE = "Pizazz Hat"

        val OPENERS =
            listOf(
                "Erm, excuse me Mr Progress Hat?",
                "Mr Progress Hat... sir?",
                "Mr Progress Hat? Hello?",
                "Hello... Mr Progress Hat?",
            )

        /** The hat's grumble and the player's answer (one random pair per chat). */
        val REPLIES =
            listOf(
                "Can't you see I'm busy?" to "But you're just a hat? Can you tell me my Pizazz Point totals?",
                "I suppose you want to know your Pizazz Points." to "That would be nice, yes.",
                "What do you want?" to "Do you think you could tell me my Pizazz Points?",
                "That's me, why are you bothering me human?" to
                    "Sorry, but do you think you could tell me my Pizazz Points?",
            )

        const val TELEKINETIC_LEVEL = 33
        const val ALCHEMY_LEVEL = 21
        const val ENCHANT_LEVEL = 7
        const val GRAVEYARD_LEVEL = 15

        /** Every Telekinetic Theatre maze lies north of this (the other rooms are near z 9640). */
        const val TELEKINETIC_MIN_Z = 9670

        const val DOORWAY_Z = 3299
        val INSIDE_DOORWAY = CoordGrid(3363, 3300, 0)
        val OUTSIDE_DOORWAY = CoordGrid(3363, 3298, 0)

        /** The arena building (ground floor and the reward floor above). */
        const val LOBBY_MIN_X = 3352
        const val LOBBY_MAX_X = 3375
        const val LOBBY_MIN_Z = 3300
        const val LOBBY_MAX_Z = 3326
    }
}

/** Players whose lobby HUD is open (identity-keyed; cleared on logout). */
internal object MtaHud {
    private val open = HashSet<Player>()

    fun isOpen(player: Player): Boolean = player in open

    fun opened(player: Player) {
        open += player
        refresh(player)
    }

    fun forget(player: Player) {
        open -= player
    }

    /** Re-sends the four totals (call after points change). */
    fun refresh(player: Player) {
        if (player !in open) {
            return
        }
        val points = MtaPoints.all(player)
        player.ifSetText(MtaComponents.hud_tele, points[MtaRoom.Telekinetic.ordinal].toString())
        player.ifSetText(MtaComponents.hud_alch, points[MtaRoom.Alchemist.ordinal].toString())
        player.ifSetText(MtaComponents.hud_ench, points[MtaRoom.Enchantment.ordinal].toString())
        player.ifSetText(MtaComponents.hud_grave, points[MtaRoom.Graveyard.ordinal].toString())
    }
}

/** The three progress hat looks and keeping a carried hat's look in step with the points. */
internal object MtaHat {
    val tiers: List<ObjType> = listOf(MtaObjs.hat_dull, MtaObjs.hat_energised, MtaObjs.hat_full)

    fun forPoints(points: IntArray): ObjType = tiers[MtaRewards.hatTier(points)]

    /** Swaps a carried hat of the wrong look for the right one (the worn hat changes on re-wear). */
    fun refresh(access: ProtectedAccess) {
        val right = forPoints(MtaPoints.all(access.player))
        for (hat in tiers) {
            if (hat != right && hat in access.inv) {
                access.invReplace(access.inv, hat, 1, right)
            }
        }
    }
}
