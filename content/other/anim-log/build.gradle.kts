plugins {
    id("base-conventions")
}

dependencies {
    implementation(libs.netty.buffer)
    implementation(libs.openrs2.cache)
    implementation(projects.api.pluginCommons)
    implementation(projects.engine.annotations)
}
