package org.rsmod.content.bosses.hunllef

import jakarta.inject.Inject
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.ClueDrops
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Gauntlet around the Crystalline Hunllef (Wiki "The Gauntlet", "Reward Chest (The Gauntlet)"); the fight is
 * [HunllefScript]. Authored: the player brings nothing and takes a fixed kit.
 * - Prifddinas' Gauntlet Portal (Enter) leads to the lobby; its Teleport Platform (Channel) back.
 * - The lobby's entrance (Enter) takes the arena's entry: refused while a kill's reward waits in the chest, or with
 *   anything carried or worn ("Players cannot bring any items into the Gauntlet"; the original stores them, here
 *   they are banked first), or while the Hunllef is already out. Otherwise the kit is given, boosts are taken off
 *   ("Any pre-applied skill boosts will also be removed upon entry"), the barriers show Escape, and the player stands
 *   in his room, in one step.
 * - The kit (The Gauntlet/Strategies' setup): crystal helm, body and legs (basic) and the crystal bow (perfected) worn;
 *   the crystal staff (perfected), two egniol potions (3) and 16 paddlefish carried. It never leaves: none of it can be
 *   dropped or traded (the cache gives it no Drop and no trade), and every way out takes it back: the kill, the
 *   barrier's Escape, death (any death: only its own objs are taken), logout, and a sweep at login.
 * - Teleports don't work in the room; the only way out is the barrier's Escape. Death sends the player to the lobby.
 * - The killing blow with the player alive in the room ("If the player dies as the boss dies, kill count credit will
 *   not be awarded") sets the saved varp hunllef_owed and closes the lobby's chest at once; an Escape or a logout
 *   during his death animation keeps it. When the animation ends, a player still in the room loses the kit and stands
 *   in the lobby. The chest (Open) needs a free slot (the Wiki's line), clears the flag first, then pays: 5-9 crystal shards,
 *   two rolls of the regular table (each row 1/24), and the tertiaries. A failed run scores 0 points and pays nothing.
 */
public class HunllefGauntletScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcList: NpcList,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val statTypes: StatTypeList,
    private val collision: CollisionFlagMap,
    private val playerDeath: PlayerDeath,
    private val npcDeath: NpcDeath,
    private val players: PlayerList,
) : PluginScript() {
    /** Each dying Hunllef's killing blow, until his death queue reads it. */
    private val blows = java.util.IdentityHashMap<org.rsmod.game.entity.Npc, Player>()

    override fun ScriptContext.startup() {
        bindLocOp(GauntletLocs.prif_portal, "Enter") { telejumpNear(LOBBY, radius = 1) }
        bindLocOp(GauntletLocs.lobby_exit, "Channel") { telejumpNear(PRIF_OUT, radius = 2) }
        bindLocOp(GauntletLocs.chest_closed, "Open") { openChest() }
        BossEntryOverrides[HunllefScript.KEY] = { enter() }
        BossArenas.onExit(HunllefScript.KEY) { player -> leave(player) }
        AreaBlocks.register(AreaBlocks.Block(OWNER, teleport = true, prayer = false) { inRoom(it.coords) })
        playerDeath.registerRespawn { player -> if (inRoom(player.coords)) LOBBY else null }
        playerDeath.registerReset { player -> leave(player) }
        onPlayerLogout { leave(player) }
        onPlayerLogin {
            leave(player)
            VarPlayerIntMapSetter.set(player, GauntletVarBits.reward_available, if (owed(player)) 1 else 0)
        }
        // Owed at the killing blow, as it lands (not when it is fired: a shot in flight owes nothing): an Escape or a
        // logout on that tick or during his death animation keeps the reward. His death queue (the tick after, at the
        // soonest) takes it back from a player who died meanwhile, and owes the hero of a kill no blow reported. Npc queues go by the shown id: each of his three forms.
        HunllefScript.killingBlow = { npc, hero -> blowLanded(npc, hero) }
        for (form in HunllefNpcs.forms) {
            onNpcQueue(form, queues.death) {
                val hero = blows.remove(npc) ?: findHero(players)?.takeIf { owe(it) }
                if (hero != null && hero.isSlotAssigned && hero.hitpoints <= 0) unowe(hero)
                npcDeath.deathNoDrops(this)
            }
        }
        onEvent<NpcKilledEvent> { if (npc.type.internalName in HunllefScript.FORMS.names) won(hero) }
    }

    private fun ScriptContext.bindLocOp(loc: LocType, label: String, action: suspend ProtectedAccess.() -> Unit) {
        when (locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> onOpLoc1(loc) { action() }
            2 -> onOpLoc2(loc) { action() }
            3 -> onOpLoc3(loc) { action() }
            4 -> onOpLoc4(loc) { action() }
            5 -> onOpLoc5(loc) { action() }
            else -> error("The Gauntlet: loc ${locTypes[loc].internalName} has no '$label' op")
        }
    }

    /* The way in */

    /** The entrance's Enter: true always (it handles the click, refused or not). */
    private fun ProtectedAccess.enter(): Boolean {
        when {
            owed(player) -> mes(OWED_MESSAGE)
            player.inv.isNotEmpty() || player.worn.isNotEmpty() -> mes(ITEMS_MESSAGE)
            npcList.any { it.type.internalName in HunllefScript.FORMS.names && inRoom(it.coords) } -> mes(OUT_MESSAGE)
            else -> {
                for ((slot, obj) in GauntletObjs.worn) player.worn[slot.slot] = InvObj(obj)
                for ((obj, count) in GauntletObjs.carried) invAdd(inv, obj, count)
                rebuildAppearance()
                for (stat in statTypes.values) {
                    val over = player.stat(stat) - player.statBase(stat)
                    if (over > 0) player.statSub(stat, constant = over, percent = 0)
                }
                VarPlayerIntMapSetter.set(player, GauntletVarBits.boss_started, 1)
                telejump(ROOM_LAND)
                BossArenas.enter(player, HunllefScript.KEY)
            }
        }
        return true
    }

    /** Any way out: the kit goes, the barriers show their Enter form again. */
    private fun leave(player: Player) {
        strip(player)
        VarPlayerIntMapSetter.set(player, GauntletVarBits.boss_started, 0)
    }

    /** Takes every kit obj (exact types only) from [player]'s inventory and worn slots. */
    public fun strip(player: Player) {
        val kit = GauntletObjs.kitIds
        var wornChanged = false
        for (slot in player.worn.indices) {
            val obj = player.worn[slot] ?: continue
            if (obj.id in kit) {
                player.worn[slot] = null
                wornChanged = true
            }
        }
        clear(player.inv, kit)
        if (wornChanged) player.rebuildAppearance()
    }

    private fun clear(inv: Inventory, kit: Set<Int>) {
        for (slot in inv.indices) {
            val obj = inv[slot] ?: continue
            if (obj.id in kit) inv[slot] = null
        }
    }

    /* The kill and the chest */

    /**
     * The killing blow: the chest is owed to a living [hero] (only a player in his room can hit him; one who stepped
     * out on that very tick keeps it). False when nothing was owed.
     */
    private fun owe(hero: Player): Boolean {
        // Wiki: "If the player dies as the boss dies, kill count credit will not be awarded."
        if (hero.hitpoints <= 0) return false
        // A shot still in flight when its player left the room (an Escape) kills nothing of theirs.
        if (!inRoom(hero.coords)) return false
        VarPlayerIntMapSetter.set(hero, GauntletVarps.owed, 1)
        VarPlayerIntMapSetter.set(hero, GauntletVarBits.reward_available, 1)
        return true
    }

    private fun blowLanded(npc: org.rsmod.game.entity.Npc, hero: Player) {
        if (owe(hero)) blows[npc] = hero
    }

    /** A hero who died between the killing blow and his death queue: nothing is owed. */
    private fun unowe(hero: Player) {
        VarPlayerIntMapSetter.set(hero, GauntletVarps.owed, 0)
        VarPlayerIntMapSetter.set(hero, GauntletVarBits.reward_available, 0)
    }

    /** His death animation is over: a [hero] owed the chest and still in the room goes to the lobby. */
    private fun won(hero: Player) {
        if (!owed(hero) || hero.hitpoints <= 0 || !inRoom(hero.coords)) return
        leave(hero)
        hero.clearInteraction()
        PathingEntityCommon.telejump(hero, collision, LOBBY)
    }

    private fun owed(player: Player): Boolean = player.vars[GauntletVarps.owed] != 0

    private fun ProtectedAccess.openChest() {
        if (!owed(player)) return
        if (!player.inv.hasFreeSpace()) {
            mes(FULL_MESSAGE)
            return
        }
        // The flag goes first: nothing below can pay twice.
        VarPlayerIntMapSetter.set(player, GauntletVarps.owed, 0)
        VarPlayerIntMapSetter.set(player, GauntletVarBits.reward_available, 0)
        // The boss drop multiplier (default 1x) rolls the chest that many times, as the Barrows chest does; the
        // pet is rolled once a chest.
        val rolls = player.bossDropMultiplier.coerceAtLeast(1)
        for ((obj, count) in (1..rolls).flatMap { roll(player) }) invAddOrDropLogged(objRepo, obj, count)
        if (random.of(PET_ODDS) == 0) player.queue(GauntletQueues.pet_award, 1, PET_KEY)
    }

    /** What one kill's chest pays [player]: shards, two regular rolls, the tertiaries (the pet is queued apart). */
    public fun roll(player: Player): List<Pair<ObjType, Int>> {
        val out = ArrayList<Pair<ObjType, Int>>()
        out += GauntletObjs.shard to random.of(SHARDS)
        repeat(REGULAR_ROLLS) {
            val row = GauntletLoot.regular[random.of(GauntletLoot.regular.size)]
            val type = if (row.noted) objTypes.cert(objTypes[row.obj]) else row.obj
            out += type to random.of(row.min..row.max)
        }
        if (random.of(CLUE_ODDS) == 0) ClueDrops.resolver?.resolve(player, "elite")?.let { out += it to 1 }
        if (random.of(SEED_ODDS) == 0) out += GauntletObjs.weapon_seed to 1
        if (random.of(SEED_ODDS) == 0) out += GauntletObjs.armour_seed to 1
        if (random.of(ENHANCED_ODDS) == 0) out += GauntletObjs.enhanced_seed to 1
        return out
    }

    public companion object {
        private const val OWNER = "crystalline_hunllef"
        /** The lobby (level 1, map probe); the boss room's entry land (its south barrier's inside). */
        public val LOBBY: CoordGrid = CoordGrid(3032, 6127, 1)
        public val ROOM_LAND: CoordGrid = CoordGrid(1911, 5682, 1)
        /** Prifddinas' Gauntlet Portal (map probe): the platform's way back lands beside it. */
        public val PRIF_OUT: CoordGrid = CoordGrid(3229, 6114, 0)

        public fun inRoom(c: CoordGrid): Boolean = c.level == HunllefScript.LEVEL && c.x in 1904..1919 && c.z in 5680..5695

        /** Wiki "Reward Chest (The Gauntlet)". */
        public const val FULL_MESSAGE: String = "You need a free inventory space for whatever you may find in the chest."
        /** Authored (not Wiki). */
        public const val OWED_MESSAGE: String = "Your reward waits in the chest. Claim it before you go in again."
        public const val ITEMS_MESSAGE: String = "You can't take any items into the Gauntlet. Bank them first."
        public const val OUT_MESSAGE: String = "The Hunllef is already out. Try again shortly."

        private val SHARDS = 5..9
        private const val REGULAR_ROLLS = 2
        private const val CLUE_ODDS = 25
        private const val SEED_ODDS = 120
        private const val ENHANCED_ODDS = 2000
        private const val PET_ODDS = 2000
        private const val PET_KEY = "youngllef"
    }
}

/** One row of the chest's regular table: 1/24 each (Wiki). */
internal class GauntletRow(val obj: ObjType, val min: Int, val max: Int, val noted: Boolean)

internal object GauntletLoot : ObjReferences() {
    private fun row(name: String, min: Int, max: Int, noted: Boolean = false) = GauntletRow(find(name), min, max, noted)

    val regular: List<GauntletRow> =
        listOf(
            row("battlestaff", 4, 8, noted = true),
            row("rune_full_helm", 2, 4, noted = true),
            row("rune_chainbody", 1, 2, noted = true),
            row("rune_platebody", 1, 2, noted = true),
            row("rune_platelegs", 1, 2, noted = true),
            row("rune_plateskirt", 1, 2, noted = true),
            row("rune_halberd", 1, 2, noted = true),
            row("rune_pickaxe", 1, 2, noted = true),
            row("dragon_halberd", 1, 1, noted = true),
            row("cosmicrune", 160, 240),
            row("naturerune", 100, 140),
            row("lawrune", 80, 140),
            row("chaosrune", 180, 300),
            row("deathrune", 100, 160),
            row("bloodrune", 80, 140),
            row("mithril_arrow", 800, 1200),
            row("adamant_arrow", 400, 600),
            row("rune_arrow", 200, 300),
            row("dragon_arrow", 30, 85),
            row("uncut_sapphire", 20, 60, noted = true),
            row("uncut_emerald", 10, 50, noted = true),
            row("uncut_ruby", 5, 30, noted = true),
            row("uncut_diamond", 3, 7, noted = true),
            row("coins", 20000, 80000),
        )
}

internal object GauntletObjs : ObjReferences() {
    val helmet = find("gauntlet_helmet_t1")
    val body = find("gauntlet_chestplate_t1")
    val legs = find("gauntlet_platelegs_t1")
    val bow = find("gauntlet_ranged_t3")
    val staff = find("gauntlet_magic_t3")
    val potions = (1..4).map { find("gauntlet_potion_$it") }
    val food = find("gauntlet_food")
    val vial = find("gauntlet_vial_empty")

    val worn: List<Pair<Wearpos, ObjType>> = listOf(Wearpos.Hat to helmet, Wearpos.Torso to body, Wearpos.Legs to legs, Wearpos.RightHand to bow)
    val carried: List<Pair<ObjType, Int>> = listOf(staff to 1, potions[2] to 2, food to 16)

    /** Every kit obj, and the Gauntlet's own vial: what the strip takes. */
    val kitIds: Set<Int> by lazy { (listOf(helmet, body, legs, bow, staff, food, vial) + potions).map { it.id }.toSet() }

    val shard = find("prif_crystal_shard")
    val weapon_seed = find("crystal_seed_old")
    val armour_seed = find("prif_armour_seed")
    val enhanced_seed = find("prif_weapon_seed_enhanced")
}

internal object GauntletLocs : LocReferences() {
    val prif_portal = find("gauntlet_lobby_entrance")
    val lobby_exit = find("gauntlet_lobby_exit")
    val chest_closed = find("gauntlet_chest_closed")
}

internal object GauntletVarBits : VarBitReferences() {
    /** The barriers' multiloc: 1 shows their Escape form. */
    val boss_started = find("gauntlet_boss_started")
    /** The chest's multiloc: 1 shows it closed (Open). */
    val reward_available = find("gauntlet_reward_available")
}

internal object GauntletVarps : VarpReferences() {
    /** Custom (65847, saved): 1 from a kill until the chest pays. */
    val owed = find("hunllef_owed")
}

internal object GauntletQueues : QueueReferences() {
    /** The pets module's award queue (pets_award, arg = pet key in pets.tsv). */
    val pet_award = find("pets_award")
}
