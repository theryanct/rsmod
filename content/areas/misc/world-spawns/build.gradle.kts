plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    // WikiAggressionTest: the real NvP combat script and the player hit queue.
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.player)
    // MultiNpcCombatTest: the real player hunt and the npc registry.
    integrationImplementation(projects.api.gameProcess)
    integrationImplementation(projects.api.registry)
    integrationImplementation(libs.fastutil)
    integrationImplementation(projects.api.spells)
}
