package org.rsmod.api.combat

import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences

/**
 * Brutal dragons (OSRS Wiki "Brutal green/blue/red/black dragon"): melee, magic and dragonfire. "The
 * dragons will use Melee if an opponent walks close to them. They do not move to attack with Melee":
 * so melee in reach, magic everywhere else within their range (`npc_hybrid.tsv`).
 *
 * Their dragonfire ([Dragonfire]) stays at melee distance; the Wiki's long-range fire isn't built
 * (rsmod-backlog#1283).
 */
public object BrutalDragons {
    /** Wiki max hit of the magic attack, by npc. Attack speed 4 for all of them. */
    public val magicMaxHits: Map<String, Int> =
        mapOf(
            "brut_green_dragon" to 18,
            "ds2_brut_green_dragon" to 18,
            "kourend_blue_dragon" to 21,
            "brutal_blue_dragon_tapoyauik" to 21,
            "kourend_red_dragon" to 22,
            "ds2_brut_red_dragon" to 22,
            "kourend_black_dragon" to 29,
            "ds2_brut_black_dragon" to 29,
        )

    private const val ATTACK_SPEED = 4

    internal fun register() {
        for ((name, maxHit) in magicMaxHits) {
            // Wiki: black "resembles Iban Blast", red "the same model as Fire Blast". Nothing is said
            // about green and blue; they get the Fire Blast that a caster of their max hit gets.
            val black = name.endsWith("black_dragon")
            val magic =
                NpcAttackChoice.Magic(
                    maxHit = maxHit,
                    speed = ATTACK_SPEED,
                    anim = BrutalDragonSeqs.cast,
                    travel = if (black) BrutalDragonSpots.black_travel else null,
                    impact = if (black) BrutalDragonSpots.black_impact else null,
                )
            NpcAttackChoosers.register(name) { npc, target ->
                if (NpcAttackChoosers.meleeReach(npc, target)) NpcAttackChoice.Melee else magic
            }
        }
    }
}

internal object BrutalDragonSeqs : SeqReferences() {
    /** On the dragons' own rig (frame skeleton 1080, like dragon_ready). */
    val cast = find("brut_dragon_casting")
}

internal object BrutalDragonSpots : SpotanimReferences() {
    val black_travel = find("ibanblast_travel")
    val black_impact = find("ibanblast_impact")
}
