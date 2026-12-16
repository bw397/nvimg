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

fun javafxJars(platform: String) = listOf("base", "graphics", "controls").map {
    dependencies.create("org.openjfx:javafx-$it:${libs.versions.javafx.get()}:$platform@jar")
}

dependencies {
    javafxJars(javafxPlatform).forEach { implementation(it) }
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
    // JavaFX is found on the module path, and its jars' names vary by platform. The script needn't.
    classpath = classpath!!.filter { !it.name.startsWith("javafx-") }
    defaultJvmOpts = listOf("--module-path=__APP_HOME__/lib") + javafxOptions + unsafeOptions
    val version = version.toString()
    val updateSh = file("src/scripts/update.sh")
    val updateBat = file("src/scripts/update.bat")
    val detachSh = file("src/scripts/detach.sh")
    inputs.property("version", version)
    inputs.files(updateSh, updateBat, detachSh)
    doLast {
        // Adds a script after a line that should be in another.
        fun String.add(script: File, line: String): String {
            check(line in this) { "Gradle's start script has changed: it doesn't contain $line" }
            val eol = if ("\r\n" in this) "\r\n" else "\n"
            val added = script.readLines().joinToString(eol).replace("__VERSION__", version)
            return replaceFirst(line, line + eol + added)
        }
        // Replaces a line with a script.
        fun String.replaceLine(line: String, script: File): String {
            check(line in this) { "Gradle's start script has changed: it doesn't contain $line" }
            val eol = if ("\r\n" in this) "\r\n" else "\n"
            return replaceFirst(line, script.readLines().joinToString(eol))
        }
        // Gradle has no way to refer to the install directory, so fill it in afterwards.
        val scripts = this as CreateStartScripts
        scripts.unixScript.writeText(
            scripts.unixScript.readText().replace("__APP_HOME__", "'\"\$APP_HOME\"'")
                .add(updateSh, "APP_HOME=\$( cd -P \"\${APP_HOME:-./}..\" > /dev/null "
                    + "&& printf '%s\\n' \"\$PWD\" ) || exit")
                .replaceLine("exec \"\$JAVACMD\" \"\$@\"", detachSh))
        scripts.windowsScript.writeText(
            scripts.windowsScript.readText().replace("__APP_HOME__", "%APP_HOME%")
                .add(updateBat, "for %%i in (\"%APP_HOME%\") do set APP_HOME=%%~fi"))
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

// What each platform that JavaFX supports is called in a release.
val releasePlatforms = mapOf(
    "linux" to "linux-x86_64",
    "linux-aarch64" to "linux-aarch_64",
    "mac" to "osx-x86_64",
    "mac-aarch64" to "osx-aarch_64",
    "win" to "windows-x86_64",
)

// An archive for each platform, whichever this is: only the JavaFX jars differ.
val releaseArchives = releasePlatforms.map { (platform, releasePlatform) ->
    val contents = copySpec {
        into("nvimg-$version")
        with(distributions.main.get().contents)
        if (platform != javafxPlatform) {
            exclude("**/javafx-*-$javafxPlatform.jar")
            into("lib") {
                from(configurations.detachedConfiguration(*javafxJars(platform).toTypedArray()))
            }
        }
    }
    val archiveTasks = buildList<TaskProvider<out AbstractArchiveTask>> {
        add(tasks.register<Zip>("releaseZip-$releasePlatform"))
        if (platform != "win") {
            add(tasks.register<Tar>("releaseTar-$releasePlatform") {
                archiveExtension = "tar.gz"
                compression = Compression.GZIP
            })
        }
    }
    for (task in archiveTasks) {
        task.configure {
            archiveBaseName = "nvimg"
            archiveClassifier = releasePlatform
            with(contents)
        }
    }
    releasePlatform to archiveTasks
}.toMap()

tasks.register("releaseArchives") {
    group = "distribution"
    description = "Builds the archives to release, for every platform."
    dependsOn(releaseArchives.values)
}

// Those are instead of these, which would be for this platform alone.
for (task in listOf("distTar", "distZip")) {
    tasks.named(task) { enabled = false }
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
            for ((releasePlatform, archiveTasks) in releaseArchives) {
                for (task in archiveTasks) {
                    artifact {
                        path = task.flatMap { it.archiveFile }
                        platform = releasePlatform
                    }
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
    tasks.named(task) { dependsOn("build", "releaseArchives") }
}
