plugins {
    id("base-conventions")
}

dependencies {
    implementation(projects.api.combat.combatManager)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.spells)
    implementation(projects.api.player)
    implementation(projects.engine.events)
    implementation(projects.engine.game)
}
