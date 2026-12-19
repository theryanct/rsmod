package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.rsmod.plugin.scripts.PluginScript

/**
 * What `combat = true` loads into a playthrough's world (manager 12-09: world loaded these by
 * reflection for ASoH's Sigmund). By class name: server:shared puts every plugin on this classpath,
 * and the modules are internal to their own packages. A missing class fails loudly (no silent fight
 * without combat).
 */
internal object CombatScripts {
    /** Player-vs-npc and npc-vs-player combat, retaliation, weapon styles/types, specials, the combat tab. */
    private val SCRIPTS =
        listOf(
            "org.rsmod.api.combat.scripts.PvNCombatScript",
            "org.rsmod.api.combat.scripts.NvPCombatScript",
            "org.rsmod.api.combat.scripts.NpcRetaliateScript",
            "org.rsmod.api.combat.scripts.PlayerRetaliateScript",
            "org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript",
            "org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript",
            "org.rsmod.api.specials.scripts.SpecialAttackScript",
            "org.rsmod.api.specials.scripts.SpecialEnergyScript",
            "org.rsmod.content.interfaces.combat.tab.CombatTabScript",
            // Every combat spell's own attack; without it a cast ends in "nothing happens".
            "org.rsmod.api.spells.attack.scripts.SpellAttackScript",
            "org.rsmod.api.hit.plugin.PlayerHitScript",
            "org.rsmod.api.hit.plugin.NpcHitScript",
            "org.rsmod.api.death.plugin.NpcDeathScript",
            // pray(...) and fights' food: the real prayer tab (+ drain) and eating.
            "org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript",
            "org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript",
            "org.rsmod.content.generic.food.Eating",
            // The child injector (combat modules' bindings) for pray().
            "org.rsmod.content.quests.playthrough.ChildInjectorProbe",
        )

    /** The combat bindings and both special-attack modules (the registry and its content). */
    val MODULES =
        listOf(
            // AttackStyles/AttackTypes as single instances: WeaponAttackTypesScript fills them at
            // startup and PvN reads them (without it each got its own: "lateinit property
            // weaponTypes has not been initialized", CI 48426464387).
            "org.rsmod.api.combat.weapon.WeaponModule",
            "org.rsmod.api.combat.CombatModule",
            "org.rsmod.api.specials.SpecialAttackModule",
            "org.rsmod.content.other.special.attacks.SpecialAttackModule",
            // The spell attacks' registry and its content.
            "org.rsmod.api.spells.attack.SpellAttackModule",
            "org.rsmod.content.skills.magic.spell.attacks.SpellAttacksModule",
            // PrayerRepository (the prayer tab's components -> prayers).
            "org.rsmod.content.interfaces.prayer.tab.PrayerModule",
        )

    @Suppress("UNCHECKED_CAST")
    val scripts: List<KClass<out PluginScript>> by lazy {
        SCRIPTS.map { name -> (Class.forName(name) as Class<out PluginScript>).kotlin }
    }
}
