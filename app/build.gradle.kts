plugins {
    application
}

repositories {
    mavenCentral()
}

// JavaFX has native code, so publishes separate jars for each platform. (The usual
// org.openjfx.javafxplugin would select them, but breaks with Gradle's configuration cache.)
val javafxPlatform = run {
    val os = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch") in listOf("aarch64", "arm64")
    when {
        "windows" in os -> "win"
        "mac" in os -> if (arm) "mac-aarch64" else "mac"
        else -> if (arm) "linux-aarch64" else "linux"
    }
}

dependencies {
    for (module in listOf("base", "graphics", "controls")) {
        implementation("org.openjfx:javafx-$module:${libs.versions.javafx.get()}:$javafxPlatform@jar")
    }
    implementation(libs.msgpack.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

application {
    applicationName = "nvimg"
    mainClass = "com.github.bw397.App"
}

// JavaFX must be loaded as modules, or it warns of an "Unsupported JavaFX configuration".
// Everything else stays on the classpath, as msgpack isn't a module.
class JavafxModules(@get:Classpath val jars: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() =
        listOf("--module-path=${jars.asPath}", "--add-modules=javafx.controls")
}

tasks.named<JavaExec>("run") {
    jvmArgumentProviders.add(JavafxModules(
        configurations.runtimeClasspath.get().filter { it.name.startsWith("javafx-") }))
    // Resolve file arguments relative to the project root rather than app/.
    workingDir = rootDir
}

tasks.named<CreateStartScripts>("startScripts") {
    defaultJvmOpts = listOf("--module-path=__APP_HOME__/lib", "--add-modules=javafx.controls")
    doLast {
        // Gradle has no way to refer to the install directory, so fill it in afterwards.
        val scripts = this as CreateStartScripts
        scripts.unixScript.writeText(
            scripts.unixScript.readText().replace("__APP_HOME__", "'\"\$APP_HOME\"'"))
        scripts.windowsScript.writeText(
            scripts.windowsScript.readText().replace("__APP_HOME__", "%APP_HOME%"))
    }
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
