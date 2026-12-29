plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.fastutil)
    implementation(projects.api.pluginCommons)
    // Monster Examine: npc attack style / max hit / speed.
    implementation(projects.api.combat.combatCommons)
    implementation(projects.api.combat.combatScripts)
    implementation(projects.api.combatMaxhit)
    implementation(projects.api.spells)
    implementation(projects.api.spellsRunes)
    implementation(projects.content.generic.genericPoison)
    // WildernessLevel: the one Wilderness check every teleport shares.
    implementation(projects.content.other.teleportJewellery)
    // Wine of Zamorak taken by hand (ObjTakenEvent).
    implementation(projects.api.objPlugin)
    // TelegrabTargetTest drives Telekinetic Grab through the real OpObjTHandler.
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    // KourendCastleTeleportTest reads the cache MagicSpell (level, xp, runes).
    integrationImplementation(projects.api.combat.combatCommons)
}
