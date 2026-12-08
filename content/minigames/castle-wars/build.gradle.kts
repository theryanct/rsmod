plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.death)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.spells)
    implementation(projects.engine.events)
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.config)
    integrationImplementation(projects.api.death)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.engine.events)
}
