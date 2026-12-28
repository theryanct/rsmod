package org.rsmod.content.bosses.bryophyta

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.random.GameRandom
import org.rsmod.api.random.shuffledBySeed
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.WeaponCategory
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Bryophyta, the moss giant boss (OSRS Wiki "Bryophyta", Strategy). Arena, stats, drops and KC come
 * from specs/bryophyta.toml (per Ryan: no mossy key, the gate just opens); this script is her hook
 * `bryophyta_growthlings`:
 * - She never moves. Out of melee reach she casts magic; in reach she melees or casts (the Wiki
 *   gives no split: bryophyta.toml `[estimates] in_reach_melee_percent`). Protection prayers block
 *   her fully.
 * - Once she has lost about 25% of her hitpoints, each attack she makes or takes has a 1/5 chance
 *   to summon three growthlings: one batch at a time, about 20 ticks apart. While they live she
 *   takes no damage except poison/venom (typeless hits).
 * - Growthlings only take damage from an axe (not battleaxes, the blessed or zombie axe) or
 *   secateurs / magic secateurs. The log pile in her lair hands out a bronze axe.
 * Poison (8) is generic (content/generic poison.tsv).
 */
public class BryophytaScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val npcTypes: NpcTypeList,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    /** Live growthlings per Bryophyta (identity), and the map clock of her last summon. */
    private val growthlings = java.util.IdentityHashMap<Npc, MutableList<Npc>>()
    private val lastSummon = java.util.IdentityHashMap<Npc, Int>()

    private val inReachMeleePercent by lazy {
        val spec = BossSpecLoader.loadAll().first { it.key == KEY }
        (spec.estimates["in_reach_melee_percent"] as Number).toInt()
    }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register(BRYOPHYTA) { npc, target -> chooseAttack(npc, target) }
        onEvent<NpcAttackHitEvent> { if (npc.type.internalName == BRYOPHYTA) maybeSummon(npc, target) }
        // The toolkit owns her onNpcHit: add the "being attacked" roll through its hooks.
        BossHitHooks.register(BRYOPHYTA, "bryophyta:growthlings") {
            if (hit.isFromPlayer) hit.resolvePlayerSource(players)?.let { maybeSummon(npc, it) }
        }
        onModifyNpcHit(BryophytaNpcs.bryophyta) { shieldedByGrowthlings(npc, hit) }
        onModifyNpcHit(BryophytaNpcs.growthling) { cutOnlyByAxe(hit) }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == BRYOPHYTA) despawnGrowthlings(npc) }
        BossArenas.onReset(KEY) { for (boss in growthlings.keys.toList()) despawnGrowthlings(boss) }
        onOpLoc1(BryophytaLocs.axe_logs) { takeAxe() }
    }

    /* Style: stationary, magic out of reach */

    private fun chooseAttack(npc: Npc, target: Player): NpcAttackChoice? {
        if (!BossArenas.isBoss(npc)) return null
        // She never walks: an ap range across the whole lair.
        npc.interaction?.apRange = STATIONARY_REACH
        val melee = NpcAttackChoosers.meleeReach(npc, target) && random.of(100) < inReachMeleePercent
        return if (melee) NpcAttackChoice.Melee() else MAGIC
    }

    /* Growthlings */

    private fun maybeSummon(npc: Npc, target: Player) {
        if (!BossArenas.isBoss(npc) || npc.hitpoints <= 0) return
        if (npc.hitpoints * 4 > npc.baseHitpointsLvl * 3) return
        if (growthlings[npc]?.any(::alive) == true) return
        val last = lastSummon[npc]
        if (last != null && npc.currentMapClock - last < SUMMON_COOLDOWN) return
        if (random.of(SUMMON_CHANCE) != 0) return
        lastSummon[npc] = npc.currentMapClock
        val type = npcTypes[BryophytaNpcs.growthling]
        val batch = ArrayList<Npc>()
        for (spot in spotsAround(npc).shuffledBySeed(random.of(Int.MAX_VALUE).toLong()).take(GROWTHLINGS)) {
            val growthling = Npc(type, spot)
            npcRepo.add(growthling, GROWTHLING_TICKS)
            growthling.opPlayer2(target, aiInteractions)
            batch += growthling
        }
        growthlings[npc] = batch
        target.mes("Bryophyta summons growthlings to protect her!")
    }

    /** Free tiles in the ring just outside her footprint. */
    private fun spotsAround(npc: Npc): List<CoordGrid> {
        val size = npc.visType.size
        val base = npc.coords
        val out = ArrayList<CoordGrid>()
        for (x in -1..size) for (z in -1..size) {
            if (x in 0 until size && z in 0 until size) continue
            val c = base.translate(x, z)
            if (collision[c.x, c.z, c.level] and BLOCKING == 0) out += c
        }
        return out
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun shieldedByGrowthlings(npc: Npc, hit: HitBuilder) {
        if (hit.type == HitType.Typeless) return
        if (growthlings[npc]?.any(::alive) == true) hit.damage = 0
    }

    private fun cutOnlyByAxe(hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val uid = hit.sourceUid ?: return
        val player = PlayerUid(uid).resolve(players) ?: return
        val weapon = player.righthand?.let { objTypes[it] }
        val name = weapon?.internalName.orEmpty()
        val axe = weapon != null && weapon.weaponCategory == WeaponCategory.Axe.id && NOT_AXES.none { it in name }
        if (axe || "secateurs" in name) return
        hit.damage = 0
        player.mes("You need an axe or secateurs to cut down the growthling.")
    }

    private fun despawnGrowthlings(boss: Npc) {
        for (g in growthlings.remove(boss).orEmpty()) if (alive(g)) npcRepo.del(g, Int.MAX_VALUE)
        lastSummon.remove(boss)
    }

    /* The log pile: a bronze axe for the growthlings */

    private fun ProtectedAccess.takeAxe() {
        if (invAddOrDrop(objRepo, BryophytaObjs.bronze_axe)) mes("You take a bronze axe from the pile of logs.")
    }

    private companion object {
        const val KEY = "bryophyta"
        const val BRYOPHYTA = "gb_mossgiant"
        /** Wiki infobox: magic max hit 10, attack speed 6. */
        val MAGIC = NpcAttackChoice.Magic(maxHit = 10, speed = 6)
        const val STATIONARY_REACH = 16
        const val SUMMON_CHANCE = 5
        const val SUMMON_COOLDOWN = 20
        const val GROWTHLINGS = 3
        /** Growthlings live until killed, the boss dies or the arena resets (5 minutes as a cap). */
        const val GROWTHLING_TICKS = 500
        /** Axe-category weapons the Wiki says do not work on growthlings. */
        val NOT_AXES = listOf("battleaxe", "blessed", "zombie")
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

internal object BryophytaNpcs : NpcReferences() {
    val bryophyta = find("gb_mossgiant")
    val growthling = find("gb_growthling")
}

internal object BryophytaLocs : LocReferences() {
    val axe_logs = find("gb_log_withaxe")
}

internal object BryophytaObjs : ObjReferences() {
    val bronze_axe = find("bronze_axe")
}
