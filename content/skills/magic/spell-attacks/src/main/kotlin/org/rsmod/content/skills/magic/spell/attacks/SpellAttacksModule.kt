package org.rsmod.content.skills.magic.spell.attacks

import org.rsmod.api.spells.attack.SpellAttackMap
import org.rsmod.content.skills.magic.spell.attacks.ancient.IceSpells
import org.rsmod.content.skills.magic.spell.attacks.ancient.ShadowSpells
import org.rsmod.content.skills.magic.spell.attacks.standard.CrumbleUndeadSpell
import org.rsmod.content.skills.magic.spell.attacks.standard.CurseSpells
import org.rsmod.content.skills.magic.spell.attacks.standard.ElementalSpells
import org.rsmod.plugin.module.PluginModule

class SpellAttacksModule : PluginModule() {
    override fun bind() {
        addSetBinding<SpellAttackMap>(ElementalSpells::class.java)
        addSetBinding<SpellAttackMap>(CurseSpells::class.java)
        addSetBinding<SpellAttackMap>(CrumbleUndeadSpell::class.java)
        addSetBinding<SpellAttackMap>(IceSpells::class.java)
        addSetBinding<SpellAttackMap>(ShadowSpells::class.java)
    }
}
