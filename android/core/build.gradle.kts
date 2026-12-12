plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
dependencies { testImplementation("junit:junit:4.13.2") }
tasks.register<JavaExec>("replay") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("luls.mileage.core.ReplayKt")
    args(project.findProperty("fixture") ?: "../../contracts/fixtures/synthetic-equator.csv")
}
