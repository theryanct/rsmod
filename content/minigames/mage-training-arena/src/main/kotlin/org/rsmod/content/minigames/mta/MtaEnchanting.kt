package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.ifSetHide
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.skills.magic.utility.EnchantHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Authored: this whole file is new for branch 3 (feat/mta-enchanting).
/**
 * Mage Training Arena, branch 3: the Enchanting Chamber (OSRS Wiki: Mage Training Arena/Enchanting
 * Chamber, Enchantment Guardian, Transcript:Enchantment Guardian, Hole (Enchanting Chamber), Orb,
 * Cube, Cylinder, Icosahedron, Pentamid, Dragonstone (Mage Training Arena)).
 *
 * - Shape piles (Cube / Cylinder / Icosahedron / Pentamid Pile, placed by the map): Take-from gives
 *   that pile's shape, with a 1/32 chance of a dragonstone instead (2024 change).
 * - Any Lvl-1 .. Lvl-7 Enchant on a shape or dragonstone turns it into an orb ([EnchantHooks]; runes,
 *   level and full Magic xp as normal). Points: the spell's level per shape, doubled for every tenth
 *   shape (magictraining_ench_convcount), then +2 for the current bonus shape; a dragonstone gives
 *   twice the level. The six dragonstone ground spawns come from world-spawns' objs.toml.
 * - The bonus shape changes every 24 seconds (world-shared); the Enchantment Guardian shouts it.
 * - Hole: Deposit takes every orb for 20 Magic xp each and counts them in
 *   magictraining_enchan_orbtotal (capped at 4,000). Every 20 counted orbs pay 3 blood, death or
 *   cosmic runes once you leave the room (2024 change).
 * - The magictraining_encha overlay shows your Enchantment points and the bonus shape (opened by
 *   [MtaArenaScript]'s HUD pass).
 * - Leaving by any route takes the shapes, orbs and dragonstones and pays the runes; logging out
 *   inside keeps them (2024 change), as in the Alchemists' Playground.
 */
