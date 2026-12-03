description = "Cross-host replication of md.* streams over TCP, on the transport API (design doc 04, OQ-3)."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testImplementation(project(":md-client"))
    testRuntimeOnly(libs.logback.classic)
}
