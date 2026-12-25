plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.combat.combatManager)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.weapons)
    // PoweredStaffWeapons: a "(full)" trident's charges packed into the obj vars.
    implementation(projects.engine.utilsBits)
    // GauntletWeaponsTest: the staves and the bow in a real fight (PvN combat, the weapon registry).
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.specials)
    integrationImplementation(projects.api.weapons)
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.spells)
    integrationImplementation(libs.guice)
    integrationImplementation(libs.rsprot.api)
}
