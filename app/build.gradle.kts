import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "it.homecinema.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "it.homecinema.tv"
        minSdk = 28
        targetSdk = 36
        versionCode = 13
        versionName = "0.12.0-beta"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Translations must stay complete and consistent as languages are added.
        error += listOf(
            "MissingTranslation", "MissingQuantity", "StringFormatMatches", "StringFormatInvalid", "ExtraTranslation",
        )
        enable += "UnusedResources"
        warning += "UnusedResources"
        // Android 14's "selected videos only" choice is a phone feature, not handled. tools:ignore has no effect on it.
        disable += "SelectedPhotoAccess"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        // The test TMDb key exists only in debug and profile builds (installed only on the test stick).
        // The release build does not contain it: the distributed app asks users for their own key (Settings > TMDb).
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use(::load)
        }
        val testTmdbKey = "\"${local.getProperty("tmdb.apiKey", "")}\""
        getByName("debug") {
            // Pseudo-locales (en-XA long text, ar-XB right-to-left) to test the layout; offered in the language list.
            isPseudoLocalesEnabled = true
            buildConfigField("String", "TMDB_API_KEY", testTmdbKey)
        }
        getByName("release") {
            buildConfigField("String", "TMDB_API_KEY", "\"\"")
        }
        // Build for smoothness measurements: like release (R8, not debuggable) but signed with the debug key,
        // so it installs over the debug build without losing data. It embeds the development TMDb key:
        // never distribute it.
        create("profile") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            matchingFallbacks += "release"
            buildConfigField("String", "TMDB_API_KEY", testTmdbKey) // replaces the empty value copied from release
        }
    }
}

// The licence texts shown in the app (About > Credits and licences) are copied into the assets from the files of
// the repository, so that each text has a single source.
abstract class BundleLicenses : DefaultTask() {
    @get:InputFile abstract val license: RegularFileProperty
    @get:InputFile abstract val notice: RegularFileProperty
    @get:InputDirectory abstract val texts: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            into(assets)
            into("licenses") {
                from(texts)
                from(license) { rename { "GPL-3.0.txt" } }
                from(notice) { rename { "NOTICE.txt" } }
            }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = "bundle${variant.name.replaceFirstChar { it.uppercase() }}Licenses"
        val bundle = tasks.register<BundleLicenses>(name) {
            license.set(rootProject.layout.projectDirectory.file("LICENSE"))
            notice.set(rootProject.layout.projectDirectory.file("NOTICE"))
            texts.set(rootProject.layout.projectDirectory.dir("docs/licenses"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleLicenses::assets)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.smbj)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg)
    implementation(libs.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
