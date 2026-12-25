package org.rsmod.content.bosses.hespori

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcDropTables
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.interfaces.skill.guides.SkillGuideIds
import org.rsmod.content.interfaces.skill.guides.openSkillGuide
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hespori's hook `hespori_flowers` (specs/hespori.toml), Wiki "Hespori" and "Hespori/Strategies":
 * - His four flower buds: open when he rises, again at 66% and at 33% of his hitpoints; each has 10 hitpoints and dies
 *   to one hit from any weapon, and closes. While one is open he can't be hurt (the toolkit's `shielded_by`).
 * - His cave: in by the Farming Guild's cave entrance (its west wing, behind the guild's own door), out by the cave's
 *   exit (the spec's arena exit). The patch is grown for each player; its Harvest is his arena's entry.
 * - "Clear the Hespori patch to receive its drops": the kill leaves the patch dead for the player who killed him
 *   ([dead], saved, so it waits through a logout); Clear rolls the anima seed and the seed table then, into the
 *   inventory, any that doesn't fit beside the player, and leaves the patch grown again.
 * The owner's rules (not OSRS): no seed, no growing time, no Farming level of its own and no harvest xp; the static cave
 * instead of the 25,000-coin instance.
 * Not built (the Wiki's, named): the Tangleroot pet's chance at Clear (1/(7000 - 25 x Farming level), the pets
 * module's skill-pet roll has no hook for a boss); Resurrect Crops on the dead patch.
 * Authored (no source quoted): the Clear, Rake and Inspect texts below; the flowers' tiles ([FLOWER_SPOTS], another
 * server's code); where the cave entrance lands ([CAVE_IN], proved by HesporiRouteTest).
 */
public class HesporiScript
@Inject
constructor(
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val npcDeath: NpcDeath,
    private val dropTables: NpcDropTables,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val players: PlayerList,
) : PluginScript() {
    private lateinit var events: EventBus

    /** His flowers, one per [FLOWER_SPOTS], and how many times they have opened (1 at his rise, up to 3). */
    private class Fight(val flowers: Array<Npc?> = arrayOfNulls(FLOWER_SPOTS.size), var opened: Int = 0)

    private val fights = IdentityHashMap<Npc, Fight>()

    override fun ScriptContext.startup() {
        events = eventBus
        BossArenas.onSpawn(KEY) { boss -> start(boss) }
        BossArenas.onReset(KEY) { for (boss in fights.keys.toList()) end(boss) }
        onNpcTimer(HesporiTimers.tick) { tick(npc) }
        // Plants: he and his flowers never walk (their types' default Wander would take a flower 5 tiles from its spot,
        // out of reach of a melee player, and he is immune while one is open).
        for (type in listOf(HesporiNpcs.boss, HesporiNpcs.flower_open, HesporiNpcs.flower_closed)) {
            NpcWanderRules.holdInPlace(type.id)
        }
        // He leaves nothing on the floor: his loot is the patch's, at Clear. Owed at once, before his death animation:
        // a cave emptied during it resets the arena, which ends this queue with him.
        onNpcQueue(HesporiNpcs.boss, queues.death) {
            npc.respawns = false
            findHero(players)?.let(::owe)
            npcDeath.deathNoDrops(this)
        }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == MAIN) killed(npc, hero) }
        // A flower dies to any one hit (a miss too), and doesn't fight back.
        onModifyNpcHit(HesporiNpcs.flower_open) { hit.damage = npc.hitpoints }
        onNpcQueue(HesporiNpcs.flower_open, queues.death) { closeFlower(npc) }
        onNpcQueue(HesporiNpcs.flower_open, queues.com_retaliate_player) {}
        onOpLoc1(HesporiLocs.cave_entrance) { enterCave() }
        onOpLoc1(HesporiLocs.plant_dead) { clear() }
        for (weeds in HesporiLocs.weeds) onOpLoc1(weeds) { mes(RAKE_MESSAGE) }
        for (child in HesporiLocs.patch) {
            onOpLoc2(child) { mes(HesporiLocs.inspectText(child)) }
            onOpLoc4(child) { openSkillGuide(SkillGuideIds.FARMING, GUIDE_TAB) }
        }
        onPlayerLogin { showPatch(player) }
    }

    /* The patch */

    private fun ProtectedAccess.enterCave() {
        telejump(CAVE_IN)
        showPatch(player)
        // In the arena before the Harvest (the entry): a watcher who never harvests is the last one out too.
        BossArenas.watchInside(player)
    }

    /** Dead for the player whose kill waits to be cleared, else grown. */
    private fun showPatch(player: Player) {
        val shown = if (player.hesporiDead != 0) PATCH_DEAD else PATCH_GROWN
        if (player.vars[HesporiVarbits.patch] != shown) VarPlayerIntMapSetter.set(player, HesporiVarbits.patch, shown)
    }

    /** A count, not a flag: a hero who still owes a Clear (a kill in someone else's fight) keeps both. */
    private fun owe(hero: Player) {
        hero.hesporiDead = minOf(hero.hesporiDead + 1, MAX_OWED)
        showPatch(hero)
    }

    private fun killed(boss: Npc, hero: Player) {
        end(boss)
        // The kill count message (BossToolkit), with no drops: they come at Clear.
        events.publish(NpcDropsEvent(boss, hero, emptyList()))
    }

    private fun ProtectedAccess.clear() {
        if (player.hesporiDead == 0) {
            showPatch(player)
            return
        }
        // Paid first, so a second click (also in the same tick) finds nothing to pay. One roll per kill owed.
        val owed = player.hesporiDead
        player.hesporiDead = 0
        showPatch(player)
        HesporiClears.paid += owed
        // The boss drop multiplier (default 1x) rolls each kill's loot that many times, anima seed included, as
        // Barrows' chest rolls the whole chest.
        repeat(owed * player.bossDropMultiplier.coerceAtLeast(1)) {
            val anima = ANIMA[random.of(ANIMA.size)]
            give(HesporiObjs.anima.getValue(anima), random.of(1, 2))
            for ((type, count) in dropTables.roll(HESPORI_ID).orEmpty()) give(type, count)
        }
        mes(CLEAR_MESSAGE)
    }

    /** Into the inventory, or beside the player if it doesn't fit; the collection log counts it either way. */
    private fun ProtectedAccess.give(type: ObjType, count: Int) {
        invAddOrDropLogged(objRepo, type, count)
    }

    /* The flowers */

    private fun start(boss: Npc) {
        end(boss)
        val fight = Fight()
        fights[boss] = fight
        openFlowers(boss, fight)
        // A repeating npc timer (never a world queue re-added from its own handler: Skotizo.kt).
        boss.timer(HesporiTimers.tick, 1)
    }

    /** Each tick of his fight: the flowers open again at 66% and at 33% of his hitpoints (once each). */
    private fun tick(boss: Npc) {
        val fight = fights[boss] ?: return boss.clearTimer(HesporiTimers.tick)
        if (!boss.isSlotAssigned || boss.hitpoints <= 0) return
        val full = boss.baseHitpointsLvl.coerceAtLeast(1)
        val due =
            when {
                boss.hitpoints * 3 <= full -> 3
                boss.hitpoints * 3 <= full * 2 -> 2
                else -> 1
            }
        if (due > fight.opened) openFlowers(boss, fight, opened = due)
    }

    private fun openFlowers(boss: Npc, fight: Fight, opened: Int = 1) {
        fight.opened = opened
        for (i in FLOWER_SPOTS.indices) {
            fight.flowers[i]?.let(::remove)
            // From his spawn tile, not where he stands: wherever anything put him, his flowers keep their spots.
            val flower = place(HesporiNpcs.flower_open, boss.spawnCoords.translate(FLOWER_SPOTS[i].first, FLOWER_SPOTS[i].second))
            if (opened > 1) flower.anim(HesporiSeqs.healer_dead_to_alive)
            fight.flowers[i] = flower
        }
    }

    /** An open flower died: it closes where it stood. */
    private fun closeFlower(flower: Npc) {
        for (fight in fights.values) {
            val i = fight.flowers.indexOfFirst { it === flower }
            if (i < 0) continue
            remove(flower)
            val closed = place(HesporiNpcs.flower_closed, flower.coords)
            closed.anim(HesporiSeqs.healer_alive_to_dead)
            fight.flowers[i] = closed
            return
        }
        remove(flower)
    }

    private fun end(boss: Npc) {
        if (boss.isSlotAssigned) boss.clearTimer(HesporiTimers.tick)
        val fight = fights.remove(boss) ?: return
        for (flower in fight.flowers) flower?.let(::remove)
    }

    private fun place(type: NpcType, at: CoordGrid): Npc {
        val npc = Npc(npcTypes[type], at)
        npcRepo.add(npc, Int.MAX_VALUE)
        npc.baseHitpointsLvl = FLOWER_HITPOINTS
        npc.hitpoints = FLOWER_HITPOINTS
        return npc
    }

    private fun remove(npc: Npc) {
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    public companion object {
        public const val KEY: String = "hespori"
        public const val MAIN: String = "hespori"
        /** His npc id: his seed table's in drop_tables.tsv. */
        public const val HESPORI_ID: Int = 8583
        /** Wiki: "Each bud has 10 hitpoints". */
        public const val FLOWER_HITPOINTS: Int = 10
        /** Kills owed at most (far past any real wait between a kill and its Clear). */
        private const val MAX_OWED = 1000

        /** The patch's multiloc (farming_transmit_j): 7 fully grown, 8 dead (the cache's children). */
        public const val PATCH_GROWN: Int = 7
        public const val PATCH_DEAD: Int = 8

        /** The Farming guide's special tab (the anima seeds' rows; Farming.kt guideTab). */
        private const val GUIDE_TAB = 8

        /** From his south-west tile (he is 3 wide): three tiles out from each corner. Another server's code. */
        public val FLOWER_SPOTS: List<Pair<Int, Int>> = listOf(-3 to -3, 5 to -3, -3 to 5, 5 to 5)

        /** Where the guild's cave entrance lands, by the cave's exit (another server's code, HesporiRouteTest). */
        public val CAVE_IN: CoordGrid = CoordGrid(1247, 10081, 0)

        /** Wiki drops: one of the three anima seeds, 1-2, each a third of the time. */
        public val ANIMA: List<String> = listOf("attas_seed", "iasor_seed", "kronos_seed")

        public const val CLEAR_MESSAGE: String = "You clear the patch and find some seeds among Hespori's remains."
        public const val RAKE_MESSAGE: String = "This patch doesn't need weeding right now."
    }
}

/** Test seam: how many kills' loot Clear paid out (HesporiFightTest counts a double click). */
public object HesporiClears {
    @Volatile public var paid: Int = 0
}

/** "Dead, not yet cleared": kills owed a Clear, custom varp 65846 (world range; saved, Perm by default). */
internal var Player.hesporiDead: Int by intVarp(HesporiVarps.dead)

internal object HesporiVarpBuilds : VarpBuilder() {
    init {
        build("hespori_dead")
    }
}

/** Public for HesporiFightTest (the saved count and the patch's view). */
public object HesporiVarps : VarpReferences() {
    val dead = find("hespori_dead")
}

public object HesporiVarbits : VarBitReferences() {
    val patch = find("farming_transmit_j")
}

/** Custom timer 65737 (world range): each tick of his fight. */
internal object HesporiTimers : TimerReferences() {
    val tick = find("hespori_tick")
}

internal object HesporiNpcs : NpcReferences() {
    val boss = find("hespori")
    val flower_open = find("hespori_healer_active")
    val flower_closed = find("hespori_healer_inactive")
}

/**
 * His reach: he is rooted in his patch (the Wiki's strategy fights him from anywhere in the cave) and never walks, so
 * his type's default reach of 1 would have him walk up to a player like a melee npc, and take his flowers with him.
 * [REACH] covers the whole cave from his spawn: its walls (x 1236-1260, z 10074-10100) are at most 12 tiles from his
 * 3x3 edge (1246-1248, 10086-10088).
 */
public object HesporiReachEditor : NpcEditor() {
    public const val REACH: Int = 12

    init {
        edit(HesporiNpcs.boss) { attackRange = REACH }
    }
}

internal object HesporiSeqs : SeqReferences() {
    val healer_alive_to_dead = find("hespori_healer_alive_to_dead")
    val healer_dead_to_alive = find("hespori_healer_dead_to_alive")
}

internal object HesporiObjs : ObjReferences() {
    val anima: Map<String, ObjType> = HesporiScript.ANIMA.associateWith { find(it) }
}

internal object HesporiLocs : LocReferences() {
    val cave_entrance = find("kebos_farming_guild_hespori_entrance")
    val plant_dead = find("hespori_plant_dead")
    val weeds = listOf(find("hespori_patch_weeds_3"), find("hespori_patch_weeds_2"), find("hespori_patch_weeds_1"))

    private const val PATCH = "This is a Hespori patch. The soil has not been treated."

    /** The patch's children (each binds Inspect and Guide; a plain list, as [weeds], so the op scan sees the loop). */
    val patch: List<LocType> =
        listOf(
            find("hespori_patch_weeds_3"),
            find("hespori_patch_weeds_2"),
            find("hespori_patch_weeds_1"),
            find("hespori_patch_weeded"),
            find("hespori_patch_seed"),
            find("hespori_plant_1"),
            find("hespori_plant_2"),
            find("hespori_plant_fullygrown"),
            find("hespori_plant_dead"),
        )

    /** Each child's Inspect text, by its place in [patch]. */
    private val inspectTexts: List<String> =
        listOf(
            "$PATCH The patch needs weeding.",
            "$PATCH The patch needs weeding.",
            "$PATCH The patch needs weeding.",
            "$PATCH The patch is empty and weeded.",
            "$PATCH The patch has something growing in it.",
            "$PATCH The patch has something growing in it.",
            "$PATCH The patch has something growing in it.",
            "$PATCH The patch is fully grown.",
            "$PATCH Hespori lies dead in it: clear it to collect its seeds.",
        )

    fun inspectText(child: LocType): String = inspectTexts[patch.indexOfFirst { it.id == child.id }]
}
