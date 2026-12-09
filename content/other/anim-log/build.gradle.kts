plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.netty.buffer)
    implementation(libs.openrs2.cache)
    implementation(projects.api.pluginCommons)
    implementation(projects.engine.annotations)
    integrationImplementation(libs.openrs2.cache)
    integrationImplementation(projects.api.pluginCommons)
}
