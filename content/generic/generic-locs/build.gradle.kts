plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // BankStones reads a full route (RouteFactory's Route) to tell which bank a player stands on.
    implementation(projects.engine.routefinder)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.engine.routefinder)
}
