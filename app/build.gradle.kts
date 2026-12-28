import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
    alias(libs.plugins.aboutlibraries)
}

android {
    namespace = "de.volcanoproject.encircle"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "de.volcanoproject.encircle"
        minSdk = 29
        targetSdk = 37
        // Release workflows pass the version computed from pull request titles (scripts/version.sh).
        // Local builds are marked as development builds.
        versionCode = providers.gradleProperty("encircle.versionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("encircle.versionName").orNull ?: "0.0.0-dev"
    }

    // Release signing comes from the environment (see docs/RELEASING.md). Without it, release
    // builds fall back to the local debug key so they can still be installed for testing.
    val keystorePath = System.getenv("ENCIRCLE_KEYSTORE_FILE")
    val releaseSigning = keystorePath?.takeIf { it.isNotBlank() }?.let { path ->
        require(file(path).exists()) { "ENCIRCLE_KEYSTORE_FILE does not exist: $path" }
        signingConfigs.create("release") {
            storeFile = file(path)
            storePassword = System.getenv("ENCIRCLE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ENCIRCLE_KEY_ALIAS")
            keyPassword = System.getenv("ENCIRCLE_KEY_PASSWORD")
        }
    }

    if (releaseSigning == null) {
        logger.warn("Release signing is not configured. Release builds will use the debug key.")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    // Google Play would otherwise install only the system languages, not one chosen just for Encircle.
    bundle {
        language {
            enableSplit = false
        }
    }

    // Per-ABI APKs for GitHub releases. Google Play builds its own split APKs from the app bundle,
    // and AGP cannot produce both in one invocation (issuetracker.google.com/402800800).
    val buildingBundle = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }
    splits {
        abi {
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.zxing.cpp)
    implementation(libs.aboutlibraries.compose.m3)

    testImplementation(libs.junit)
}

/** Turns the lists in the fediverse/ submodules into resources and manifest entries. */
abstract class GenerateFediverseData : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val script: RegularFileProperty

    @get:OutputDirectory
    abstract val res: DirectoryProperty

    @get:OutputFile
    abstract val manifest: RegularFileProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun generate() {
        if (sources.any { !it.exists() }) throw GradleException("Fediverse lists are missing. Run: git submodule update --init")
        val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
        execOperations.exec { commandLine(python, script.get().asFile.path, temporaryDir.path) }
        files.sync {
            from(temporaryDir.resolve("res"))
            into(res)
        }
        temporaryDir.resolve("AndroidManifest.xml").copyTo(manifest.get().asFile, overwrite = true)
    }
}

androidComponents {
    onVariants { variant ->
        val generate = tasks.register<GenerateFediverseData>("generate${variant.name.replaceFirstChar(Char::uppercase)}FediverseData") {
            val lists = rootProject.layout.projectDirectory.dir("fediverse")
            sources.from(
                lists.file("instances/data/stats.ok.json"),
                lists.file("instances/data/software_taxonomy.json"),
                lists.file("clients/README.md"),
                lists.file("extra-instances.txt"),
                lists.file("packages.txt"),
            )
            script = rootProject.layout.projectDirectory.file("scripts/fediverse.py")
        }
        variant.sources.res?.addGeneratedSourceDirectory(generate, GenerateFediverseData::res)
        variant.sources.manifests.addGeneratedManifestFile(generate, GenerateFediverseData::manifest)
        if (variant.name == "debug") {
            tasks.withType<Test>().configureEach {
                val data = generate.flatMap { it.res }
                inputs.dir(data).withPropertyName("fediverseData").withPathSensitivity(PathSensitivity.RELATIVE)
                doFirst { (this as Test).systemProperty("fediverse.res", data.get().asFile.path) }
            }
        }
    }
}

// The list on the licenses page. Entries that are not Gradle dependencies live in config/aboutlibraries.
aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("../config/aboutlibraries")
    }
}

kover {
    reports {
        filters {
            excludes {
                // Generated code and Compose UI, which unit tests do not exercise.
                classes("*.BuildConfig", "*.R", "*.R\$*", "*ComposableSingletons*")
                annotatedBy("androidx.compose.runtime.Composable")
            }
        }
    }
}
