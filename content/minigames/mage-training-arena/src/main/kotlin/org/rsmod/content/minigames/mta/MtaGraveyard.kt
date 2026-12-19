package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.skills.magic.utility.BonesHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Authored: this whole file is new for branch 4 (feat/mta-graveyard).
/**
 * Mage Training Arena, branch 4: the Creature Graveyard (OSRS Wiki: Mage Training Arena/Creature
 * Graveyard, Graveyard Guardian, Transcript:Graveyard Guardian, Food chute, Bones to Bananas,
 * Bones to Peaches).
 *
 * - Bone piles (Grab, placed by the map): one bone a click. Each pile cycles through the four bone
 *   types, four of one type before the next; the types are worth 1, 2, 3 and 4 fruit a bone.
 * - Bones to Bananas / Peaches turn them into fruit ([BonesHooks]; fruit that doesn't fit is lost).
 * - Food chute: Deposit takes every banana and peach (a peach counts as two portions) for 5 / 10
 *   Magic xp each. Every 16 portions score one Graveyard point at once, a remainder is the same
 *   percent chance of one more, and a deposit scores at most 3. Each point also earns one water,
 *   earth, nature, death or blood rune, paid when you leave the room (2024 change).
 * - Falling bones hit you for 2 unless you step off the tile they fall on; bananas heal 2 and
 *   peaches 8 (generic food). Dying here is safe but costs 10 Graveyard points.
 * - The magictraining_grave overlay shows your Graveyard points ([MtaArenaScript]'s HUD pass).
 * - Leaving by any route takes the room's bones and fruit and pays the runes; logging out inside
 *   keeps them (2024 change), as in the other rooms.
 */
