description = "JMH micro benchmarks. Run with ./gradlew :md-bench:jmh [-Pjmh.include=Regex]"

dependencies {
    implementation(project(":md-schema"))
    implementation(libs.jmh.core)
    annotationProcessor(libs.jmh.annprocess)
}

tasks.register<JavaExec>("jmh") {
    group = "benchmark"
    description = "Runs JMH benchmarks in this module."
    dependsOn("classes")
    mainClass.set("org.openjdk.jmh.Main")
    classpath = sourceSets["main"].runtimeClasspath
    val include = (project.findProperty("jmh.include") as String?) ?: ".*"
    args(include, "-f", "1", "-wi", "3", "-i", "5", "-prof", "gc")
}
