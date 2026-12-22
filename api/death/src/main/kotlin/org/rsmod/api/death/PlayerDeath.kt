package org.rsmod.api.death

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlin.math.abs
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.jingles
import org.rsmod.api.config.refs.midis
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.deathResetTimers
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.freeze.unstun
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.basePrayerLvl
import org.rsmod.api.player.vars.intVarp
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid

@Singleton
public class PlayerDeath
@Inject
constructor(
    private val statTypes: StatTypeList,
    private val npcList: NpcList,
    private val npcHitModifier: NpcHitModifier,
) {
    private var Player.specialAttackType by intVarp(varps.sa_attack)

    /**
     * Where a minigame sends its dead instead of Lumbridge (e.g. Castle Wars: the team's respawn
     * room). Returns null when [player] isn't in that minigame. Asked when the death starts.
     */
    public fun interface Respawn {
        public fun respawn(player: Player): CoordGrid?
    }

    private val respawns = java.util.concurrent.CopyOnWriteArrayList<Respawn>()

    /**
     * A death that doesn't happen (e.g. Karamja Elite's daily Fight Cave resurrection): asked when
     * the death starts; true spares [player], who is restored to full health and stats instead.
     */
    public fun interface Reprieve {
        public fun spare(player: Player): Boolean
    }

    private val reprieves = java.util.concurrent.CopyOnWriteArrayList<Reprieve>()

    /**
     * Content state a death ends (e.g. a potion effect the Wiki says resets on death): called for
     * every registered [Reset] as [player] respawns. Not called when a [Reprieve] spares them.
     */
    public fun interface Reset {
        public fun reset(player: Player)
    }

    private val resets = java.util.concurrent.CopyOnWriteArrayList<Reset>()

    /** Registers a [Reset] (content startup); every registered one runs on each death. */
    public fun registerReset(reset: Reset) {
        resets += reset
    }

    /** Registers a [Reprieve] (content startup); the first that spares the player wins. */
    public fun registerReprieve(reprieve: Reprieve) {
        reprieves += reprieve
    }

    /** Registers a [Respawn] (content startup); the first non-null answer wins. */
    public fun registerRespawn(respawn: Respawn) {
        respawns += respawn
    }

    public suspend fun death(access: ProtectedAccess) {
        access.deathSequence()
    }

    private suspend fun ProtectedAccess.deathSequence() {
        if (reprieves.any { it.spare(player) }) {
            combatClearQueue()
            clearQueue(queues.death)
            statRestoreAll(statTypes.values)
            return
        }
        val respawn =
            respawns.firstNotNullOfOrNull { it.respawn(player) } ?: CoordGrid(0, 50, 50, 21, 18)
        val randomRespawn = mapFindSquareLineOfWalk(respawn, minRadius = 0, maxRadius = 2)
        stopAction()
        retribution()
        delay(2)
        anim(seqs.human_death)
        delay(4)
        combatClearQueue()
        clearQueue(queues.death)
        midiSong(midis.stop_music)
        midiJingle(jingles.death_jingle_2)
        mes("Oh dear, you are dead!")
        telejump(randomRespawn ?: respawn)
        resetAnim()
        // TODO: Drop death invs, etc.
        resetPlayerState(statTypes)
        restoreToplevelTabs(
            components.toplevel_target_pvp_icons,
            components.toplevel_target_side1,
            components.toplevel_target_side2,
            components.toplevel_target_side4,
            components.toplevel_target_side5,
            components.toplevel_target_side6,
            components.toplevel_target_side9,
            components.toplevel_target_side8,
            components.toplevel_target_side7,
            components.toplevel_target_side10,
            components.toplevel_target_side11,
            components.toplevel_target_side12,
            components.toplevel_target_side13,
        )
    }

    /**
     * Wiki "Retribution": on death, nearby enemies take up to floor(base Prayer / 4) damage (0s
     * included). "Nearby" is taken as the 8 tiles around the player and "enemies" as npcs with an
     * Attack op. Not built: its graphic, and the vengeance / recoil exceptions (no PvP here).
     */
    private fun ProtectedAccess.retribution() {
        if (player.vars[varbits.retribution] != 1) {
            return
        }
        val max = player.basePrayerLvl / 4
        val centre = player.coords
        for (npc in npcList) {
            if (npc.hitpoints <= 0 || npc.coords.level != centre.level) continue
            if (abs(npc.coords.x - centre.x) > 1 || abs(npc.coords.z - centre.z) > 1) continue
            if (npc.visType.op.none { it.equals("Attack", ignoreCase = true) }) continue
            val damage = minOf(random.of(0, max), npc.hitpoints)
            npc.queueHit(
                delay = 1,
                type = HitType.Typeless,
                damage = damage,
                modifier = npcHitModifier,
            )
        }
    }

    private fun ProtectedAccess.resetPlayerState(stats: StatTypeList) {
        player.disablePrayers()
        player.deathResetTimers()
        player.unstun()
        // OSRS: dying cures poison and venom (immunity is lost too).
        player.setPoisonValue(0)

        player.specialAttackType = 0
        player.skullIcon = null

        rebuildAppearance()

        camReset()
        for (reset in resets) reset.reset(player)
        statRestoreAll(stats.values)
        minimapReset()
    }
}
