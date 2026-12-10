// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
import org.gradle.api.file.FileSystemOperations
import javax.inject.Inject

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.jetbrainsKotlinAndroid)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ktfmt)
    alias(libs.plugins.sonar)
    id("jacoco")
    alias(libs.plugins.googleServices)
}

val ciKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val ciKeystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val ciKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
val ciKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
val ciSigningValues = listOf(ciKeystorePath, ciKeystorePassword, ciKeyAlias, ciKeyPassword)
val ciSigningConfigured = ciSigningValues.all { !it.isNullOrBlank() }

require(ciSigningValues.all { it.isNullOrBlank() } || ciSigningConfigured) {
    "Set all CI signing environment variables or leave them unset."
}

// AGP configures JaCoCo during evaluation; keep the report engine aligned afterward.
afterEvaluate {
    jacoco { toolVersion = libs.versions.jacoco.get() }
}

android {
    namespace = "com.android.sharemate"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.android.sharemate"
        minSdk = 28
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (ciSigningConfigured) {
            create("ci") {
                storeFile = file(checkNotNull(ciKeystorePath))
                storePassword = checkNotNull(ciKeystorePassword)
                keyAlias = checkNotNull(ciKeyAlias)
                keyPassword = checkNotNull(ciKeyPassword)
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

        debug {
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
            if (ciSigningConfigured) {
                signingConfig = signingConfigs.getByName("ci")
            }
        }
    }

    testCoverage {
        jacocoVersion = libs.versions.jacoco.get()
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.11"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2/"
                )
                // Robolectric keeps every theme created by test activities and dialogs for the
                // whole run, which outgrows the default 512 MB test worker heap.
                it.maxHeapSize = "2g"
                if (System.getenv("GITHUB_ACTIONS") == "true") it.testLogging.events("started")
            }
        }
    }

    // Robolectric needs to be run only in debug. But its tests are placed in the shared source set (test)
    // The next lines transfers the src/test/* from shared to the testDebug one
    //
    // This prevent errors from occurring during unit tests
    sourceSets.getByName("testDebug") {
        val test = sourceSets.getByName("test")

        java.setSrcDirs(test.java.srcDirs)
        res.setSrcDirs(test.res.srcDirs)
        resources.setSrcDirs(test.resources.srcDirs)
    }

    sourceSets.getByName("test") {
        java.setSrcDirs(emptyList<File>())
        res.setSrcDirs(emptyList<File>())
        resources.setSrcDirs(emptyList<File>())
    }
}

abstract class CopyFoodCatalog @Inject constructor(
    private val fileSystem: FileSystemOperations
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val catalogFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copyCatalog() {
        fileSystem.sync {
            from(catalogFile)
            into(outputDirectory)
        }
    }
}

val copyFoodCatalog = tasks.register<CopyFoodCatalog>("copyFoodCatalog") {
    catalogFile.set(rootProject.layout.projectDirectory.file("functions/catalog/foods-v1.json"))
    outputDirectory.set(layout.buildDirectory.dir("generated/assets/foodCatalog"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(copyFoodCatalog, CopyFoodCatalog::outputDirectory)
}

sonar {
    properties {
        property("sonar.projectKey", "ShareMate-Swent_sharemate")
        property("sonar.projectName", "sharemate")
        property("sonar.organization", "sharemate-swent")
        property("sonar.host.url", "https://sonarcloud.io")

        // Résultats des tests unitaires
        property(
            "sonar.junit.reportPaths",
            "${project.layout.buildDirectory.get()}/test-results/testDebugUnitTest/"
        )

        // Rapport Android Lint
        property(
            "sonar.androidLint.reportPaths",
            "${project.layout.buildDirectory.get()}/reports/lint-results-debug.xml"
        )

        // Rapport de couverture JaCoCo
        property(
            "sonar.coverage.jacoco.xmlReportPaths",
            "${project.layout.buildDirectory.get()}/reports/jacoco/jacocoTestReport/jacocoTestReport.xml"
        )
    }
}

// When a library is used both by robolectric and connected tests, use this function
fun DependencyHandlerScope.globalTestImplementation(dep: Any) {
    androidTestImplementation(dep)
    testImplementation(dep)
}

dependencies {
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // CameraX exposes ListenableFuture; Firestore otherwise supplies Guava only at runtime.
    implementation(libs.guava)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.google.identity)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.exifinterface)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.work.runtime.ktx)
    testImplementation(libs.androidx.work.testing)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.mlkit.text.recognition)
    testImplementation(libs.kotlinx.coroutines.test)
    implementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.mockito.core)
    globalTestImplementation(libs.androidx.junit)
    globalTestImplementation(libs.androidx.espresso.core)

    // ------------- Jetpack Compose ------------------
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    globalTestImplementation(composeBom)

    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    // Material Design 3
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    // Integration with activities
    implementation(libs.compose.activity)
    implementation(libs.androidx.navigation.compose)
    // Typed navigation routes (#452) are @Serializable destinations.
    implementation(libs.kotlinx.serialization.json)
    // Integration with ViewModels
    implementation(libs.compose.viewmodel)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    testImplementation(libs.mockwebserver)
    // Android Studio Preview support
    implementation(libs.compose.preview)
    debugImplementation(libs.compose.tooling)
    // UI Tests
    globalTestImplementation(libs.compose.test.junit)
    debugImplementation(libs.compose.test.manifest)

    // --------- Kaspresso test framework ----------
    globalTestImplementation(libs.kaspresso)
    globalTestImplementation(libs.kaspresso.compose)

    // ----------       Robolectric     ------------
    testImplementation(libs.robolectric)

    // ----------       Firebase     ------------
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.functions)
    implementation(libs.firebase.messaging)
}

tasks.withType<Test> {
    // Configure Jacoco for each tests
    configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

tasks.register("jacocoTestReport", JacocoReport::class) {
    dependsOn("compileDebugKotlin", "testDebugUnitTest")
    mustRunAfter("connectedDebugAndroidTest")

    reports {
        xml.required = true
        html.required = true
    }

    val fileFilter = listOf(
        "**/R.class",
        "**/R$*.class",
        "**/BuildConfig.*",
        "**/Manifest*.*",
        "**/*Test*.*",
        "android/**/*.*",
    )

    val debugTree = fileTree("${project.layout.buildDirectory.get()}/tmp/kotlin-classes/debug") {
        exclude(fileFilter)
    }

    val mainSrc = "${project.layout.projectDirectory}/src/main/java"
    sourceDirectories.setFrom(files(mainSrc))
    classDirectories.setFrom(files(debugTree))
    executionData.setFrom(fileTree(project.layout.buildDirectory.get()) {
        include("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
        include("outputs/code_coverage/debugAndroidTest/connected/*/coverage.ec")
    })
}

configurations.configureEach {
    exclude(group = "com.google.protobuf", module = "protobuf-lite")
}
