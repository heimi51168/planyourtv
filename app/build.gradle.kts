import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.StringReader
import java.net.URI
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// MQTT credentials and endpoints live outside version control, like local/signing.properties.
// providers.fileContents() makes the configuration cache invalidate when the file changes.
val mqttFile = providers.fileContents(
    rootProject.layout.projectDirectory.file("local/mqtt.properties"),
).asText
val mqttValues = Properties().apply {
    runCatching { mqttFile.orNull?.let { load(StringReader(it)) } }
}

fun mqttValue(name: String, fallback: String = ""): String =
    providers.gradleProperty(name).orNull
        ?: mqttValues.getProperty(name)
        ?: System.getenv(name)
        ?: fallback

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The guard-device API. Keep the dev origin out of version control:
// ./gradlew -PtvApiBase=http://<dev-host>:8080/api/v1 assembleStandardDebug
// Public builds have no default backend. Provide one only when the build needs remote mode:
// ./gradlew -PtvApiBase=https://<your-api-host>/api/v1 assembleStandardRelease
val tvApiBase = (project.findProperty("tvApiBase") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: ""

// Build environment guard. Only dev/preview builds may re-open already granted permissions
// from the status page (for Shizuku/reset debugging); pro and public/GitHub releases use the
// same strict rule and must not let a parent accidentally revoke a granted permission.
// tools/build.sh passes -PtvBuildMode=<dev|preview|pro>; direct Gradle builds default to dev
// for plain-HTTP API bases and strict pro otherwise (the public source snapshot verify build).
val tvBuildMode = (project.findProperty("tvBuildMode") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: when {
        tvApiBase.startsWith("http://") -> "dev"
        else -> "pro"
    }
require(tvBuildMode in setOf("dev", "preview", "pro")) {
    "tvBuildMode must be dev, preview or pro (got '$tvBuildMode')"
}
val allowGrantedPermissionJump = tvBuildMode == "dev" || tvBuildMode == "preview"

// The question-bank port. The shipped deployment serves QB on 8091 next to the API host; a
// development stack that maps QB to another local port overrides it with -PtvQbPort. Only
// the port is build-time state; the host always comes from TV_API_BASE so an APK cannot
// point its QB traffic at a different environment than its guardian API.
val tvQbPort = (project.findProperty("tvQbPort") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let { raw ->
        val port = raw.toIntOrNull()
        require(port != null && port in 1..65535) {
            "tvQbPort must be a TCP port (got '$raw')"
        }
        port
    }
    ?: 8091

// The private release channels pass -PtvOfficialBuild=true. The community build leaves it
// false, so the official product name never has to be hard-coded in shared source.
val tvOfficialBuild = (project.findProperty("tvOfficialBuild") as String?)
    ?.equals("true", ignoreCase = true) == true

// The APP filing number shown in About and the web parent center. The release script injects
// -PtvAppRecordNumber from PLANYOURTV_ICP; a community build leaves it empty so a fork never
// inherits the official filing number and the UI hides the row.
val tvAppRecordNumber = (project.findProperty("tvAppRecordNumber") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: ""

if (tvAppRecordNumber.any { it.isWhitespace() }) {
    throw GradleException("tvAppRecordNumber must not contain whitespace")
}

// The read-only catalogue of official policy films. Empty (the community build) means the
// parent center offers local uploads only and never contacts a media host. Official channels
// pass the R2 manifest URL through tools/build_local_network.sh; the runtime parser still
// requires HTTPS and the same-host /media/policy-videos/ prefix.
val tvMediaCatalogUrl = (project.findProperty("tvMediaCatalogUrl") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: ""

if (tvMediaCatalogUrl.isNotBlank()) {
    requireMqtt(
        tvMediaCatalogUrl.startsWith("https://") &&
            !tvMediaCatalogUrl.any { it.isWhitespace() },
        "tvMediaCatalogUrl must be an HTTPS URL without whitespace",
    )
}

// The portrait catalogue for the phone flavor. It is deliberately a separate field: a phone
// profile must never reuse TV_MEDIA_CATALOG_URL, and overriding that name in the flavor would
// lose to the buildType field anyway. tools/build_local_network.sh always passes it for a
// phone build. Empty is allowed only for the debug/snapshot builds (the parent center then
// offers local uploads only); a phone release without it fails the task graph below instead
// of silently running without a catalogue.
val tvMediaCatalogPortraitUrl = (project.findProperty("tvMediaCatalogPortraitUrl") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: ""

if (tvMediaCatalogPortraitUrl.isNotBlank()) {
    requireMqtt(
        tvMediaCatalogPortraitUrl.startsWith("https://") &&
            !tvMediaCatalogPortraitUrl.any { it.isWhitespace() },
        "tvMediaCatalogPortraitUrl must be an HTTPS URL without whitespace",
    )
}

gradle.taskGraph.whenReady {
    val buildsPhoneRelease = allTasks.any { task ->
        task.name == "assemblePhoneRelease" || task.name == "bundlePhoneRelease"
    }
    if (buildsPhoneRelease) {
        requireMqtt(
            tvMediaCatalogPortraitUrl.startsWith("https://"),
            "phone release requires -PtvMediaCatalogPortraitUrl=https://... " +
                "(the portrait catalogue; there is no landscape fallback)",
        )
    }
}

// The official background-music catalogue. It is separate from the film catalogue because a
// track has no wallpaper roles, cover or aspect ratio. Empty disables cloud music entirely.
val tvAudioCatalogUrl = (project.findProperty("tvAudioCatalogUrl") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: ""

if (tvAudioCatalogUrl.isNotBlank()) {
    requireMqtt(
        tvAudioCatalogUrl.startsWith("https://") &&
            !tvAudioCatalogUrl.any { it.isWhitespace() },
        "tvAudioCatalogUrl must be an HTTPS URL without whitespace",
    )
}

// The dev channel skips R8 and resource shrinking so UI iteration does not wait for the
// slowest release step. preview/pro keep both: those are the channels used to validate the
// artifact that actually ships. dev must not be used as a release-verification build.
val tvFastDev = (project.findProperty("tvFastDev") as String?)
    ?.equals("true", ignoreCase = true) == true

// A temporary field-debug build (`--debug-logs`) keeps every product log on in a release.
// Default off so the official build stays quiet. See tools/build_local_network.sh.
val tvDebugLogs = (project.findProperty("tvDebugLogs") as String?)
    ?.equals("true", ignoreCase = true) == true

val tvMqttUrl = mqttValue("tvMqttUrl")
val tvMqttTopicPrefix = mqttValue("tvMqttTopicPrefix")
val tvMqttClientPrefix = mqttValue("tvMqttClientPrefix", "tv-app-")

fun requireMqtt(condition: Boolean, message: String) {
    if (!condition) throw GradleException(message)
}

/** True for loopback and RFC 1918 IPv4 hosts, where dev may split API and broker. */
fun isPrivateHost(host: String): Boolean {
    if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true
    val parts = host.split('.').mapNotNull { it.toIntOrNull() }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    return parts[0] == 10 ||
        parts[0] == 127 ||
        (parts[0] == 172 && parts[1] in 16..31) ||
        (parts[0] == 192 && parts[1] == 168)
}

// Fail the build instead of shipping an APK whose MQTT is rejected at runtime:
// PolicyMqttClient refuses a plaintext broker when the API is HTTPS, which silently
// degrades to HTTP polling. Keep only environment-independent invariants here; the
// private build supplies the exact host, port and topic prefix through
// local/mqtt.properties (or -P). This keeps the public source free of official hosts
// while still catching an API/broker environment mix-up.
if (tvApiBase.isNotBlank()) {
    if (tvApiBase.startsWith("https://") && tvMqttUrl.isNotBlank()) {
        requireMqtt(
            tvMqttUrl.startsWith("ssl://"),
            "HTTPS API $tvApiBase requires an ssl:// MQTT URL (got '$tvMqttUrl')"
        )
    }
    val apiHost = runCatching { URI(tvApiBase).host }.getOrNull()
    val mqttHost = runCatching { URI(tvMqttUrl).host }.getOrNull()
    if (!apiHost.isNullOrEmpty() && !mqttHost.isNullOrEmpty()) {
        // Dev intentionally keeps the API on the build machine and the broker on another
        // LAN server; public (production/preview) endpoints still have to match exactly.
        val lanPair = isPrivateHost(apiHost) && isPrivateHost(mqttHost)
        requireMqtt(
            apiHost == mqttHost || lanPair,
            "API host '$apiHost' and MQTT host '$mqttHost' must belong to the same environment"
        )
    }
    // The prefix is concatenated verbatim with "command/device/...": dev uses a
    // "dev-<host>-" namespace, preview uses "preview/", pro stays empty. Require a
    // delimiter so a typo cannot merge into another environment's topic name.
    requireMqtt(
        tvMqttTopicPrefix.isEmpty() ||
            tvMqttTopicPrefix.endsWith("/") ||
            tvMqttTopicPrefix.endsWith("-"),
        "MQTT topic prefix must be empty or end with '/' or '-' (got '$tvMqttTopicPrefix')"
    )
}

android {
    // Keep Aerial's source namespace so upstream merges stay small. The installed identity is
    // PlanYourTV's own applicationId, which lets the community build coexist with the official app.
    namespace = "app.orchard.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.planyourtv.tv"
        // Android 5.0. Compose 1.10 and later need 6.0, so the Compose BOM below stays on 1.9.
        minSdk = 21
        targetSdk = 34
        // Product version: Aerial's version stays the prefix (2.34 / 195 -> 2.34.000 / 195000).
        // On every upstream merge update these two from the Aerial tag and reset the revision to 0.
        // Raise productRevision for each product release; never reuse or decrease it.
        val aerialVersionName = "2.34"
        val aerialVersionCode = 195
        val productRevision = 0
        require(productRevision in 0..999) { "productRevision must fit in three digits" }
        versionCode = aerialVersionCode * 1000 + productRevision
        versionName = "$aerialVersionName.${productRevision.toString().padStart(3, '0')}"
        // `./gradlew -Pdiag ...`: a build for one reporter's TV whose logcat shows no app lines;
        // see system/DiagLog.kt.
        val diag = project.hasProperty("diag")
        buildConfigField("boolean", "DIAG", diag.toString())
        if (diag) versionNameSuffix = "-diag"
        // --debug-logs: keep every TvLog/DiagLog line in a release build for field debugging.
        // Off by default so a shipped build stays quiet.
        buildConfigField("boolean", "DEBUG_LOGS", tvDebugLogs.toString())
        buildConfigField("String", "TV_API_BASE", "\"$tvApiBase\"")
        buildConfigField("int", "TV_QB_PORT", tvQbPort.toString())
        buildConfigField("String", "TV_MEDIA_CATALOG_URL", buildConfigString(tvMediaCatalogUrl))
        // Phone flavor only; the TV build never reads it (see PolicyMediaProfile). Kept in
        // defaultConfig because flavor/buildType fields of the same name would shadow it.
        buildConfigField(
            "String",
            "TV_MEDIA_CATALOG_PORTRAIT_URL",
            buildConfigString(tvMediaCatalogPortraitUrl),
        )
        buildConfigField("String", "TV_AUDIO_CATALOG_URL", buildConfigString(tvAudioCatalogUrl))
        // The community build has no backend baked in: keep the cloud/remote UI hidden and do
        // not install the HTTP/MQTT adapters. An official build opts in with -PtvApiBase.
        buildConfigField("boolean", "CLOUD_ENABLED", tvApiBase.isNotBlank().toString())
        // MQTT command channel. Empty URL disables it; config/usage continue over HTTP.
        // Credentials are fetched per device at runtime from /api/v2 and are never baked in.
        buildConfigField("String", "TV_MQTT_URL", buildConfigString(tvMqttUrl))
        buildConfigField("String", "TV_MQTT_TOPIC_PREFIX", buildConfigString(tvMqttTopicPrefix))
        buildConfigField("String", "TV_MQTT_CLIENT_PREFIX", buildConfigString(tvMqttClientPrefix))
        buildConfigField("boolean", "OFFICIAL_BUILD", tvOfficialBuild.toString())
        buildConfigField("String", "TV_BUILD_MODE", buildConfigString(tvBuildMode))
        buildConfigField(
            "boolean",
            "ALLOW_GRANTED_PERMISSION_JUMP",
            allowGrantedPermissionJump.toString(),
        )
        buildConfigField("String", "APP_RECORD_NUMBER", buildConfigString(tvAppRecordNumber))
        // PHONE-SEAM: the phone flavor reuses the TV Compose UI under a separate identity; every
        // TV path must keep the exact behaviour it has when this is false.
        buildConfigField("boolean", "PHONE_SHELL", "false")
    }

    // A call newer than minSdk fails the release build (lintVital runs with assembleRelease):
    // 1.74 shipped Context.getSystemService(Class), Android 6+, in the guard's onServiceConnected,
    // and the guard crashed on every bind on Android 5 (issues #1010 #1012 #1017 #1018).
    lint {
        fatal += "NewApi"
    }

    // standard: a normal HOME app. guard: no HOME intent filter at all, for China-market firmwares
    // (some TCL / Hisense builds) that refuse to install any package declaring CATEGORY_HOME. The guard
    // build takes over Home through its accessibility service instead.
    flavorDimensions += "home"
    productFlavors {
        create("standard") { dimension = "home" }
        create("guard") {
            dimension = "home"
            versionNameSuffix = "-guard"
        }
        // PHONE-SEAM: phone / tablet shell. Same Compose UI and policy wiring as the TV app,
        // portrait touch-first manifest (src/phone) and a separate installable identity.
        create("phone") {
            dimension = "home"
            applicationId = "com.planyourtv.phone"
            buildConfigField("boolean", "PHONE_SHELL", "true")
            // The embedded Shizuku payload and dictation theme keep the phone release close to
            // the 20 MiB APK budget; x86/x86_64 only carry libmmkv and are not supported by the
            // owner bridge (32/64-bit ARM launchers). Ship the ARM ABIs phone/tablet need.
            ndk {
                abiFilters += listOf("armeabi-v7a", "arm64-v8a")
            }
            // QsTileGuard must read Settings.Secure.sysui_qs_tiles to remove only the vendor
            // super-power-save tile while preserving every other tile. Android 14 annotates that
            // key @Readable(maxTargetSdk = 33) and SettingsProvider rejects callers targeting
            // 34+ (system / platform-signed / test-only apps are the only exemptions). Keep the
            // phone identity at 33 so the read stays available; the TV flavors never read it.
            targetSdk = 33
        }
    }

    // A build baked with a plain-HTTP dev API must allow cleartext, or Android 9+ rejects the
    // request before it leaves the TV. Production builds stay HTTPS-only (main config).
    sourceSets.getByName("debug").res.srcDir("src/devCleartext/res")
    if (tvApiBase.startsWith("http://")) {
        sourceSets.getByName("release").res.srcDir("src/devCleartext/res")
    }

    // Owner bridge: embedded Shizuku integration for the TV and phone builds. The TV page and
    // the phone page share the same automatic owner setup, so the standard TV build carries the
    // bridge too (guard already did). The binary assets are committed under
    // app/ownerbridge-assets/ (Apache 2.0 third-party notice next to the shared assets) and are
    // published with the public source; tools/prepare_ownerbridge_assets.sh regenerates them
    // when the upstream Shizuku version is rotated.
    val ownerbridgeAssets = rootProject.file("app/ownerbridge-assets/shared/assets")
    if (!ownerbridgeAssets.isDirectory) {
        throw GradleException(
            "ownerbridge: committed Shizuku assets are missing at $ownerbridgeAssets; " +
                "restore app/ownerbridge-assets/ (or regenerate with " +
                "tools/prepare_ownerbridge_assets.sh) — refusing to build an APK without " +
                "the owner bridge payload",
        )
    }
    // Every flavor carries the phone/TV owner bridge for 32-bit and 64-bit devices. Refuse to
    // build when one architecture lost its launcher: a missing armeabi-v7a daemonizer only
    // showed up at runtime on 32-bit TVs/phones.
    val shizukuAssets = File(ownerbridgeAssets, "shizuku")
    val missingShizuku = listOf("shizuku_manager.apk", "daemonizer", "daemonizer.armeabi-v7a")
        .filterNot { File(shizukuAssets, it).isFile }
    if (missingShizuku.isNotEmpty()) {
        throw GradleException(
            "ownerbridge: missing Shizuku assets $missingShizuku under $shizukuAssets; " +
                "run tools/build_daemonizer_armv7.sh for the 32-bit launcher — refusing to " +
                "build an APK without 32/64-bit Shizuku support",
        )
    }
    for (flavor in listOf("standard", "guard")) {
        sourceSets.getByName(flavor).apply {
            java.srcDir("src/ownerbridge/java")
            res.srcDir("src/ownerbridge/res")
            assets.srcDirs(ownerbridgeAssets, rootProject.file("app/ownerbridge-assets/tv/assets"))
        }
    }
    sourceSets.getByName("phone").apply {
        java.srcDir("src/ownerbridge/java")
        res.srcDir("src/ownerbridge/res")
        assets.srcDirs(ownerbridgeAssets, rootProject.file("app/ownerbridge-assets/phone/assets"))
    }

    // The TVs only accept updates signed with the key Aerial was first installed with. That key
    // lives outside version control in local/ (see docs/HANDOFF.md); without it the build falls
    // back to this machine's debug key, which installs fresh but cannot update existing copies.
    val signingProps = rootProject.file("local/signing.properties")
    signingConfigs {
        if (signingProps.exists()) {
            val p = Properties().apply { signingProps.inputStream().use { load(it) } }
            create("aerial") {
                storeFile = rootProject.file("local/" + p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    // PHONE-SEAM: the phone flavor is signed with the public AOSP testkey for every build mode
    // (dev/preview/pro), including builds from the public source snapshot: the project is open
    // source and not distributed through app stores, and ColorOS/OnePlus only grants Device Owner
    // to certificates on its built-in signature whitelist, which includes this testkey
    // (certificate MD5 e89b158e4bcf988ebd09eb83f5378e87, SHA-256
    // a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc). The material lives
    // under app/signing/ in the source tree so official and community phone builds share one
    // signature. There is no fallback to a local key: a missing testkey fails the phone build.
    // The providers.fileContents() reads keep the configuration cache honest when the files
    // change. Only the phone flavor is switched; standard and guard keep the aerial/debug release
    // key above. The override is applied per variant in androidComponents (onVariants): the
    // release build type pins aerial/debug, and a flavor-level signingConfig loses to the build
    // type, so only ApplicationVariant.signingConfig.setConfig() actually swaps the key for
    // phoneRelease.
    val phoneTestSigningFile = providers.fileContents(
        rootProject.layout.projectDirectory.file("app/signing/aosp-testkey.properties"),
    ).asText
    val phoneTestSigningValues = Properties().apply {
        runCatching { phoneTestSigningFile.orNull?.let { load(StringReader(it)) } }
    }
    val phoneTestSigningStore = phoneTestSigningValues.getProperty("storeFile")
    signingConfigs {
        if (phoneTestSigningStore != null) {
            create("phoneTest") {
                storeFile = rootProject.file("app/signing/$phoneTestSigningStore")
                storePassword = phoneTestSigningValues.getProperty("storePassword")
                keyAlias = phoneTestSigningValues.getProperty("keyAlias")
                keyPassword = phoneTestSigningValues.getProperty("keyPassword")
            }
        }
    }
    // Kept as documentation of intent; the effective override happens in onVariants below.
    signingConfigs.findByName("phoneTest")?.let {
        productFlavors.getByName("phone").signingConfig = it
    }

    buildTypes {
        release {
            isMinifyEnabled = !tvFastDev
            isShrinkResources = !tvFastDev
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("aerial") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        // java.time and friends on Android 5.x to 7.x.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }
    // ExoPlayer seeks inside the bundled quiz intro; a compressed asset cannot
    // be opened as a random-access MP4 on Android 5/6.
    androidResources {
        noCompress += "mp4"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    // Product policy hooks. The module is a no-op until a policy is installed.
    implementation(project(":policy"))
    // Execution runtime shared with the future phone shell.
    implementation(project(":policy-runtime"))
    // Question bank and media caches shared with the future phone shell.
    implementation(project(":policy-quiz"))
    implementation(project(":policy-web"))
    // MQTT command channel for early-stop/cancel; config and usage stay on HTTP.
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    // Owner bridge (TV and phone): Shizuku client and binder provider.
    add("standardImplementation", "dev.rikka.shizuku:api:13.1.5")
    add("standardImplementation", "dev.rikka.shizuku:provider:13.1.5")
    add("phoneImplementation", "dev.rikka.shizuku:api:13.1.5")
    add("phoneImplementation", "dev.rikka.shizuku:provider:13.1.5")
    add("guardImplementation", "dev.rikka.shizuku:api:13.1.5")
    add("guardImplementation", "dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    // Android's org.json is a stub on the JVM unit-test classpath. The phone vendor catalog
    // tests parse the shipped table in plain JVM tests, so use the reference implementation.
    testImplementation("org.json:json:20231013")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // Compose 1.9.5, the last release that runs on Android 5.0 (1.10 raised minSdk to 23).
    val composeBom = platform("androidx.compose:compose-bom:2025.11.01")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.core:core-ktx:1.16.0")
    // Baseline Profile install (src/main/baseline-prof.txt) and its compile state in the diagnostics.
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    // Aerial films. 1.8 is the last Media3 that runs on Android 5.0 (1.9 raised minSdk to 23).
    implementation("androidx.media3:media3-exoplayer:1.8.1")
    implementation("androidx.media3:media3-datasource:1.8.1")
    implementation("androidx.media3:media3-database:1.8.1")
    // Phone setup page (a tiny LAN web server) and the QR code that opens it.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")
    // Keyless Bing speech (Edge Read Aloud) needs a WebSocket client; the app has none.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

/**
 * Release builds carry their own dex metadata (assets/aerial-dm/28.dm and 31.dm): the in-app update
 * writes the matching one into its install session beside the APK, and the system then compiles
 * Aerial with its Baseline Profile as it installs. System installers ignore the profile inside the
 * APK (assets/dexopt), and the background job that would compile it later needs an idle device,
 * which a TV that is on never is (Xiaomi MiTV-MFTR0: not once in 8 hours), so without this an
 * updated Aerial ran uncompiled until the next update (docs/PERF-2026-10-30.md).
 *
 * AGP's dex metadata maps API levels to files in dex-metadata-map.properties (28-30: profile format
 * 010, 31 and up: 015; the wrong one is ignored with "Profile version mismatch"). Xiaomi's Android
 * 14 refuses a .dm without manifest.json (INSTALL_FAILED_BAD_DEX_METADATA), so one is added.
 */
abstract class DexMetadataAssets : DefaultTask() {
    @get:InputDirectory abstract val dmDir: DirectoryProperty
    @get:Input abstract val packageName: Property<String>
    @get:Input abstract val versionCode: Property<Int>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = dmDir.get().asFile
        val map = Properties().apply { File(dir, "dex-metadata-map.properties").inputStream().use { load(it) } }
        val out = File(outputDir.get().asFile, "aerial-dm").apply { deleteRecursively(); mkdirs() }
        val manifest = """{"packageName":"${packageName.get()}","versionCode":${versionCode.get()}}"""
        for (api in listOf("28", "31")) {
            val source = File(dir, map.getProperty(api) ?: error("no dex metadata for API $api in $dir"))
            ZipOutputStream(File(out, "$api.dm").outputStream()).use { zip ->
                ZipFile(source).use { from ->
                    for (entry in from.entries()) {
                        if (entry.name == "manifest.json") continue
                        zip.putNextEntry(ZipEntry(entry.name))
                        from.getInputStream(entry).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toByteArray())
                zip.closeEntry()
            }
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        // PHONE-SEAM: phoneRelease signs with the phone key even though the release build type
        // pins aerial/debug (build-type signing wins over flavor signing). setConfig() is the
        // supported variant API for overriding the key per variant; standard/guard are
        // untouched and keep the TV key.
        if (variant.flavorName == "phone") {
            val config = android.signingConfigs.findByName("phoneTest")
                ?: throw GradleException(
                    "phone release signing config is missing: app/signing/aosp-testkey.properties/.jks",
                )
            variant.signingConfig.setConfig(config)
        }
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<DexMetadataAssets>("${variant.name}DexMetadataAssets") {
            dependsOn("compile${name}ArtProfile")
            dmDir.set(layout.buildDirectory.dir("intermediates/dex_metadata_directory/${variant.name}/compile${name}ArtProfile"))
            packageName.set(variant.applicationId)
            versionCode.set(variant.outputs.single().versionCode.map { it ?: 0 })
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, DexMetadataAssets::outputDir)
    }
}

// The phone build is a full companion product: since 2.22.007 it embeds the dictation theme
// wallpapers and sound packs, so the budget is 20 MiB (measured 16.0 MiB with R8). Failing the
// build beats silently shipping an oversized APK. Dev fast builds skip R8 and are bulkier by
// design; they are iteration artifacts, not release candidates, so the gate only guards the
// minified release pipeline.
tasks.matching { it.name == "assemblePhoneRelease" }.configureEach {
    if (!tvFastDev) {
        // Capture plain values (not script properties) so the action stays serializable
        // under the configuration cache.
        val apkDir = layout.buildDirectory.dir("outputs/apk/phone/release").get().asFile
        val limitBytes = 20L * 1024 * 1024
        doLast {
            val apks = apkDir
                .listFiles { file -> file.isFile && file.extension == "apk" }
                .orEmpty()
            if (apks.isEmpty()) {
                throw GradleException("No phone release APK was produced in $apkDir")
            }
            apks.forEach { apk ->
                if (apk.length() > limitBytes) {
                    throw GradleException(
                        "Phone release APK ${apk.name} is ${apk.length()} bytes; " +
                            "the budget is $limitBytes bytes (20 MiB)",
                    )
                }
                logger.lifecycle("Phone release APK ${apk.name} is ${apk.length()} bytes (budget $limitBytes)")
            }
        }
    }
}