class MtaGraveyardScript
@Inject
constructor(
    private val playerList: PlayerList,
    private val random: GameRandom,
    private val invTypes: InvTypeList,
    private val worldRepo: WorldRepository,
) : PluginScript() {
    /** Players seen inside the room last cycle (identity-keyed). */
    private val inside = HashSet<Player>()

    /** Players who left and still need their items taken / runes paid (retried each cycle). */
    private val pending = HashSet<Player>()

    /** Each player's position in every pile's 16-bone cycle (identity-keyed; -1 = not started). */
    private val piles = HashMap<Player, IntArray>()

    /** The next falling bone per player: the tile, the cycle it lands on. */
    private val drops = HashMap<Player, Drop>()

    /** When each player's next bone starts falling. */
    private val nextDrop = HashMap<Player, Int>()

    /** Players already charged the death penalty (until they are back above 0 hitpoints). */
    private val dead = HashSet<Player>()

    private var cycle = 0

    private class Drop(val coords: CoordGrid, val landsAt: Int)

    override fun ScriptContext.startup() {
        for ((index, pile) in MtaGraveyardLocs.piles.withIndex()) {
            if (!eventBus.isClaimed(LocEvents.Op1::class.java, pile.id)) onOpLoc1(pile) { grab(index) }
        }
        val chute = MtaGraveyardLocs.chute
        if (!eventBus.isClaimed(LocEvents.Op1::class.java, chute.id)) onOpLoc1(chute) { deposit() }
        val guardianType = MtaGraveyardNpcs.guardian
        if (!eventBus.isClaimed(NpcEvents.Op1::class.java, guardianType.id)) {
            onOpNpc1(guardianType) { guardian(it.npc) }
        }
        BonesHooks.fruitPerBone { obj -> MtaGraveyard.fruitPerBone(obj) }
        onEvent<GameLifecycle.LateCycle> { tick() }
        onPlayerLogout {
            // The 2024 change: logging out inside keeps your progress (items and owed runes).
            if (!MtaGraveyard.inRoom(player.coords)) {
                // The room's fruit is the ordinary banana and peach: take it only from someone who
                // just left the room, or every logout elsewhere would cost players their own.
                val justLeft = player in inside || player in pending
                MtaGraveyard.settle(player, bankOf(player), random, takeItems = justLeft)
            }
            forget(player)
            MtaGraveyard.hudClosed(player)
        }
    }

    private fun forget(player: Player) {
        inside -= player
        pending -= player
        piles -= player
        drops -= player
        nextDrop -= player
        dead -= player
    }

    /* Falling bones, deaths and leaving the room */

    private fun tick() {
        cycle++
        for (player in playerList) {
            if (MtaGraveyard.inRoom(player.coords)) {
                inside += player
                deathPenalty(player)
                fallingBones(player)
            } else if (inside.remove(player)) {
                pending += player
                drops -= player
                nextDrop -= player
                dead -= player
            }
        }
        if (pending.isNotEmpty()) {
            pending.removeIf { MtaGraveyard.settle(it, bankOf(it), random, takeItems = true) }
        }
    }

    private fun fallingBones(player: Player) {
        val drop = drops[player]
        if (drop != null) {
            if (cycle < drop.landsAt) return
            drops -= player
            // Stepping off the tile dodges it (the Wiki).
            if (player.coords == drop.coords && player.hitpoints > 0) {
                player.queueHit(delay = 1, type = HitType.Typeless, damage = BONE_DAMAGE)
            }
            return
        }
        val next = nextDrop.getOrPut(player) { cycle + random.of(DROP_MIN_TICKS, DROP_MAX_TICKS) }
        if (cycle < next) return
        nextDrop[player] = cycle + random.of(DROP_MIN_TICKS, DROP_MAX_TICKS)
        val spot = MtaGraveyardSpots.drops[random.of(MtaGraveyardSpots.drops.size)]
        worldRepo.spotanimMap(spot, player.coords)
        drops[player] = Drop(player.coords, cycle + FALL_TICKS)
    }

    private fun deathPenalty(player: Player) {
        if (player.hitpoints > 0) {
            dead -= player
            return
        }
        if (!dead.add(player)) return
        // The Wiki: dying in the room costs 10 Pizazz points (a penalty, not a reward award).
        MtaPoints.add(player, MtaRoom.Graveyard, -DEATH_PENALTY)
        MtaGraveyard.refresh(player)
        MtaHud.refresh(player)
    }

    private fun bankOf(player: Player): Inventory = player.invMap.getOrPut(invTypes[invs.bank])

    /* Bone piles */

    private fun ProtectedAccess.grab(pile: Int) {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored (not Wiki)
            return
        }
        val cycles = piles.getOrPut(player) { IntArray(MtaGraveyardLocs.piles.size) { -1 } }
        if (cycles[pile] < 0) {
            // Authored (not Wiki): a pile starts at the beginning of a random bone type (the Wiki's
            // strategies read the pile's current type and adjust).
            cycles[pile] = random.of(MtaGraveyardRules.TYPES) * MtaGraveyardRules.PER_TYPE
        }
        val type = MtaGraveyardRules.typeAt(cycles[pile])
        cycles[pile] = MtaGraveyardRules.next(cycles[pile])
        invAdd(inv, MtaGraveyardObjs.bones[type], 1)
    }

    /* Food chute */

    private fun ProtectedAccess.deposit() {
        val bananas = invTotal(inv, MtaGraveyardObjs.banana)
        val peaches = invTotal(inv, MtaGraveyardObjs.peach)
        if (bananas + peaches == 0) {
            mes("You don't have any fruit to deposit.") // Authored (not Wiki)
            return
        }
        if (bananas > 0) invDel(inv, MtaGraveyardObjs.banana, bananas)
        if (peaches > 0) invDel(inv, MtaGraveyardObjs.peach, peaches)
        statAdvance(stats.magic, bananas * XP_PER_BANANA + peaches * XP_PER_PEACH)
        // ProtectedAccess.random (the game's GameRandom): the fractional point's chance.
        val portions = MtaGraveyardRules.portions(bananas, peaches)
        val points = MtaGraveyardRules.points(portions, random.of(MtaGraveyardRules.PORTIONS_PER_POINT))
        MtaGraveyard.credit(player, points)
    }

    /* Graveyard Guardian (Transcript:Graveyard Guardian) */

    private suspend fun ProtectedAccess.guardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            chatNpc(neutral, "Greetings young one. What knowledge do you seek?")
            guardianOptions()
        }
    }

    private suspend fun Dialogue.guardianOptions() {
        while (true) {
            val choice =
                choice4(
                    "What do I have to do in this room?",
                    1,
                    "What are the rewards?",
                    2,
                    "Got any tips that may help me?",
                    3,
                    "Thanks, bye!",
                    4,
                )
            when (choice) {
                1 -> {
                    chatPlayer(quiz, "What do I have to do in this room?")
                    chatNpc(
                        neutral,
                        "Have you noticed all the bones around the room? These are teleported here " +
                            "from all over Gielinor to help clean up the landscape of countless bones " +
                            "left behind from combat. What better use for these bones than to",
                    )
                    chatNpc(
                        neutral,
                        "convert them to nutritious fruit to be eaten by you mortals? You have to use " +
                            "your Bones to Bananas spell to convert the bones and then place them in " +
                            "the holes on the walls to earn Graveyard Pizazz Points.",
                    )
                    chatNpc(
                        neutral,
                        "Unluckily for you, your health will constantly decrease from getting hit by " +
                            "these dropping bones so you will probably want to eat some of the bananas " +
                            "yourself to increase your stay here.",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "What are the rewards?")
                    chatNpc(
                        neutral,
                        "You will get experience from casting your bones to bananas spell and you " +
                            "will get Graveyard Pizazz Points when you put the bananas through the " +
                            "wall. Occasionally you will also be credited with a runestone",
                    )
                    chatNpc(neutral, "to help you in your future spell casting.")
                }
                3 -> {
                    chatPlayer(quiz, "Got any tips that may help me?")
                    chatNpc(
                        neutral,
                        "Different bones will provide you with different numbers of bananas, so try " +
                            "to find the best type. Collect enough points and you will be able to buy " +
                            "a 'Bones to Peaches' spell from my fellow guardian above the entrance hall.",
                    )
                    chatNpc(
                        neutral,
                        "This spell can be used here just like the bones to bananas spell, except " +
                            "this spell will give you even more experience and the peaches will " +
                            "restore more health!",
                    )
                    chatPlayer(neutral, "I see.")
                    chatNpc(
                        neutral,
                        "Oh, and a word of warning: should you decide to leave this room by a method " +
                            "other than the exit portals, you will be teleported to the entrance and " +
                            "have any items that you picked up in the room removed.",
                    )
                }
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you've learned, young one.")
                    return
                }
            }
        }
    }

    private companion object {
        const val XP_PER_BANANA = 5.0
        const val XP_PER_PEACH = 10.0
        const val BONE_DAMAGE = 2
        const val DEATH_PENALTY = 10

        // Authored (not Wiki): "regularly" hit; a bone every 10-20 ticks, landing 2 ticks after
        // its spotanim starts (time to step off the tile).
        const val DROP_MIN_TICKS = 10
        const val DROP_MAX_TICKS = 20
        const val FALL_TICKS = 2
    }
}

