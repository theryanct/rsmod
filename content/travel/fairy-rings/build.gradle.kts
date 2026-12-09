plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.type.typeSymbols)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
}
