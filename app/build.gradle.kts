import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}

fun signingValue(vararg keys: String): String? {
    for (key in keys) {
        providers.gradleProperty(key).orNull?.takeIf { it.isNotBlank() }?.let { return it }
        providers.environmentVariable(key).orNull?.takeIf { it.isNotBlank() }?.let { return it }
        localProperties.getProperty(key)?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return null
}

val releaseStoreFile = signingValue(
    "airlyrics.release.storeFile",
    "AIRLYRICS_RELEASE_STORE_FILE",
    "RELEASE_STORE_FILE",
    "STORE_FILE"
)
val releaseStorePassword = signingValue(
    "airlyrics.release.storePassword",
    "AIRLYRICS_RELEASE_STORE_PASSWORD",
    "RELEASE_STORE_PASSWORD",
    "STORE_PASSWORD"
)
val releaseKeyAlias = signingValue(
    "airlyrics.release.keyAlias",
    "AIRLYRICS_RELEASE_KEY_ALIAS",
    "RELEASE_KEY_ALIAS",
    "KEY_ALIAS"
)
val releaseKeyPassword = signingValue(
    "airlyrics.release.keyPassword",
    "AIRLYRICS_RELEASE_KEY_PASSWORD",
    "RELEASE_KEY_PASSWORD",
    "KEY_PASSWORD"
)
val releaseSigningValues = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
)
val hasReleaseSigning = releaseSigningValues.all { !it.isNullOrBlank() }
val hasPartialReleaseSigning = releaseSigningValues.any { !it.isNullOrBlank() } && !hasReleaseSigning

val buildX8664 = false

fun releaseSigningStoreFile(path: String) = file(path).takeIf { it.isAbsolute } ?: rootProject.file(path)

fun isReleaseTaskName(name: String): Boolean {
    val simpleName = name.substringAfterLast(":")
    return simpleName.contains("Release", ignoreCase = true)
}

gradle.taskGraph.whenReady {
    val requiresReleaseSigning = allTasks.any { isReleaseTaskName(it.name) }

    if (requiresReleaseSigning && hasPartialReleaseSigning) {
        throw GradleException(
            "Incomplete release signing configuration. Please set all four values: " +
                "airlyrics.release.storeFile, airlyrics.release.storePassword, " +
                "airlyrics.release.keyAlias, airlyrics.release.keyPassword."
        )
    }


    if (requiresReleaseSigning && hasReleaseSigning) {
        val resolvedStoreFile = releaseSigningStoreFile(releaseStoreFile!!)
        if (!resolvedStoreFile.isFile) {
            throw GradleException("Release keystore not found: ${resolvedStoreFile.absolutePath}")
        }
    }
}

android {
    namespace = "com.andsi.airlyrics"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.nothinglyrics.app"
        minSdk = 31
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = 24
        versionName = "1.2.13"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                val resolvedStoreFile = releaseSigningStoreFile(releaseStoreFile!!)
                storeFile = resolvedStoreFile
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    buildFeatures {
        buildConfig = true
    }

    dependenciesInfo {
        // F-Droid rejects the Google Play SDK dependency metadata block as an
        // extra signing block. It is not needed for direct APK distribution.
        includeInApk = false
        includeInBundle = false
    }

    lint {
        error += "UnusedResources"
        disable += setOf(
            "OldTargetApi",
            "ChromeOsAbiSupport"
        )
    }

    @Suppress("UnstableApiUsage")
    bundle {
        language {
            // The app lets users switch language at runtime. Keep bundled
            // locale resources together instead of relying on Play language splits.
            enableSplit = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    sourceSets {
        getByName("test") {
        }
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1g"
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.onnxruntime.android)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}


// Use the producing task's declared outputs so a stale/unrelated jar cannot satisfy the check.
val checkArchitecture = tasks.register<Exec>("checkArchitecture") {
    group = "verification"
    description = "Check source and compiled project dependencies against the architecture policy."
    dependsOn("bundleDebugClassesToCompileJar")
    workingDir = rootProject.projectDir
    environment("JAVA_HOME", System.getProperty("java.home"))
    doFirst {
        commandLine(
            listOf("python3", "-B", "scripts/architecture/check.py", "--self-test", "--classes") +
                tasks.named("bundleDebugClassesToCompileJar").get().outputs.files.files.map { it.absolutePath }
        )
    }
}
tasks.named("check") { dependsOn(checkArchitecture) }

abstract class WriteLyricsBenchmarkClasspath : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val classpath: ConfigurableFileCollection

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun writeClasspath() {
        val destination = outputFile.get().asFile
        destination.parentFile.mkdirs()
        destination.writeText(
            groovy.json.JsonOutput.toJson(classpath.files.map { it.absolutePath }),
            Charsets.UTF_8
        )
    }
}

val lyricsBenchmarkDependencies = providers.provider {
    configurations.getByName("debugUnitTestRuntimeClasspath").incoming.artifactView {
        componentFilter { component ->
            component is ModuleComponentIdentifier &&
                ((component.group == "org.json" && component.module == "json") ||
                    (component.group == "org.jetbrains.kotlin" && component.module.startsWith("kotlin-stdlib")))
        }
    }.files
}

tasks.register<WriteLyricsBenchmarkClasspath>("writeLyricsBenchmarkClasspath") {
    group = "verification"
    description = "Export app classes and resolved JVM dependencies for the lyrics benchmark."
    dependsOn("bundleDebugClassesToRuntimeJar")
    classpath.from(providers.provider { tasks.named("bundleDebugClassesToRuntimeJar").get().outputs.files })
    classpath.from(lyricsBenchmarkDependencies)
    outputFile.set(layout.buildDirectory.file("lyrics-benchmark/classpath.json"))
}
