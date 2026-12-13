plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.combat.combatManager)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.spells)
    implementation(projects.api.player)
    implementation(projects.engine.events)
    implementation(projects.engine.game)
    // CrumbleUndeadTest casts through the real OpNpcTHandler and PvN combat; the combat scripts
    // and modules are internal to their projects, so they are loaded by name (server:shared puts
    // every api/content plugin on the classpath, as the quests integration suite relies on).
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.plugin)
    integrationImplementation(projects.server.shared)
    // IceSpellFreezeTest names these scripts and modules directly.
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.combat.combatManager)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(projects.api.weapons)
}
