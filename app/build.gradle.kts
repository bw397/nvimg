import org.jreleaser.model.Active
import org.jreleaser.model.Distribution

plugins {
    application
    alias(libs.plugins.jreleaser)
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
    implementation(libs.gson)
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
// Newer JVMs also warn of its native code unless it's granted access.
val javafxOptions = listOf("--add-modules=javafx.controls", "--enable-native-access=javafx.graphics")

// msgpack uses sun.misc.Unsafe, which Java 24 on warns about. Java 21 lacks the option to allow it, so
// would refuse to start without IgnoreUnrecognizedVMOptions.
val unsafeOptions = listOf("-XX:+IgnoreUnrecognizedVMOptions", "--sun-misc-unsafe-memory-access=allow")

class JavafxModules(
    @get:Classpath val jars: FileCollection,
    @get:Input val javafxOptions: List<String>,
) : CommandLineArgumentProvider {
    override fun asArguments() =
        listOf("--module-path=${jars.asPath}") + javafxOptions
}

tasks.named<JavaExec>("run") {
    jvmArgumentProviders.add(JavafxModules(
        configurations.runtimeClasspath.get().filter { it.name.startsWith("javafx-") }, javafxOptions))
    // Resolve file arguments relative to the project root rather than app/.
    workingDir = rootDir
}

tasks.named<CreateStartScripts>("startScripts") {
    defaultJvmOpts = listOf("--module-path=__APP_HOME__/lib") + javafxOptions + unsafeOptions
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

// The version, for the About dialog.
tasks.named<ProcessResources>("processResources") {
    val values = mapOf("version" to version.toString())
    inputs.properties(values)
    filesMatching("**/version.properties") {
        expand(values)
    }
}

distributions {
    main {
        contents {
            from(rootProject.file("LICENSE"))
        }
    }
}

// An archive holds JavaFX for the platform it was built on, so name it after that.
val releasePlatform = when (javafxPlatform) {
    "win" -> "windows-x86_64"
    "mac" -> "osx-x86_64"
    "mac-aarch64" -> "osx-aarch_64"
    "linux-aarch64" -> "linux-aarch_64"
    else -> "linux-x86_64"
}

// Classify the archives only, not the distribution, which would also rename installDist's directory.
tasks.named<Tar>("distTar") {
    archiveClassifier = releasePlatform
    archiveExtension = "tar.gz"
    compression = Compression.GZIP
}
tasks.named<Zip>("distZip") {
    archiveClassifier = releasePlatform
}

// Publishes to GitHub releases: ./gradlew jreleaserRelease, with JRELEASER_GITHUB_TOKEN set.
jreleaser {
    gitRootSearch = true

    project {
        name = "nvimg"
        description = "A simple graphical window for Neovim, with clickable tabs"
        authors = listOf("bw397")
        copyright = "2026 bw397"
        license = "MIT"
        links {
            homepage = "https://github.com/bw397/nvimg"
        }
        languages {
            java {
                version = "21"
            }
        }
    }

    release {
        github {
            repoOwner = "bw397"
            name = "nvimg"
            tagName = "v{{projectVersion}}"
            changelog {
                formatted = Active.ALWAYS
            }
        }
    }

    distributions {
        create("nvimg") {
            distributionType = Distribution.DistributionType.JAVA_BINARY
            for (task in listOf("distTar", "distZip")) {
                artifact {
                    path = tasks.named<AbstractArchiveTask>(task).flatMap { it.archiveFile }
                    platform = releasePlatform
                }
            }
        }
    }
}

tasks.matching { it.name.startsWith("jreleaser") }.configureEach {
    // Otherwise a real release straight after a dry run counts as up to date, and does nothing.
    outputs.upToDateWhen { false }
    // Read the token, dry-run setting and Git HEAD afresh every time.
    notCompatibleWithConfigurationCache("JReleaser reads its environment while configuring")
}

for (task in listOf("jreleaserRelease", "jreleaserFullRelease")) {
    tasks.named(task) { dependsOn("build") }
}
