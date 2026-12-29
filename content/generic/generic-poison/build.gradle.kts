plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.npc)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.combat.combatWeapon)
    // EmeraldBoltPoisonTest: an emerald bolt's proc rolled by BoltEffects.
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.combat.combatManager)
    integrationImplementation(projects.api.deathPlugin)
    // NpcVenomTest: the kill and drop events of a death by venom.
    integrationImplementation(projects.api.death)
    integrationImplementation(projects.api.spells)
    integrationImplementation(libs.guice)
}
