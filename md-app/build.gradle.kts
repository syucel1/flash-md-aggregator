plugins {
    application
}

description = "Process entry points: normaliser, engine shard, gateway, and a single-JVM dev stack."

dependencies {
    implementation(project(":md-normaliser"))
    implementation(project(":md-engine"))
    implementation(project(":md-gateway"))
    implementation(project(":md-replication"))
    implementation(project(":md-transport-chronicle"))
    implementation(project(":md-adapter-sim"))
    implementation(project(":md-adapter-lseg"))
    implementation(project(":md-adapter-360t"))
    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass.set("com.turing.md.app.Launcher")
    @Suppress("UNCHECKED_CAST")
    applicationDefaultJvmArgs = rootProject.extra["chronicleJvmArgs"] as List<String>
}
