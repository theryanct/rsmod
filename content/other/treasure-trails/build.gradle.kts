plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.music)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.type.typeSymbols)
    implementation(projects.api.player)
    implementation(projects.api.script)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.pluginCommons)
}
