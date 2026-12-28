import java.net.URI
import java.security.MessageDigest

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
        versionCode = 4
        versionName = "0.4.0"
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

/** The AI voice model is too big for git, so it is fetched once and checked. */
abstract class FetchModel : DefaultTask() {
    @get:Input abstract val source: Property<String>
    /** File name to SHA-256. */
    @get:Input abstract val files: MapProperty<String, String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun run() = files.get().forEach { (name, sum) ->
        val f = output.get().file("ai/$name").asFile
        f.parentFile.mkdirs()
        URI("${source.get()}/$name").toURL().openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
        val got = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        check(got == sum) { "$name is not the expected file: $got" }
    }
}

val fetchModel = tasks.register<FetchModel>("fetchModel") {
    source = "https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/1be2e319a10a88ff2d268eb1ec2977740df729f2/int8"
    files = mapOf(
        "converter.onnx" to "17c254cb33ca437f192d80e3bdc9cfdde39620aeb995a472345352e393955b64",
        "ref_encoder.onnx" to "2e8b8b34c880b6f5759b31e7a8ee4ac0a5eeeca2362ec5d1270c10793703ad02",
    )
}

androidComponents {
    onVariants { v ->
        v.sources.assets?.addGeneratedSourceDirectory(fetchModel, FetchModel::output)
        v.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoBuild::output)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
