import com.android.build.api.artifact.SingleArtifact
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import java.util.Properties
import java.io.File
plugins {
 alias(libs.plugins.android.application)
 alias(libs.plugins.kotlin.android)
 alias(libs.plugins.kotlin.compose)
 alias(libs.plugins.kotlin.serialization)
 alias(libs.plugins.roborazzi)
}
// The touch haptic primitives need a normal install-time permission in every APK.
abstract class DeclareTouchVibrationPermission : DefaultTask() {
 @get:InputFile
 @get:PathSensitive(PathSensitivity.NONE)
 abstract val mergedManifest: RegularFileProperty

 @get:OutputFile
 abstract val outputManifest: RegularFileProperty

 @TaskAction
 fun declarePermission() {
  val androidNamespace = "http://schemas.android.com/apk/res/android"
  val permission = "android.permission.VIBRATE"
  val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
  val manifest = factory.newDocumentBuilder().parse(mergedManifest.get().asFile)
  val permissions = manifest.getElementsByTagName("uses-permission")
  if ((0 until permissions.length).none {
    permissions.item(it).attributes.getNamedItemNS(androidNamespace, "name")?.nodeValue == permission
   }) {
   val declaration = manifest.createElement("uses-permission")
   declaration.setAttributeNS(androidNamespace, "android:name", permission)
   manifest.documentElement.insertBefore(declaration, manifest.getElementsByTagName("application").item(0))
  }
  val output = outputManifest.get().asFile
  output.parentFile.mkdirs()
  TransformerFactory.newInstance().newTransformer().transform(DOMSource(manifest), StreamResult(output))
 }
}

android {
 namespace = "dev.boy.finboy"
 compileSdk = 36
 defaultConfig { applicationId = "dev.boy.finboy"; minSdk = 31; targetSdk = 36; versionCode = 8; versionName = "0.6.0"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
 // Self-update feed origin. Public builds leave it empty and point to GitHub Releases instead.
 // Set -PupdateOrigin=https://updates.example.com to serve /downloads/finboy.json yourself.
 val updateOrigin = providers.gradleProperty("updateOrigin").orNull?.trim().orEmpty()
 if (updateOrigin.isNotEmpty()) {
  val authority = updateOrigin.substringAfter("://", "")
  require((updateOrigin.startsWith("http://") || updateOrigin.startsWith("https://")) &&
   authority.isNotEmpty() && authority.none { char -> char.isWhitespace() || char in "/?#@\\\"" }) {
   "updateOrigin must be an HTTP(S) origin without a path"
  }
 }
 defaultConfig.buildConfigField("String", "UPDATE_ORIGIN", "\"$updateOrigin\"")
 val signingPath = providers.gradleProperty("releaseSigningFile").orNull
 if (signingPath != null) signingConfigs.create("release") {
  val signingFile = rootProject.file(signingPath)
  val props = Properties().apply { signingFile.inputStream().use { load(it) } }
  storeFile = File(props.getProperty("storeFile")).let { if (it.isAbsolute) it else File(signingFile.parentFile, it.path) }
  storePassword = props.getProperty("storePassword")
  keyAlias = props.getProperty("keyAlias"); keyPassword = props.getProperty("keyPassword")
 }
 buildTypes {
  debug { applicationIdSuffix = ".debug" }
  release {
   isMinifyEnabled = true; isShrinkResources = true
   if (signingPath != null) signingConfig = signingConfigs.getByName("release")
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
  }
 }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.maxHeapSize = "2g"; it.systemProperty("robolectric.graphicsMode", "NATIVE") } }
 packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
kotlin {
 compilerOptions {
  jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
 }
}
androidComponents {
 onVariants { variant ->
  val declareVibration = tasks.register<DeclareTouchVibrationPermission>(
   "declare${variant.name.replaceFirstChar(Char::uppercaseChar)}TouchVibrationPermission",
  )
  variant.artifacts.use(declareVibration)
   .wiredWithFiles(DeclareTouchVibrationPermission::mergedManifest, DeclareTouchVibrationPermission::outputManifest)
   .toTransform(SingleArtifact.MERGED_MANIFEST)
 }
 onVariants(selector().withBuildType("debug")) { variant ->
  val code = providers.gradleProperty("debugVersionCode")
  val name = providers.gradleProperty("debugVersionName")
  variant.outputs.forEach { output ->
   if (code.isPresent) output.versionCode.set(code.map(String::toInt))
   if (name.isPresent) output.versionName.set(name)
  }
 }
}
dependencies {
 implementation(platform(libs.compose.bom))
 implementation(libs.compose.ui); implementation(libs.compose.foundation); implementation(libs.material3)
 implementation(libs.activity); implementation(libs.lifecycle)
 implementation(libs.haze)
 implementation(libs.haze.blur)
 implementation(libs.media3.exoplayer); implementation(libs.media3.hls); implementation(libs.media3.session); implementation(libs.media3.okhttp); implementation(libs.media3.ui)
 implementation(libs.okhttp); implementation(libs.coil); implementation(libs.work)
 implementation(libs.serialization); implementation(libs.coroutines)
 debugImplementation(libs.compose.tooling); debugImplementation(libs.compose.test.manifest)
 testImplementation(libs.junit); testImplementation(libs.mockwebserver); testImplementation(libs.coroutines.test)
 testImplementation(libs.robolectric); testImplementation(libs.compose.test); testImplementation(libs.roborazzi); testImplementation(libs.roborazzi.compose)
}
