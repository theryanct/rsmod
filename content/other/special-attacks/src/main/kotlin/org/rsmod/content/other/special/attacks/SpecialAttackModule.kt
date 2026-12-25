package org.rsmod.content.other.special.attacks

import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.content.other.special.attacks.boost.MoreStatBoostSpecialAttacks
import org.rsmod.content.other.special.attacks.boost.StatBoostSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.BindingSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.BloodMoonMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.BloodSacrificeSpecialAttack
import org.rsmod.content.other.special.attacks.melee.DarklightSpecialAttack
import org.rsmod.content.other.special.attacks.melee.DragonLongswordSpecialAttack
import org.rsmod.content.other.special.attacks.melee.GraniteMaulSpecialAttack
import org.rsmod.content.other.special.attacks.melee.HastaBlessedSwordSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.MoreMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.StandardMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.SweepingMeleeSpecialAttacks
import org.rsmod.content.other.special.attacks.ranged.StandardRangedSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.GodswordSpecialAttacks
import org.rsmod.content.other.special.attacks.melee.VirulenceSpecialAttack
import org.rsmod.content.other.special.attacks.melee.VirulenceWeapon
import org.rsmod.content.other.special.attacks.melee.VoidwakerSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.DarkBowSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipeSpecialAttack
import org.rsmod.content.other.special.attacks.ranged.ToxicBlowpipeWeapons
import org.rsmod.api.weapons.WeaponMap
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
        addSetBinding<SpecialAttackMap>(BindingSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(DorgeshuunSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(DarklightSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(HastaBlessedSwordSpecialAttacks::class.java)
        addSetBinding<SpecialAttackMap>(VirulenceSpecialAttack::class.java)
        addSetBinding<SpecialAttackMap>(BloodSacrificeSpecialAttack::class.java)
        // Virulence's buff rides on the noxious halberd's normal attack.
        addSetBinding<WeaponMap>(VirulenceWeapon::class.java)
        // The loaded blowpipes fire their own darts and spend their scales.
        addSetBinding<SpecialAttackMap>(ToxicBlowpipeSpecialAttack::class.java)
        addSetBinding<WeaponMap>(ToxicBlowpipeWeapons::class.java)
    }
}