/** The bone, fruit and points arithmetic (no cache refs, so it is unit tested on its own). */
internal object MtaGraveyardRules {
    const val TYPES = 4
    const val PER_TYPE = 4
    const val CYCLE = TYPES * PER_TYPE
    const val PORTIONS_PER_POINT = 16
    const val MAX_POINTS_PER_DEPOSIT = 3
    const val OWED_CAP = 4095

    /** The bone type (0..3) a pile at cycle position [position] gives. */
    fun typeAt(position: Int): Int = (position % CYCLE) / PER_TYPE

    fun next(position: Int): Int = (position + 1) % CYCLE

    /** A peach counts as two portions since the 2024 change (8 peaches = 16 bananas = 1 point). */
    fun portions(bananas: Int, peaches: Int): Int = bananas + peaches * 2

    /**
     * Points for depositing [portions]: one per 16, plus one more when [roll] (0..15) is below the
     * remainder, at most 3 a deposit (the Wiki).
     */
    fun points(portions: Int, roll: Int): Int {
        val whole = portions / PORTIONS_PER_POINT
        val extra = if (roll < portions % PORTIONS_PER_POINT) 1 else 0
        return (whole + extra).coerceAtMost(MAX_POINTS_PER_DEPOSIT)
    }
}

/** The room's shared state: crediting, the overlay and settling on the way out. */
internal object MtaGraveyard {
    /** Players whose overlay is open (identity-keyed; cleared on logout and leaving). */
    private val hud = HashSet<Player>()

    fun inRoom(coords: CoordGrid): Boolean =
        coords.level == ROOM_LEVEL &&
            coords.x in ROOM_MIN_X..ROOM_MAX_X &&
            coords.z in ROOM_MIN_Z..ROOM_MAX_Z

