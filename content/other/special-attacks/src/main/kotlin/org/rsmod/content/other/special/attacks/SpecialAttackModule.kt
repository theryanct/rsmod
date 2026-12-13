package org.rsmod.content.other.special.attacks

import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.content.other.special.attacks.boost.MoreStatBoostSpecialAttacks
import org.rsmod.content.other.special.attacks.boost.StatBoostSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.BloodMoonMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.DarklightSpecialAttack
import org.rsmod.content.other.special.attacks.melee.DragonLongswordSpecialAttack
import org.rsmod.content.other.special.attacks.melee.GraniteMaulSpecialAttack
import org.rsmod.content.other.special.attacks.melee.MoreMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.StandardMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.SweepingMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.ranged.StandardRangedSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.GodswordSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.VoidwakerSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.DarkBowSpecialAttack
import org.rsmod.plugin.module.PluginModule

class SpecialAttackModule : PluginModule() {
    override fun bind() {
        addSetBinding<SpecialAttackMap>(StatBoostSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(MoreStatBoostSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(DarkBowSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(DragonLongswordSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(StandardMeleeSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(MoreMeleeSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(GraniteMaulSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(SweepingMeleeSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(BloodMoonMeleeSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(StandardRangedSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(VoidwakerSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(GodswordSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(DorgeshuunSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(DarklightSpecialAttack::class.java)
    }
}
