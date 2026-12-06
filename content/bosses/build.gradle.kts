plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.npc)
    // Auto protection prayer goes through the prayer tab's own toggle (requirements, drain, overhead).
    implementation(projects.content.interfaces.prayerTab)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.content.interfaces.prayerTab)
}
