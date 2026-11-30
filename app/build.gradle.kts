import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    id("com.github.triplet.play") version "3.10.0"
}

// Helper to run git commands
fun runGitCommand(vararg args: String): String {
    try {
        // Use Java's ProcessBuilder so we don't depend on Gradle Exec services at configuration time
        val command = listOf("git", *args)
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.waitFor()
        return if (exitCode == 0) output else ""
    } catch (_: Exception) {
        // If git isn't available or something fails, return empty string
        return ""
    }
}

// Get commit count for versionCode, safe fallback when git isn't available or output is invalid
fun gitCommitCount(default: Int = 1): Int {
    val out = runGitCommand("rev-list", "--count", "HEAD").trim()
    return out.toIntOrNull() ?: default
}

// Get "major.minor" from the latest tag (fallback if none), e.g. "v1.8.0" or "1.8.0" -> "1.8"
fun gitMajorMinorOrDefault(): String {
    val tag = runGitCommand("describe", "--tags", "--abbrev=0").removePrefix("v")
    val parts = tag.split(".")
    return if (parts.size >= 2) "${parts[0]}.${parts[1]}" else "0.0"
}

// versionName as major.minor.buildNumber, e.g. "1.8.41" — buildNumber is the total commit count,
// so it strictly increases with every commit the same way versionCode does.
fun gitVersionName(buildNumber: Int): String = "${gitMajorMinorOrDefault()}.$buildNumber"
// Kotlin
tasks.register("runPythonScript") {
    doLast {
        // Candidate interpreter locations to check (Homebrew M1/M2, Intel, system, and PATH fallback)
        val candidates = listOf(
            "/opt/homebrew/bin/python3",
            "/usr/local/bin/python3",
            "/usr/bin/python3",
            "python3"
        )

        // Find a candidate that returns a zero exit code for `--version` quickly
        val pythonCmd: String? = candidates.firstOrNull { cmd ->
            try {
                val p = ProcessBuilder(listOf(cmd, "--version"))
                    .redirectErrorStream(true)
                    .start()
                if (!p.waitFor(3, TimeUnit.SECONDS)) {
                    p.destroy()
                    false
                } else {
                    p.exitValue() == 0
                }
            } catch (_: Exception) {
                false
            }
        }

        if (pythonCmd == null) {
            logger.warn("No python3 interpreter found (checked /opt/homebrew/bin, /usr/local/bin, /usr/bin, and PATH). Skipping banner generation.")
            return@doLast
        }

        logger.lifecycle("Using python interpreter: $pythonCmd")

        val scriptFile = file("../tools/generate_banner_png.py")
        if (!scriptFile.exists()) {
            logger.lifecycle("Banner generation script not found at ${scriptFile.absolutePath}; skipping.")
            return@doLast
        }

        // Run the python script using ProcessBuilder directly to avoid Gradle treating non-zero exit as exception
        try {
            val pb = ProcessBuilder(listOf(pythonCmd, scriptFile.absolutePath))
            pb.redirectErrorStream(false)
            val process = pb.start()

            val stdoutBytes = process.inputStream.readAllBytes()
            val stderrBytes = process.errorStream.readAllBytes()

            // wait with timeout
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                logger.warn("Banner generation timed out after 60s. Process destroyed.")
                return@doLast
            }

            val exitCode = process.exitValue()
            val stdout = String(stdoutBytes)
            val stderr = String(stderrBytes)

            if (exitCode != 0) {
                logger.warn("Python script exited with code $exitCode")
                logger.warn("Interpreter used: $pythonCmd")
                logger.warn("Script: ${scriptFile.absolutePath}")
                if (stdout.isNotBlank()) logger.warn("stdout:\n$stdout")
                if (stderr.isNotBlank()) logger.warn("stderr:\n$stderr")
                logger.warn("Continuing build despite banner script failure. If you want the build to fail on script errors, adjust the task.")
            } else {
                logger.lifecycle("Banner generation succeeded. Output:\n$stdout")
            }
        } catch (e: Exception) {
            logger.warn("Exception while running banner generation script: ${e.message}")
            // don't fail the build; just warn
        }
    }
}

tasks.register("printVersion") {
    doLast {
        println("Version Code: ${android.defaultConfig.versionCode}")
        println("Version Name: ${android.defaultConfig.versionName}")
    }
}

