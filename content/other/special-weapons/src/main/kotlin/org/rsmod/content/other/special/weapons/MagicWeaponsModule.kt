package org.rsmod.content.other.special.weapons

import org.rsmod.api.weapons.WeaponMap
import org.rsmod.content.other.special.weapons.magic.PoweredStaffWeapons
import org.rsmod.content.other.special.weapons.magic.TumekensShadowWeapons
import org.rsmod.plugin.module.PluginModule

class MagicWeaponsModule : PluginModule() {
    override fun bind() {
        addSetBinding<WeaponMap>(TumekensShadowWeapons::class.java)
        addSetBinding<WeaponMap>(PoweredStaffWeapons::class.java)
        // The Gauntlet's crystal staves and bows (both kinds in one map).
        addSetBinding<WeaponMap>(GauntletWeapons::class.java)
    }
}
