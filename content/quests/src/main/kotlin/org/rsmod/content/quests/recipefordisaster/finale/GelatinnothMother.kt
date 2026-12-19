package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import java.util.WeakHashMap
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
import org.rsmod.api.script.onNpcHit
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
 * OSRS Wiki "Gelatinnoth Mother": six colours in the order of [MotherColour], each hurt by one
 * kind of attack only. Wiki "Gelatinnoth Mother (Nightmare Zone)": the next colour comes every 18 seconds
 * (the quest page says 15 to 20); it is her npc timer, [MotherRules.COLOUR_TICKS]. Her own page: she also
 * "will switch colours after a certain amount of damage/hits is dealt". Wiki "Defeating the
 * Culinaromancer": every attack is two hits, one ranged and one magic, up to 20 each; every 4 ticks.
 *
 * Authored (not Wiki): how much damage that is ([MotherRules.COLOUR_DAMAGE], counted afresh for each colour)
 * and that the next colour then gets its full time; she never uses the melee attack her page lists (the Nightmare Zone page says that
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
    private val owner: FinaleOwner,
) : PluginScript() {
    private val volley by lazy { NpcAttackChoice.Special(MotherRules.SPEED) { npc, target -> volley(npc, target) } }

    // transient: the damage dealt in her colour so far; a boss lives for one fight.
    private val dealt = WeakHashMap<Npc, Int>()

    override fun ScriptContext.startup() {
        // By the type she was spawned as, whatever her colour is now.
        NpcAttackChoosers.register("hundred_minion5_air") { _, _ -> volley }
        for (colour in MotherColour.entries) {
            val form = MotherNpcs.byColour.getValue(colour)
            onModifyNpcHit(form) {
                if (!colour.hurtBy(hit.type, MotherSpells.element(hit))) hit.damage = 0
                owner.refuse(npc, hit)
            }
            onNpcHit(form) { hurt(npc, colour, hit.damage) }
            onAiTimer(form) { nextColour(npc, colour) }
            // Wiki: the quest's Gelatinnoth Mother "does not drop anything".
            onNpcQueue(form, queues.death) { deaths.die(this, MotherRules.drop) }
        }
    }

    private fun hurt(npc: Npc, now: MotherColour, damage: Int) {
        val total = (dealt[npc] ?: 0) + damage
        dealt[npc] = total
        if (!MotherRules.changesEarly(total)) return
        nextColour(npc, now)
        npc.aiTimer(MotherRules.COLOUR_TICKS)
    }

    private fun nextColour(npc: Npc, now: MotherColour) {
        dealt.remove(npc)
        if (npc.hitpoints <= 0) return
        npc.transmog(npcTypes[MotherNpcs.byColour.getValue(now.next)], Int.MAX_VALUE)
    }

    private fun volley(npc: Npc, target: Player) {
        npc.anim(MotherSeqs.volley)
        val (serverDelay, _) = worldRepo.projAnim(npc, target, MotherSpots.volley, projanims.arrow).durations
        val delay = maxOf(1, serverDelay)
        val ranged = if (accuracy.rollRangedAccuracy(npc, target, random)) random.of(0..MotherRules.MAX_HIT) else 0
        val magic = if (accuracy.rollMagicAccuracy(npc, target, random)) random.of(0..MotherRules.MAX_HIT) else 0
        target.queueHit(npc, delay, HitType.Ranged, ranged)
        target.queueHit(npc, delay, HitType.Magic, magic)
    }
}

internal object MotherSpells {
    private val spells: List<ObjType> by lazy {
        listOf(
            objs.spell_wind_strike, objs.spell_wind_bolt, objs.spell_wind_blast, objs.spell_wind_wave, objs.spell_wind_surge,
            objs.spell_water_strike, objs.spell_water_bolt, objs.spell_water_blast, objs.spell_water_wave, objs.spell_water_surge,
            objs.spell_earth_strike, objs.spell_earth_bolt, objs.spell_earth_blast, objs.spell_earth_wave, objs.spell_earth_surge,
            objs.spell_fire_strike, objs.spell_fire_bolt, objs.spell_fire_blast, objs.spell_fire_wave, objs.spell_fire_surge,
        )
    }

    /** The element of the spell that made [hit]; null for other magic and for every other attack. */
    fun element(hit: HitBuilder): SpellElement? {
        val spell = spells.firstOrNull(hit::isSecondaryObj) ?: return null
        return when {
            MagicSpellChecks.isWindSpell(spell) -> SpellElement.Air
            MagicSpellChecks.isWaterSpell(spell) -> SpellElement.Water
            MagicSpellChecks.isEarthSpell(spell) -> SpellElement.Earth
            else -> SpellElement.Fire
        }
    }
}

internal object MotherNpcs : NpcReferences() {
    val white = find("hundred_minion5_air")
    val blue = find("hundred_minion5_water")
    val orange = find("hundred_minion5_melee")
    val brown = find("hundred_minion5_earth")
    val red = find("hundred_minion5_fire")
    val green = find("hundred_minion5_ranged")

    val byColour: Map<MotherColour, NpcType> =
        mapOf(
            MotherColour.White to white,
            MotherColour.Blue to blue,
            MotherColour.Orange to orange,
            MotherColour.Brown to brown,
            MotherColour.Red to red,
            MotherColour.Green to green,
        )
}

internal object MotherSeqs : SeqReferences() {
    val volley = find("horror_dagannoth_rangeattack")
}

internal object MotherSpots : SpotanimReferences() {
    val volley = find("gelatinoth_ranged")
}
