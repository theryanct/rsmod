package org.rsmod.content.bosses.demonicgorilla

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.NpcRespawnedEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMisses
import org.rsmod.content.bosses.toolkit.BossPrayerSwitch
import org.rsmod.content.bosses.toolkit.BossStyleForms
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcStateEvents
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Demonic gorillas' own parts (specs/demonic_gorilla.toml runs their stats, attacks, drops and the boulder's turn).
 * Wiki "Demonic gorilla" and "Demonic gorilla/Strategies":
 * - His prayer: one of melee, ranged, magic, complete immunity. Which of his colour's three ids he is shows it (the cache
 *   draws the overhead: DemonicGorillaFightTest reads each id's icon). He spawns as one of them, praying that. After
 *   "having been dealt damage at least four times, alongside a total of 70 damage in the style(s) it is not protecting
 *   against" he prays the style of the hit that took it there ([PRAYER], minHits 4) and becomes that id ([FORMS]); the
 *   players attacking him "will end combat" and must click him again.
 * - His attack style is his own, kept apart from his prayer: random at spawn, and after three missed hits in a row (no
 *   damage, "regardless if the player's protection prayer blocked them or not") he screams "Rhaaaaaaa!" and takes one of
 *   the other two at random ([MISSES]). The boulder doesn't count.
 * - `gorilla_boulder` (an attack of his ranged or magic style only): a shadow on the target's tile; the boulder lands
 *   there boulder_land_ticks later (estimate) from the world queue, and a player still on it loses 33% of current
 *   hitpoints.
 * Not built (rsmod-backlog#1472, see the spec's header): Verac's set through his prayer (no npc has Verac's effect yet), burn
 * cleared on a prayer change, the style reset out of combat, the anti-safespot change in melee.
 */
public class DemonicGorillaScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val worldQueues: WorldQueueList,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    /** His attack style, by npc (his prayer is [PRAYER]'s). */
    private val styles = java.util.IdentityHashMap<Npc, HitType>()

    private lateinit var prayer: BossPrayerSwitch

    override fun ScriptContext.startup() {
        prayer = BossPrayerSwitch(STYLES, SWITCH_DAMAGE, pauseTicks = 0, minHits = SWITCH_HITS) { npc, style ->
            FORMS.show(npc, style, npcTypes)
            npc.anim(GorillaSeqs.smash_chest)
        }
        onEvent<NpcStateEvents.Create> { if (isGorilla(npc)) spawned(npc) }
        onEvent<NpcRespawnedEvent> { if (isGorilla(npc)) spawned(npc) }
        for (type in GorillaNpcs.all) onModifyNpcHit(type) { playerHit(npc, hit) }
        onEvent<NpcAttackHitEvent> { if (isGorilla(npc)) attacked(npc, target, type, damage) }
        onEvent<BossHookEvent> {
            if (name != BOULDER_HOOK || !isGorilla(npc)) return@onEvent
            boulder(target)
            answer()
        }
        onEvent<NpcKilledEvent> { if (isGorilla(npc)) end(npc) }
        live = this@DemonicGorillaScript
    }

    private fun isGorilla(npc: Npc): Boolean = npc.type.internalName in FORMS.names

    /** He prays as the id he spawned as (a respawn has cleared any transform) and takes a random style. */
    private fun spawned(npc: Npc) {
        end(npc)
        val base = checkNotNull(FORMS.styleOf(npc.type.internalName ?: return))
        prayer.start(npc, base)
        setStyle(npc, STYLES[random.of(STYLES.size)])
        // The spec engine clears every boss's attack limit on the same spawn (BossSpecAttacks.registerLimitClear), in
        // whichever order the scripts started: his style's limit goes back on the next tick, before his first attack.
        worldQueues.add(1) { styles[npc]?.let { BossAttackLimits.limit(npc, ATTACKS_OF.getValue(it)) } }
    }

    private fun end(npc: Npc) {
        prayer.stop(npc)
        MISSES.reset(npc)
        styles.remove(npc)
        BossAttackLimits.limit(npc, null)
        NpcApRanges.clear(npc)
    }

    /* Player hits: his prayer */

    private fun playerHit(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer || hit.type == HitType.Typeless || npc.hitpoints <= 0) return
        if (prayer.protecting(npc) == null) spawned(npc)
        if (prayer.blocks(npc, hit.type)) hit.damage = 0
        val source = hit.sourceUid?.let { PlayerUid(it).resolve(players) }
        if (prayer.hurt(npc, hit.type, minOf(hit.damage, npc.hitpoints))) endCombatWith(npc, source)
    }

    /** "the player(s) attacking it will end combat": each player whose interaction is with him. */
    private fun endCombatWith(npc: Npc, source: Player?) {
        source?.clearInteraction()
        for (player in players) {
            if ((player.interaction as? InteractionNpc)?.target === npc) player.clearInteraction()
        }
    }

    /* His attacks: his style */

    private fun attacked(npc: Npc, target: Player, type: HitType, damage: Int) {
        if (type == HitType.Typeless) return
        if (MISSES.record(npc, missed = damage <= 0 || protects(target, type))) {
            val now = styles[npc]
            val others = STYLES.filter { it != now }
            setStyle(npc, others[random.of(others.size)])
            npc.say(SCREAM)
        }
    }

    /** The player prays against [type]: the hit does nothing (StandardPlayerHitModifier: 100% for an npc's hit). */
    private fun protects(target: Player, type: HitType): Boolean =
        when (type) {
            HitType.Melee -> target.vars[varbits.protect_from_melee] == 1
            HitType.Ranged -> target.vars[varbits.protect_from_missiles] == 1
            HitType.Magic -> target.vars[varbits.protect_from_magic] == 1
            HitType.Typeless -> false
        }

    private fun setStyle(npc: Npc, style: HitType) {
        styles[npc] = style
        MISSES.reset(npc)
        BossAttackLimits.limit(npc, ATTACKS_OF.getValue(style))
        // His reach: melee walks him in, his rock and orb fly from where he stands (GorillaReachEditor's 10).
        if (style == HitType.Melee) NpcApRanges[npc] = 1 else NpcApRanges.clear(npc)
    }

    /* The boulder */

    private fun boulder(target: Player) {
        val tile = target.coords
        world.spotanimMap(GorillaSpots.shadow, tile, height = 0, delay = 0)
        worldQueues.add(estimate("boulder_land_ticks")) { land(tile) }
    }

    private fun land(tile: CoordGrid) {
        world.spotanimMap(GorillaSpots.boulder_splash, tile, height = 0, delay = 0)
        for (player in players) {
            if (player.coords != tile || player.hitpoints <= 0) continue
            // "Players will take 33% of their health as damage": of their current hitpoints.
            player.queueHit(delay = 0, type = HitType.Typeless, damage = player.hitpoints * BOULDER_PERCENT / 100)
        }
    }

    /** Tests: his prayer. */
    public val prayerSwitch: BossPrayerSwitch
        get() = prayer

    /** Tests: his attack style, and the misses in a row so far. */
    public fun style(npc: Npc): HitType? = styles[npc]

    public fun misses(npc: Npc): Int = MISSES.count(npc)

    /** Tests: [npc] takes [style] as his attack style now. */
    public fun startStyle(npc: Npc, style: HitType) {
        setStyle(npc, style)
    }

    public companion object {
        /** Tests: the script the game booted. */
        @Volatile public var live: DemonicGorillaScript? = null
        public const val KEY: String = "demonic_gorilla"
        public const val BOULDER_HOOK: String = "gorilla_boulder"
        public const val SCREAM: String = "Rhaaaaaaa!"

        /** "dealt damage at least four times ... a total of 70 damage". */
        public const val SWITCH_HITS: Int = 4
        public const val SWITCH_DAMAGE: Int = 70
        /** "missed hits ... three (3)". */
        public const val MISSES_TO_CHANGE: Int = 3
        /** "Players will take 33% of their health as damage". */
        public const val BOULDER_PERCENT: Int = 33

        private val STYLES = listOf(HitType.Melee, HitType.Ranged, HitType.Magic)

        /** One id per prayer, per colour (cache npc names). */
        public val FORMS: BossStyleForms =
            BossStyleForms(
                listOf(
                    mapOf(HitType.Melee to "mm2_demon_gorilla_1_melee", HitType.Ranged to "mm2_demon_gorilla_1_ranged", HitType.Magic to "mm2_demon_gorilla_1_magic"),
                    mapOf(HitType.Melee to "mm2_demon_gorilla_2_melee", HitType.Ranged to "mm2_demon_gorilla_2_ranged", HitType.Magic to "mm2_demon_gorilla_2_magic"),
                )
            )
        public val MISSES: BossMisses = BossMisses(MISSES_TO_CHANGE)

        /** The spec's attacks of each style; the boulder goes with ranged and magic ("only used when ... Ranged or Magic"). */
        private val ATTACKS_OF: Map<HitType, Set<String>> =
            mapOf(HitType.Melee to setOf("punch"), HitType.Ranged to setOf("rock", "boulder"), HitType.Magic to setOf("orb", "boulder"))

        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }

        private fun estimate(name: String): Int = (ESTIMATES.getValue(name) as Number).toInt()
    }
}

