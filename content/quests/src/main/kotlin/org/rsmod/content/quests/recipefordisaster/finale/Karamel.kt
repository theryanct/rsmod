package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Karamel, the finale's third boss.
 *
 * OSRS Wiki "Karamel": from afar her magic hits twice for up to 7, drains stats, briefly stuns and
 * empties run and special attack energy, with the shout "Semolina-go!". Next to her she mostly uses her
 * ranged attack instead, up to 20, with the animation of Karil's crossbow. Both every 3 ticks.
 * Wiki "Karamel (Nightmare Zone)": the drain is 3 levels. Wiki "Nightmare Zone": for Prayer, it stops at
 * 3 or less.
 * Wiki "Defeating the Culinaromancer": the freeze stops the player's attack.
 *
 * Authored (not Wiki): which stats (all the combat ones and Prayer), that each stops at 3 or less as
 * Prayer does, that the stun also holds the player still (the Nightmare Zone page says that version's
 * doesn't), the spell's hits landing after 2 ticks, her reach (npc_hybrid.tsv), that the spell always takes
 * effect (the Wiki calls her ranged attack "very inaccurate", and her "incredibly inaccurate" without
 * saying with what), the 2-tick freeze, 1 attack in 3 being the spell next to her, and the spell's look.
 */
class Karamel
@Inject
constructor(private val random: GameRandom, private val deaths: FinaleDeaths) : PluginScript() {
    private var Player.specialEnergy by intVarp(varps.sa_energy)

    private val crossbow by lazy {
        NpcAttackChoice.Ranged(maxHit = KaramelRules.MAX_BOLT, speed = KaramelRules.SPEED, anim = KaramelSeqs.shoot, travel = KaramelSpots.bolt)
    }
    private val semolina by lazy { NpcAttackChoice.Special(KaramelRules.SPEED) { npc, target -> semolina(npc, target) } }

    override fun ScriptContext.startup() {
        NpcAttackChoosers.register("hundred_minion3") { npc, target ->
            val close = NpcAttackChoosers.meleeReach(npc, target)
            if (KaramelRules.casts(close) { random.of(it) }) semolina else crossbow
        }
        onNpcQueue(RfdFinaleNpcs.karamel, queues.death) { deaths.die(this, KaramelRules.drop) }
    }

    private fun semolina(npc: Npc, target: Player) {
        npc.anim(KaramelSeqs.cast)
        npc.say("Semolina-go!")
        target.spotanim(KaramelSpots.ice)
        repeat(KaramelRules.SPELL_HITS) {
            target.queueHit(npc, HIT_DELAY, HitType.Magic, random.of(0..KaramelRules.MAX_SPELL))
        }
        for (stat in drained) {
            val lost = target.stat(stat) - KaramelRules.drained(target.stat(stat))
            if (lost > 0) target.statSub(stat, constant = lost, percent = 0)
        }
        target.runEnergy = 0
        target.specialEnergy = 0
        if (target.freeze(FREEZE_TICKS, source = npc)) {
            target.abortRoute()
            target.clearInteraction()
        }
    }

    private companion object {
        const val HIT_DELAY = 2
        const val FREEZE_TICKS = 2
        val drained by lazy {
            listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic, stats.prayer)
        }
    }
}

internal object KaramelSeqs : SeqReferences() {
    val shoot = find("barrows_repeating_crossbow_fire")
    val cast = find("zaros_vertical_casting")
}

internal object KaramelSpots : SpotanimReferences() {
    val bolt = find("karamel_ranged")
    val ice = find("ice_barrage_impact")
}
