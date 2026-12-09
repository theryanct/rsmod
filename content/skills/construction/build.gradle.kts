plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.map)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(projects.api.net)
    integrationImplementation(libs.rsprot.api)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    implementation(projects.content.other.pets)
    implementation(projects.content.other.skillcapes)
    implementation(projects.content.quests)
}