class MtaEnchantingScript
@Inject
constructor(
    private val playerList: PlayerList,
    private val npcList: NpcList,
    private val random: GameRandom,
    private val invTypes: InvTypeList,
) : PluginScript() {
    /** Players seen inside the room last cycle (identity-keyed). */
    private val inside = HashSet<Player>()

    /** Players who left and still need their items taken / runes paid (retried each cycle). */
    private val pending = HashSet<Player>()

    private var cycle = 0

    override fun ScriptContext.startup() {
        for (shape in MtaShape.entries) {
            val pile = shape.pile()
            if (!isLocOpBound(pile, 1)) onOpLoc1(pile) { takeShapes(shape) }
        }
        if (!isLocOpBound(MtaEnchantLocs.hole, 1)) onOpLoc1(MtaEnchantLocs.hole) { depositOrbs() }
        if (!isNpcOpBound(MtaEnchantNpcs.guardian, 1)) {
            onOpNpc1(MtaEnchantNpcs.guardian) { guardian(it.npc) }
        }
        EnchantHooks.override { access, obj, level -> enchantAnswer(access, obj, level) }
        onEvent<GameLifecycle.LateCycle> { tick() }
        onPlayerLogout {
            // The 2024 change: logging out inside keeps your progress (items and stored orbs).
            if (!MtaEnchanting.inRoom(player.coords)) {
                MtaEnchanting.settle(player, bankOf(player), random, takeItems = true)
            }
            inside -= player
            pending -= player
            MtaEnchanting.hudClosed(player)
        }
    }

    /* The bonus shape and leaving the room */

    private fun tick() {
        if (cycle == 0) {
            MtaEnchanting.rotate(random)
        }
        cycle++
        if (cycle % ROTATION_TICKS == 0) {
            MtaEnchanting.rotate(random)
            guardianSay("The bonus shape has changed to the ${MtaEnchanting.bonus().spoken}.")
            MtaEnchanting.refreshAll()
        }
        for (player in playerList) {
            if (MtaEnchanting.inRoom(player.coords)) {
                inside += player
            } else if (inside.remove(player)) {
                pending += player
            }
        }
        if (pending.isNotEmpty()) {
            pending.removeIf { MtaEnchanting.settle(it, bankOf(it), random, takeItems = true) }
        }
    }

    private fun bankOf(player: Player): Inventory = player.invMap.getOrPut(invTypes[invs.bank])

    private fun guardianSay(text: String) {
        for (npc in npcList) {
            if (npc.type.id == MtaEnchantNpcs.guardian.id && npc.isVisible && MtaEnchanting.inRoom(npc.coords)) {
                npc.say(text)
            }
        }
    }

    /* Shape piles */

    private suspend fun ProtectedAccess.takeShapes(shape: MtaShape) {
        // Authored (not Wiki): the pace isn't documented; one shape a tick until the inventory is
        // full (the Wiki's "collect a full inventory of shapes" AFK strategy) or you do something else.
        if (inv.isFull()) {
            mes("You don't have enough inventory space.") // Authored
            return
        }
        while (!inv.isFull()) {
            // ProtectedAccess.random (the game's GameRandom): the 1/32 dragonstone (2024 change).
            val obj = if (random.of(DRAGONSTONE_CHANCE) == 0) MtaEnchantObjs.dragonstone else shape.obj()
            invAdd(inv, obj, 1)
            weakDelay(1)
        }
    }

    /* Hole */

    private fun ProtectedAccess.depositOrbs() {
        val orbs = invTotal(inv, MtaEnchantObjs.orb)
        if (orbs == 0) {
            mes("You don't have any orbs to deposit.") // Authored (not Wiki)
            return
        }
        invDel(inv, MtaEnchantObjs.orb, orbs)
        statAdvance(stats.magic, orbs * XP_PER_ORB)
        val stored = player.vars[MtaEnchantVarbits.orbtotal]
        VarPlayerIntMapSetter.set(player, MtaEnchantVarbits.orbtotal, MtaEnchantRules.addOrbs(stored, orbs))
    }

    /* Enchanting (EnchantHooks) */

    private fun enchantAnswer(access: ProtectedAccess, obj: ObjType, level: Int): EnchantHooks.Answer? {
        val shape = MtaShape.entries.firstOrNull { it.obj().id == obj.id }
        val dragonstone = obj.id == MtaEnchantObjs.dragonstone.id
        if (shape == null && !dragonstone) {
            return null
        }
        if (!MtaEnchanting.inRoom(access.player.coords)) {
            // Arena items never leave the room; one somehow outside still turns into an orb.
            return EnchantHooks.Answer.Convert(MtaEnchantObjs.orb)
        }
        return EnchantHooks.Answer.Convert(MtaEnchantObjs.orb) { MtaEnchanting.credit(it.player, shape, level) }
    }

    /* Enchantment Guardian (Transcript:Enchantment Guardian) */

    private suspend fun ProtectedAccess.guardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            chatNpc(neutral, "Greetings young one. How can I enlighten you?")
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
                    // Wiki transcript, including its "you can be placed" slip.
                    chatNpc(
                        neutral,
                        "In this chamber you will see various piles of shapes. You can pick up " +
                            "these shapes and enchant them using the enchant jewelry spells. By " +
                            "enchanting these shapes, you'll be converting them into orbs which you can be",
                    )
                    chatNpc(
                        neutral,
                        "placed in the hole in the centre. You will get Enchantment Pizazz Points " +
                            "for every ten shapes that you convert and the points you get depends on " +
                            "the level of enchantment spell you cast. You will get a",
                    )
                    chatNpc(
                        neutral,
                        "bonus Pizazz Point for enchanting a certain shape at a certain time, which " +
                            "I will periodically shout out. You will also be rewarded with an item for " +
                            "every so many orbs you deposit into the hole.",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "What are the rewards?")
                    chatNpc(
                        neutral,
                        "As well as the magic experience from casting your enchantment spells, you " +
                            "will get Enchantment Pizazz Points for converting so many shapes, plus a " +
                            "bonus point for converting a shape of the correct type. You",
                    )
                    chatNpc(
                        neutral,
                        "should also note that you will occasionally be rewarded with items when you " +
                            "put one of the enchanted orbs in the floor.",
                    )
                }
                3 -> {
                    chatPlayer(quiz, "Got any tips that may help me?")
                    chatNpc(
                        neutral,
                        "Try to guess or keep track of the time between the changes of the best " +
                            "shape to enchant. This means you can be ready to run to a different shape " +
                            "when you know it is about to change. Look out for the dragon",
                    )
                    chatNpc(neutral, "gems, as these will get you more Pizazz Points!")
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
        /** The Wiki: the bonus shape changes every 24 seconds. */
        const val ROTATION_TICKS = 40

        const val DRAGONSTONE_CHANCE = 32
        const val XP_PER_ORB = 20.0
    }
}

