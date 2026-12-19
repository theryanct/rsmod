package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.magic.MagicSpellChecks
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Gelatinnoth Mother, the finale's fifth boss.
 *
 * OSRS Wiki "Gelatinnoth Mother": six colours in the order of [MotherColours.ALL], each hurt by one
 * kind of attack only. Wiki "Gelatinnoth Mother (Nightmare Zone)": the next colour comes every 18 seconds
 * (the quest page says 15 to 20); it is her npc timer, [MotherColours.TICKS]. Wiki "Defeating the
 * Culinaromancer": every attack is two hits, one ranged and one magic, up to 20 each; every 4 ticks.
 *
 * Authored (not Wiki): she never uses the melee attack her page lists (the Nightmare Zone page says that
 * version can't), her reach (npc_hybrid.tsv), damage that is neither melee, ranged nor a spell (recoil,
 * poison) does nothing, and the colour that counts is the one she has when the attack is made, not when
 * it lands.
 */
class GelatinnothMother
@Inject
constructor(
    private val random: GameRandom,
    private val accuracy: AccuracyFormulae,
    private val worldRepo: WorldRepository,
    private val npcTypes: NpcTypeList,
    private val deaths: FinaleDeaths,
) : PluginScript() {
    private val volley by lazy { NpcAttackChoice.Special(SPEED) { npc, target -> volley(npc, target) } }

    override fun ScriptContext.startup() {
        // By the type she was spawned as, whatever her colour is now.
        NpcAttackChoosers.register("hundred_minion5_air") { _, _ -> volley }
        for (colour in MotherColours.ALL) {
            onModifyNpcHit(colour.npc) { if (!colour.hurtBy(hit)) hit.damage = 0 }
            onAiTimer(colour.npc) { nextColour(npc) }
            // Wiki: the quest's Gelatinnoth Mother "does not drop anything".
            onNpcQueue(colour.npc, queues.death) { deaths.die(this) }
        }
    }

    private fun nextColour(npc: Npc) {
        if (npc.hitpoints <= 0) return
        val now = MotherColours.ALL.indexOfFirst { it.npc.id == npc.visType.id }
        val next = MotherColours.ALL[(now + 1) % MotherColours.ALL.size]
        npc.transmog(npcTypes[next.npc], Int.MAX_VALUE)
    }

    private fun volley(npc: Npc, target: Player) {
        npc.anim(MotherSeqs.volley)
        val (serverDelay, _) = worldRepo.projAnim(npc, target, MotherSpots.volley, projanims.arrow).durations
        val delay = maxOf(1, serverDelay)
        val ranged = if (accuracy.rollRangedAccuracy(npc, target, random)) random.of(0..MAX_HIT) else 0
        val magic = if (accuracy.rollMagicAccuracy(npc, target, random)) random.of(0..MAX_HIT) else 0
        target.queueHit(npc, delay, HitType.Ranged, ranged)
        target.queueHit(npc, delay, HitType.Magic, magic)
    }

    private companion object {
        const val SPEED = 4
        const val MAX_HIT = 20
    }
}

/** One of her colours: the npc that shows it and the only attack that hurts it. */
internal class MotherColour(val npc: NpcType, val hurtBy: (HitBuilder) -> Boolean)

internal object MotherColours {
    /** 18 seconds. */
    const val TICKS = 30

    private val spells: List<ObjType> by lazy {
        listOf(
            objs.spell_wind_strike, objs.spell_wind_bolt, objs.spell_wind_blast, objs.spell_wind_wave, objs.spell_wind_surge,
            objs.spell_water_strike, objs.spell_water_bolt, objs.spell_water_blast, objs.spell_water_wave, objs.spell_water_surge,
            objs.spell_earth_strike, objs.spell_earth_bolt, objs.spell_earth_blast, objs.spell_earth_wave, objs.spell_earth_surge,
            objs.spell_fire_strike, objs.spell_fire_bolt, objs.spell_fire_blast, objs.spell_fire_wave, objs.spell_fire_surge,
        )
    }

    private fun spell(isElement: (ObjType) -> Boolean): (HitBuilder) -> Boolean = { hit ->
        hit.type == HitType.Magic && spells.any { isElement(it) && hit.isSecondaryObj(it) }
    }

    /** The Wiki's order: white, blue, orange, brown, red, green. */
    val ALL: List<MotherColour> by lazy {
        listOf(
            MotherColour(MotherNpcs.white, spell(MagicSpellChecks::isWindSpell)),
            MotherColour(MotherNpcs.blue, spell(MagicSpellChecks::isWaterSpell)),
            MotherColour(MotherNpcs.orange) { it.type == HitType.Melee },
            MotherColour(MotherNpcs.brown, spell(MagicSpellChecks::isEarthSpell)),
            MotherColour(MotherNpcs.red, spell(MagicSpellChecks::isFireSpell)),
            MotherColour(MotherNpcs.green) { it.type == HitType.Ranged },
        )
    }
}

internal object MotherNpcs : NpcReferences() {
    val white = find("hundred_minion5_air")
    val blue = find("hundred_minion5_water")
    val orange = find("hundred_minion5_melee")
    val brown = find("hundred_minion5_earth")
    val red = find("hundred_minion5_fire")
    val green = find("hundred_minion5_ranged")
}

internal object MotherSeqs : SeqReferences() {
    val volley = find("horror_dagannoth_rangeattack")
}

internal object MotherSpots : SpotanimReferences() {
    val volley = find("gelatinoth_ranged")
}
