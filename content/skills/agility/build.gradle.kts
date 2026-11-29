plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.rsprot.api)
    implementation(projects.api.pluginCommons)
    implementation(projects.content.other.skillcapes)
    integrationImplementation(libs.fastutil)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.map)
    // AgilityLocReachSweepTest: loc names -> ids (NameMapping via SymbolModule), as QuestLocReachSweepTest.
    integrationImplementation(projects.server.shared)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(libs.guice)
}