    /** 1..4 fruit for the room's four bone types, `null` for any other obj. */
    fun fruitPerBone(obj: ObjType): Int? {
        val index = MtaGraveyardObjs.bones.indexOfFirst { it.id == obj.id }
        return if (index < 0) null else index + 1
    }

    /** Credits a deposit's [base] points (scaled once by the minigame multiplier) and owes runes. */
    fun credit(player: Player, base: Int) {
        if (base <= 0) {
            return
        }
        MtaPoints.add(player, MtaRoom.Graveyard, player.minigamePoints(base))
        setOwed(player, owed(player) + base)
        refresh(player)
        MtaHud.refresh(player)
    }

    fun owed(player: Player): Int =
        player.vars[MtaGraveyardVarbits.owed_low] + (player.vars[MtaGraveyardVarbits.owed_high] shl OWED_SHIFT)

    private fun setOwed(player: Player, value: Int) {
        val capped = value.coerceIn(0, MtaGraveyardRules.OWED_CAP)
        VarPlayerIntMapSetter.set(player, MtaGraveyardVarbits.owed_low, capped and OWED_MASK)
        VarPlayerIntMapSetter.set(player, MtaGraveyardVarbits.owed_high, capped shr OWED_SHIFT)
    }

    /* Overlay (magictraining_grave) */

    fun isHudOpen(player: Player): Boolean = player in hud

    fun hudOpened(player: Player) {
        hud += player
        refresh(player)
    }

    fun hudClosed(player: Player) {
        hud -= player
    }

    fun refresh(player: Player) {
        if (player !in hud) {
            return
        }
        player.ifSetText(MtaGraveyardComponents.points, MtaPoints.get(player, MtaRoom.Graveyard).toString())
    }

    /* Leaving */

    private val ROOM_OBJS: () -> List<ObjType> = {
        MtaGraveyardObjs.bones + listOf(MtaGraveyardObjs.banana, MtaGraveyardObjs.peach)
    }

    private val RUNES: () -> List<ObjType> = {
        listOf(
            MtaGraveyardObjs.water_rune,
            MtaGraveyardObjs.earth_rune,
            MtaGraveyardObjs.nature_rune,
            MtaGraveyardObjs.death_rune,
            MtaGraveyardObjs.blood_rune,
        )
    }

    /**
     * When [takeItems], removes the room's bones and the fruit (Authored: the fruit is the room's
     * too, so it can't be carried out as free food); then pays one random water, earth, nature,
     * death or blood rune per owed point into the inventory (or the bank), keeping any that didn't
     * fit owed. Returns false when the player's inventories are locked this cycle (try again).
     */
    fun settle(player: Player, bank: Inventory, random: GameRandom, takeItems: Boolean): Boolean {
        if (player.isAccessProtected) {
            return false
        }
        if (takeItems) {
            for (obj in ROOM_OBJS()) {
                val held = count(player.inv, obj)
                if (held > 0 && player.invDel(player.inv, obj, held, strict = false).failure) {
                    return false
                }
            }
        }
        val owed = owed(player)
        if (owed <= 0) {
            return true
        }
        val runes = RUNES()
        // Authored (not Wiki): each rune's type is an even pick of the five.
        val counts = IntArray(runes.size)
        repeat(owed) { counts[random.of(runes.size)]++ }
        var unpaid = 0
        for ((index, rune) in runes.withIndex()) {
            val count = counts[index]
            if (count == 0) continue
            val paid =
                player.invAdd(player.inv, rune, count).success || player.invAdd(bank, rune, count).success
            if (!paid) unpaid += count
        }
        setOwed(player, unpaid)
        if (unpaid < owed) {
            // Authored (not Wiki): the reward message isn't documented.
            player.mes("You are rewarded with runes for the fruit you deposited.")
        }
        return true
    }

    private fun count(inv: Inventory, obj: ObjType): Int =
        inv.objs.sumOf { if (it != null && it.id == obj.id) it.count else 0 }

    private const val OWED_SHIFT = 6
    private const val OWED_MASK = (1 shl OWED_SHIFT) - 1

    /** The Creature Graveyard (level 1; the Enchanting Chamber and Playground share x/z). */
    private const val ROOM_LEVEL = 1
    private const val ROOM_MIN_X = 3345
    private const val ROOM_MAX_X = 3385
    private const val ROOM_MIN_Z = 9620
    private const val ROOM_MAX_Z = 9665
}
