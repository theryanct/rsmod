plugins {
    id("base-conventions")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // Npc.attackRate() for the attack-cadence check.
    implementation(projects.api.combat.combatCommons)
}
