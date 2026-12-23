package org.rsmod.content.bosses.hydra

import jakarta.inject.Inject
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player

/**
 * The Alchemical Hydra's specials (AlchemicalHydraScript runs them on his special attacks): `hydra_poison`,
 * `hydra_lightning` and `hydra_fire`. A phase change ends what is still running of them ([phaseChanged]: "If the Hydra
 * transitions to the next phase while there is lightning on the field, they will dissipate immediately"; the fire
 * special "ends abruptly", its fires stay).
 */
public class HydraSpecials @Inject constructor() {
    /** [name]: one of AlchemicalHydraScript.SPECIAL_HOOKS, at [target]. */
    public fun run(npc: Npc, target: Player, name: String) {
        // Built in the next step (poison, lightning, fire).
    }

    /** Each tick of his fight. */
    public fun tick(npc: Npc) {}

    /** His phase changed or his fight ended. */
    public fun phaseChanged(npc: Npc) {}
}