/**
 * His six ids get the spec's ranged and magic reach (rock and orb, range 10): the cache gives them 1, so every style
 * walked him up to the player. His melee style walks him in by its own ap range (NpcApRanges 1, his script).
 */
internal object GorillaReachEditor : NpcEditor() {
    private const val REACH = 10

    init {
        for (id in GorillaNpcs.all) edit(id) { attackRange = REACH }
    }
}

internal object GorillaNpcs : NpcReferences() {
    val all =
        listOf(
            find("mm2_demon_gorilla_1_melee"), find("mm2_demon_gorilla_1_ranged"), find("mm2_demon_gorilla_1_magic"),
            find("mm2_demon_gorilla_2_melee"), find("mm2_demon_gorilla_2_ranged"), find("mm2_demon_gorilla_2_magic"),
        )
}

internal object GorillaSeqs : SeqReferences() {
    /** The chest beat: his boulder (the spec's anim) and each change of prayer ("pounding its chest"). */
    val smash_chest = find("demonic_gorilla_smash_chest")
}

internal object GorillaSpots : SpotanimReferences() {
    /** Estimate: no boulder or shadow graphic of the gorillas' own in the cache; these are the forks' choice. */
    val shadow = find("myarm_rock_roc_travel")
    val boulder_splash = find("castlewars_catapult_splash")
}
