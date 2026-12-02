description = "md-client: Java library for algos and quant models - local aggregated book mirror, views, forward curves."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testImplementation(project(":md-engine"))
    testRuntimeOnly(libs.logback.classic)
}
