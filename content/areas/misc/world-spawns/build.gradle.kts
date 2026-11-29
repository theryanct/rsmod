plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // WorldBoundNpcSpawnsTest: reads the booted server's event bus and the npc symbols.
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.module)
    integrationImplementation(projects.server.shared)
}
