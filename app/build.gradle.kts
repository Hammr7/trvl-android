import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.trvl.app"
    // Pinned NDK for the Rust libdovi binding (native/dovi, built by cargoNdk below).
    ndkVersion = "30.0.16248370"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.trvl.app"
        // Android 7.0: old TV boxes. MPV needs Android 8, so below it ExoPlayer is the only engine (mpvAvailable).
        minSdk = 24
        targetSdk = 37
        versionCode = 23
        versionName = "0.7.2"
        // libmpv ships four ABIs (~25 MB each). Release: ARM only (every TV and phone); debug adds x86_64 below.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Release key lives outside the repo: path and password come from ~/.gradle/gradle.properties
    // (TRVL_KEYSTORE, TRVL_KEYSTORE_PASSWORD, TRVL_KEY_ALIAS).
    val keystore = providers.gradleProperty("TRVL_KEYSTORE").orNull
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = providers.gradleProperty("TRVL_KEYSTORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("TRVL_KEY_ALIAS").get()
            keyPassword = storePassword
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Values for testing on your own devices, from local.properties (gitignored): debug and perf builds carry all of them,
    // a release build none. Never committed.
    val localProps = Properties().apply {
        rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }
    fun quoted(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    fun com.android.build.api.dsl.ApplicationBuildType.testValues(carried: Boolean) {
        fun value(key: String) = if (carried) localProps.getProperty("trvl.$key", "").trim() else ""
        fun field(name: String, value: String) = buildConfigField("String", name, quoted(value))
        // Each is saved once, on first launch, as if typed in Settings (TrvlApp).
        field("RESOLVER_URL", value("resolver.url"))
        field("RESOLVER_SECRET", value("resolver.secret"))
        field("DEBUG_ALLDEBRID_KEY", value("alldebrid.key"))
        field("DEBUG_TMDB_KEY", value("tmdb.key"))
        field("DEBUG_REBORN_URL", value("reborn.url").trimEnd('/'))
        field("DEBUG_REBORN_KEY", value("reborn.key"))
        // The Kodi addon's site or ZIP.
        field("DEBUG_CATALOG_ZIP", value("catalog.zip"))
        val servers = (1..50).filter { carried && localProps.containsKey("trvl.usenet.$it.host") }.map { index ->
            listOf("host", "port", "user", "password", "connections", "role").associateWith { key ->
                val v = localProps.getProperty("trvl.usenet.$index.$key") ?: error("Missing Usenet field $index.$key")
                if (key == "port" || key == "connections") v.toIntOrNull() ?: error("Invalid Usenet number") else v
            }
        }
        field("DEBUG_USENET", groovy.json.JsonOutput.toJson(servers))
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "SELF_UPDATE", "false")
            testValues(carried = true)
            // The x86_64 phone emulator, so MPV can be tried there.
            ndk { abiFilters += "x86_64" }
        }
        release {
            // -Ptrvl.perf=true: a release-speed build (R8, not debuggable, Baseline Profile) for measuring on your own
            // devices. It is signed with the debug key and carries the same test values, so it installs over the
            // debug build with the data kept and plays. Never distribute it.
            val perf = providers.gradleProperty("trvl.perf").orNull == "true"
            // GitHub's APK only installs over one signed with the production key.
            buildConfigField("boolean", "SELF_UPDATE", "${!perf}")
            testValues(carried = perf)
            // Without the key the release APK comes out unsigned (not installable), never debug-signed (unless perf).
            signingConfig = if (perf) signingConfigs.getByName("debug") else signingConfigs.findByName("release")
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions.unitTests {
        isReturnDefaultValues = true
        isIncludeAndroidResources = true // ScreensTest draws the real screens
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The three BouncyCastle jars (bcprov/bcutil/bcpkix, added for remote-config's self-signed TLS) ship the
    // same META-INF docs; none of it is needed at runtime.
    packaging.resources.excludes += setOf("META-INF/LICENSE.md", "META-INF/LICENSE-notice.md", "META-INF/*.RSA", "META-INF/*.SF", "META-INF/*.DSA")
    // libmpv and ass-kt both ship libc++_shared.so. One copy per ABI is loaded for the whole process; libmpv lists
    // first in the dependencies, so its copy (the newer NDK, a superset) is the one packaged. Checked in the APK.
    packaging.jniLibs.pickFirsts += "lib/*/libc++_shared.so"
}

/**
 * Builds a Rust crate under native/ (libdovi for Dolby Vision RPU conversion; the mpv stream shim) from source for every ABI the app ships, with cargo-ndk
 * and the pinned NDK. Cargo.lock is committed and used with --locked, so the build is reproducible; Gradle skips the
 * task when the crate's sources are unchanged. Requires cargo, cargo-ndk and the three Rust Android targets
 * (CLAUDE.md, Toolchain).
 */
abstract class CargoNdk : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val crateSources: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val manifests: ConfigurableFileCollection
    @get:Input abstract val ndkDir: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Internal abstract val crateDir: DirectoryProperty
    @get:Internal abstract val targetDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction fun build() {
        val out = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        exec.exec {
            workingDir = crateDir.get().asFile
            environment("ANDROID_NDK_HOME", ndkDir.get())
            environment("CARGO_TARGET_DIR", targetDir.get().asFile.absolutePath)
            commandLine("cargo", "ndk", "-t", "arm64-v8a", "-t", "armeabi-v7a", "-t", "x86_64", "-P", minSdk.get().toString(),
                "-o", out.absolutePath, "build", "--release", "--locked")
        }
    }
}

/** One cargo-ndk task per crate: native/dovi (libdovi) and native/mpvstream (mpv's `trvl://` protocol). */
fun cargoNdk(name: String, crateName: String) = tasks.register<CargoNdk>(name) {
    val crate = rootProject.layout.projectDirectory.dir("native/$crateName")
    crateDir.set(crate)
    crateSources.set(crate.dir("src"))
    manifests.from(crate.file("Cargo.toml"), crate.file("Cargo.lock"))
    ndkDir.set(androidComponents.sdkComponents.ndkDirectory.map { it.asFile.absolutePath })
    minSdk.set(provider { android.defaultConfig.minSdk!! })
    targetDir.set(layout.buildDirectory.dir("cargo/$crateName"))
    outputDir.set(layout.buildDirectory.dir("rustJniLibs/$crateName"))
}
val cargoNdkDovi = cargoNdk("cargoNdk", "dovi")
val cargoNdkMpvStream = cargoNdk("cargoNdkMpvStream", "mpvstream")

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdkDovi, CargoNdk::outputDir)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoNdkMpvStream, CargoNdk::outputDir)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.nio)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.work)
    implementation(libs.sqlite.bundled)
    implementation(libs.bouncycastle)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.nanohttpd)
    implementation(libs.zxing.core)
    implementation(libs.jackson.core)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.ffmpeg)
    implementation(libs.libmpv)
    implementation(libs.libass.media)
    implementation(libs.libass.kt)
    implementation(libs.media3.effect)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    // The empty activity ScreensTest draws in; debug builds only, never in a release.
    debugImplementation(libs.compose.ui.test.manifest)
    // org.json is part of Android; plain JVM unit tests need it from Maven.
    testImplementation(libs.org.json)
    // Host build of the bundled SQLite (ships macOS/Linux/Windows natives), so the sync is tested on real SQLite.
    testImplementation(libs.sqlite.bundled.jvm)
}