plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // WorldBoundNpcSpawnsTest: starts every content script (server/shared pulls in all of content).
    integrationImplementation(libs.classgraph)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.module)
    integrationImplementation(projects.engine.plugin)
    integrationImplementation(projects.server.shared)
}