/** The four shapes in the HUD's order; [spoken] is the guardian's overhead name. */
internal enum class MtaShape(
    val spoken: String,
    val obj: () -> ObjType,
    val pile: () -> LocType,
    val layer: () -> ComponentType,
) {
    Cube("cube", { MtaEnchantObjs.cube }, { MtaEnchantLocs.cube_pile }, { MtaEnchantComponents.lay_cube }),
    Cylinder(
        "cylinder",
        { MtaEnchantObjs.cylinder },
        { MtaEnchantLocs.cylinder_pile },
        { MtaEnchantComponents.lay_cylinder },
    ),
    Icosahedron(
        "icosahedron",
        { MtaEnchantObjs.icosahedron },
        { MtaEnchantLocs.icosahedron_pile },
        { MtaEnchantComponents.lay_icosahedron },
    ),
    Pentamid(
        "pentamid",
        { MtaEnchantObjs.pentamid },
        { MtaEnchantLocs.pentamid_pile },
        { MtaEnchantComponents.lay_pentamid },
    ),
}

/** The points and orb arithmetic (no cache refs, so it is unit tested on its own). */
internal object MtaEnchantRules {
    /** The Wiki: depositing stops counting at 4,000 stored orbs. */
    const val ORB_CAP = 4000
    const val ORBS_PER_REWARD = 20
    const val RUNES_PER_REWARD = 3
    const val SHAPES_PER_DOUBLE = 10
    const val BONUS_POINTS = 2

    /**
     * Points for enchanting a shape with a Lvl-[level] spell when [count] shapes were enchanted
     * since the last double, and the shape's new count: the level, doubled on the tenth shape, then
     * +2 when it is the [bonus] shape.
     */
    fun shape(level: Int, count: Int, bonus: Boolean): Pair<Int, Int> {
        val next = count + 1
        val tenth = next >= SHAPES_PER_DOUBLE
        val points = (if (tenth) level * 2 else level) + if (bonus) BONUS_POINTS else 0
        return points to if (tenth) 0 else next
    }

    /** A dragonstone gives twice the spell's level. */
    fun dragonstone(level: Int): Int = level * 2

    fun addOrbs(stored: Int, deposited: Int): Int = (stored + deposited).coerceAtMost(ORB_CAP)

    /** Rune rewards owed for [stored] orbs, and the orbs left over after paying them. */
    fun rewards(stored: Int): Pair<Int, Int> = stored / ORBS_PER_REWARD to stored % ORBS_PER_REWARD
}

/** The room's shared state: the bonus shape, the overlay and settling on the way out. */
internal object MtaEnchanting {
    private var bonus = MtaShape.Cube

    /** Players whose overlay is open (identity-keyed; cleared on logout and leaving). */
    private val hud = HashSet<Player>()

    fun inRoom(coords: CoordGrid): Boolean =
        coords.level == ROOM_LEVEL &&
            coords.x in ROOM_MIN_X..ROOM_MAX_X &&
            coords.z in ROOM_MIN_Z..ROOM_MAX_Z

    fun bonus(): MtaShape = bonus

    /** A different bonus shape (the Wiki: it changes every 24 seconds). */
    fun rotate(random: GameRandom) {
        val others = MtaShape.entries.filter { it != bonus }
        bonus = others[random.of(others.size)]
    }

