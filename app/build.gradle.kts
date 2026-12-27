plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The Note 30 is arm64. For the emulator: ./gradlew assembleDebug -Pabi=x86_64
val targetAbi = providers.gradleProperty("abi").getOrElse("arm64-v8a")
val rustTarget = mapOf(
    "arm64-v8a" to "aarch64-linux-android",
    "x86_64" to "x86_64-linux-android",
).getValue(targetAbi)

android {
    namespace = "app.fuckchanger"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "app.fuckchanger"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += targetAbi }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Personal builds only: signed with this machine's debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

abstract class CargoBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val target: Property<String>
    @get:Input abstract val abi: Property<String>
    @get:Internal abstract val ndk: DirectoryProperty
    @get:Internal abstract val workspace: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun run() {
        val host = ndk.get().dir("toolchains/llvm/prebuilt").asFile.listFiles()!!.first { it.isDirectory }
        val root = workspace.get().asFile
        val suffix = if (System.getProperty("os.name").startsWith("Windows")) ".cmd" else ""
        exec.exec {
            workingDir = root
            environment(
                "CARGO_TARGET_${target.get().uppercase().replace('-', '_')}_LINKER",
                "$host/bin/${target.get()}33-clang$suffix",
            )
            commandLine("cargo", "build", "--release", "-p", "changer-jni", "--target", target.get())
        }
        root.resolve("target/${target.get()}/release/libchanger.so")
            .copyTo(output.get().file("${abi.get()}/libchanger.so").asFile, overwrite = true)
    }
}

val cargoBuild = tasks.register<CargoBuild>("cargoBuild") {
    target = rustTarget
    abi = targetAbi
    ndk = androidComponents.sdkComponents.ndkDirectory
    workspace = rootProject.layout.projectDirectory
    sources.from(
        rootProject.fileTree("engine") { include("src/**", "Cargo.toml") },
        rootProject.fileTree("jni") { include("src/**", "Cargo.toml") },
        rootProject.files("Cargo.toml", "Cargo.lock"),
    )
}

androidComponents {
    onVariants { v ->
        v.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoBuild::output)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