// Load keystore properties (created by CI from secrets) if present — parse manually to avoid java.* imports
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProps: Map<String, String> = if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                key to value
            } else null
        }
        .toMap()
} else emptyMap()

// Helper function to get keystore property with optional default
fun keystoreProp(key: String, default: String? = null): String? = keystoreProps[key] ?: default

android {
    namespace = "com.fiospace.bitcointicker"
    compileSdk = 36

    // compute a stable base version from git and use flavor offsets to guarantee uniqueness
    val baseVersion = gitCommitCount()

    defaultConfig {
        applicationId = "com.fiospace.bitcointicker"
        minSdk = 26
        targetSdk = 36
        // keep a readable base versionCode for simple debug builds
        versionCode = baseVersion
        versionName = gitVersionName(baseVersion)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val storeFilePath = keystoreProp("storeFile") ?: "keystore.jks"
            storeFile = file(storeFilePath)
            storePassword = keystoreProp("storePassword")
            keyAlias = keystoreProp("keyAlias")
            keyPassword = keystoreProp("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 shrinking + obfuscation (Play flagged "Obfuscation 1%"). Keep rules: proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_10
        targetCompatibility = JavaVersion.VERSION_1_10
    }
}

dependencies {

    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)
    implementation(libs.retrofit)
    implementation(libs.converter.gson)
    implementation(libs.gson)
    implementation(libs.logging.interceptor)
    implementation(libs.play.services.location)
    implementation(libs.preference)
    //implementation(files("/Users/jtashiro/AndroidStudioProjects/bitcoin_price_fetcher2/build/libs/bitcoin_price_fetcher-1.0.jar"))
    //implementation(fileTree(dir: 'libs', include: ['*.jar']))
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))

    implementation(libs.leanback)
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

// Configure Gradle Play Publisher to use a service account JSON written by CI at runtime
play {
    // CI will create `play-service-account.json` in the repo root during the workflow
    serviceAccountCredentials.set(rootProject.file("play-service-account.json"))
    // Publish app bundles by default (AAB)
    defaultToAppBundles.set(true)
    // Default track for automated publishing — change to `internal`/`beta` as needed
    track.set("alpha") // Play Console's "Closed testing"
}

abstract class InstallDebugSoftlyTask @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:Internal
    abstract val adbExecutable: Property<String>
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    @get:Optional
    abstract val apkFile: RegularFileProperty

    @TaskAction
    fun install() {
        val adbPath = adbExecutable.get()
        val apk = apkFile.asFile.orNull

        if (apk == null || !apk.exists()) {
            logger.warn("APK file not found, skipping installation.")
            return
        }

        val devicesOutput = ByteArrayOutputStream().use { outputStream ->
            execOps.exec {
                commandLine(adbPath, "devices")
                standardOutput = outputStream
            }.assertNormalExitValue()
            outputStream.toString()
        }

        val devices = devicesOutput.lines()
            .drop(1)
            .filter { it.isNotBlank() }
            .map { it.split("\\s+".toRegex()).first() }
            .filter { it.isNotBlank() }

        if (devices.isEmpty()) {
            logger.lifecycle("No devices connected for installation.")
            return
        }

        devices.forEach { deviceId ->
            logger.lifecycle("Installing APK on device '$deviceId'...")
            val result = execOps.exec {
                commandLine(adbPath, "-s", deviceId, "install", "-r", "-t", apk.absolutePath)
                isIgnoreExitValue = true
            }
            if (result.exitValue != 0) {
                logger.warn("Installation failed on device '$deviceId' with exit code ${result.exitValue}. Continuing...")
            } else {
                logger.lifecycle("Installation successful on device '$deviceId'.")
            }
        }
    }
}

tasks.register<InstallDebugSoftlyTask>("installDebugSoftly") {
    group = "install"
    description = "Installs the debug APK on all connected devices, treating installation failures as warnings."
    adbExecutable.set(android.adbExecutable.absolutePath)
    apkFile.set(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
}

// Ensure that when the debug APK is assembled, we automatically install it to the connected device.
// Use finalizedBy so we don't create a circular dependency (installDebug usually depends on assembleDebug).
gradle.projectsEvaluated {
    tasks.matching { it.name == "assembleDebug" }.configureEach {
        // run installDebugSoftly after assembleDebug finishes
        finalizedBy("installDebugSoftly")
    }
}