    /** Credits the points for one conversion ([shape] null: a dragonstone). */
    fun credit(player: Player, shape: MtaShape?, level: Int) {
        val points =
            if (shape == null) {
                // Authored (not Wiki): a dragonstone isn't a shape, so it doesn't count to the tenth.
                MtaEnchantRules.dragonstone(level)
            } else {
                val count = player.vars[MtaEnchantVarbits.convcount]
                val (points, next) = MtaEnchantRules.shape(level, count, shape == bonus)
                VarPlayerIntMapSetter.set(player, MtaEnchantVarbits.convcount, next)
                points
            }
        MtaPoints.add(player, MtaRoom.Enchantment, player.minigamePoints(points))
        refresh(player)
        MtaHud.refresh(player)
    }

    /* Overlay (magictraining_encha) */

    fun isHudOpen(player: Player): Boolean = player in hud

    fun hudOpened(player: Player) {
        hud += player
        refresh(player)
    }

    fun hudClosed(player: Player) {
        hud -= player
    }

    fun refreshAll() {
        for (player in hud) refresh(player)
    }

    fun refresh(player: Player) {
        if (player !in hud) {
            return
        }
        player.ifSetText(MtaEnchantComponents.points, MtaPoints.get(player, MtaRoom.Enchantment).toString())
        // Authored (no interface dump to confirm): only the bonus shape's layer is shown.
        for (shape in MtaShape.entries) {
            player.ifSetHide(shape.layer(), shape != bonus)
        }
    }

    /* Leaving */

    private val ROOM_OBJS: () -> List<ObjType> = {
        listOf(
            MtaEnchantObjs.cube,
            MtaEnchantObjs.cylinder,
            MtaEnchantObjs.icosahedron,
            MtaEnchantObjs.pentamid,
            MtaEnchantObjs.orb,
            MtaEnchantObjs.dragonstone,
        )
    }

    private val RUNES: () -> List<ObjType> = {
        listOf(MtaEnchantObjs.blood_rune, MtaEnchantObjs.death_rune, MtaEnchantObjs.cosmic_rune)
    }

    /**
     * When [takeItems], removes the room's shapes, orbs and dragonstones (inventory and worn); then
     * pays 3 blood, death or cosmic runes per 20 stored orbs into the inventory (or the bank) and
     * keeps the leftover orbs (and any reward that didn't fit) stored. Returns false when the
     * player's inventories are locked this cycle (try again).
     */
    fun settle(player: Player, bank: Inventory, random: GameRandom, takeItems: Boolean): Boolean {
        if (player.isAccessProtected) {
            return false
        }
        if (takeItems) {
            for (obj in ROOM_OBJS()) {
                for (inv in listOf(player.inv, player.worn)) {
                    val held = count(inv, obj)
                    if (held > 0 && player.invDel(inv, obj, held, strict = false).failure) {
                        return false
                    }
                }
            }
        }
        val (rewards, left) = MtaEnchantRules.rewards(player.vars[MtaEnchantVarbits.orbtotal])
        if (rewards <= 0) {
            return true
        }
        val runes = RUNES()
        // Authored (not Wiki): each reward's rune type is an even pick of the three.
        val owed = IntArray(runes.size)
        repeat(rewards) { owed[random.of(runes.size)]++ }
        var unpaid = 0
        for ((index, rune) in runes.withIndex()) {
            val count = owed[index] * MtaEnchantRules.RUNES_PER_REWARD
            if (count == 0) continue
            val paid =
                player.invAdd(player.inv, rune, count).success || player.invAdd(bank, rune, count).success
            if (!paid) unpaid += owed[index]
        }
        VarPlayerIntMapSetter.set(
            player,
            MtaEnchantVarbits.orbtotal,
            left + unpaid * MtaEnchantRules.ORBS_PER_REWARD,
        )
        if (unpaid < rewards) {
            // Authored (not Wiki): the reward message isn't documented.
            player.mes("You are rewarded with runes for the orbs you deposited.")
        }
        return true
    }

    private fun count(inv: Inventory, obj: ObjType): Int =
        inv.objs.sumOf { if (it != null && it.id == obj.id) it.count else 0 }

    /** The Enchanting Chamber (level 0; the Graveyard and Playground share x/z on levels 1 and 2). */
    private const val ROOM_LEVEL = 0
    private const val ROOM_MIN_X = 3345
    private const val ROOM_MAX_X = 3385
    private const val ROOM_MIN_Z = 9620
    private const val ROOM_MAX_Z = 9665
}
