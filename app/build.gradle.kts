// Gradle build config

import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest

plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
  id("com.google.devtools.ksp")
  alias(libs.plugins.roborazzi)
}

// 调试密钥仅用于独立的 .debug 应用；正式发布绝不回退到它。
val debugKeystoreFile = file("${rootDir}/debug.keystore")
if (!debugKeystoreFile.exists()) {
  val javaHome = System.getProperty("java.home")
  val keytoolName = if (System.getProperty("os.name").lowercase().contains("win")) "keytool.exe" else "keytool"
  val keytool = File(javaHome, "bin/$keytoolName")
  val pb = ProcessBuilder(
    keytool.absolutePath,
    "-genkeypair", "-v",
    "-keystore", debugKeystoreFile.absolutePath,
    "-alias", "androiddebugkey",
    "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
    "-storepass", "android", "-keypass", "android",
    "-dname", "CN=Android Debug,O=Android,C=US"
  )
  pb.redirectErrorStream(true)
  check(pb.start().waitFor() == 0) { "无法生成调试签名密钥" }
}

// 本地配置不入库；CI 使用同一份密钥及环境变量。证书指纹入库，阻止意外换签名。
val releaseSigningProperties = Properties().apply {
  val config = rootProject.file("release-signing.properties")
  if (config.exists()) config.inputStream().use { load(it) }
}
fun signingValue(environment: String, property: String): String? =
  System.getenv(environment)?.takeIf { it.isNotBlank() }
    ?: releaseSigningProperties.getProperty(property)?.takeIf { it.isNotBlank() }
val releaseKeystore = signingValue("KEYSTORE_PATH", "storeFile")?.let { rootProject.file(it) }
val releaseStorePassword = signingValue("STORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("KEY_PASSWORD", "keyPassword")

val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
  group = "verification"
  description = "校验正式发布密钥与固定证书指纹，禁止临时签名"
  doLast {
    val keyFile = releaseKeystore
    check(keyFile != null && keyFile.isFile && releaseStorePassword != null &&
      releaseKeyAlias != null && releaseKeyPassword != null) {
      "RELEASE_SIGNING_MISSING: 正式版缺少固定签名配置。请配置 release-signing.properties 或 KEYSTORE_PATH / STORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD；不会使用调试签名。"
    }
    val store = KeyStore.getInstance(requireNotNull(keyFile), requireNotNull(releaseStorePassword).toCharArray())
    check(store.isKeyEntry(releaseKeyAlias) && store.getKey(releaseKeyAlias, requireNotNull(releaseKeyPassword).toCharArray()) != null) {
      "正式发布密钥别名或密码无效"
    }
    val certificate = store.getCertificate(releaseKeyAlias)
    val actual = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
      .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    val expected = rootProject.file("signing/release-cert.sha256").readText().trim().lowercase()
    check(expected.matches(Regex("[0-9a-f]{64}")) && actual == expected) {
      "RELEASE_SIGNING_CERT_MISMATCH: 正式发布证书与 signing/release-cert.sha256 不一致，已阻止生成无法覆盖安装的版本。"
    }
  }
}
tasks.configureEach {
  if (name == "preReleaseBuild" || name == "validateSigningRelease") dependsOn(verifyReleaseSigning)
}

android {
  ndkVersion = "29.0.14206865"
  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }
  // Explicitly package the prebuilt Vulkan runtime as well as our JNI bridge.
  sourceSets.getByName("main").jniLibs.srcDir("src/main/cpp/vendor/ncnn/lib")
  namespace = "com.example"
  compileSdk = 35
  buildToolsVersion = "36.1.0"

  defaultConfig {
    // Keep the package name; the exposed old signing identity is fully retired.
    applicationId = "com.aistudio.novelreader.kxmpzq"
    minSdk = 24
    targetSdk = 35
    versionCode = 340
    versionName = "2.0.8.4"
    externalNativeBuild {
      cmake { arguments += "-DANDROID_STL=c++_static" }
    }

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // 极致瘦身：当前目标设备均为 arm64（华为/主流手机）；保留其它 ABI 会多出约 16MB 原生库
    ndk {
      // 2026-09-21 改动：原先只有 release 是纯 arm64，debug 永远额外打一份 x86_64
      // —— 这就是 debug 包 62MB、release 包 23MB 的全部落差（x86_64 的 onnxruntime
      // 原生库约 38MB）。
      // 现在统一：默认只打 arm64（真机全是 arm64）。需要在 x86_64 模拟器上跑
      // ONNX 漫画翻译时显式加 -PincludeX86，因为走 ARM 翻译层执行 onnxruntime
      // 会 SIGSEGV（第十五轮实测）。
      abiFilters += if (project.hasProperty("includeX86")) {
        listOf("arm64-v8a", "x86_64")
      } else {
        listOf("arm64-v8a")
      }
    }

    // 仅保留中英文资源，去掉无用的 locale 资源
    resConfigs("zh-rCN", "en")
  }

  signingConfigs {
    create("release") {
      storeFile = releaseKeystore
      storePassword = releaseStorePassword
      keyAlias = releaseKeyAlias
      keyPassword = releaseKeyPassword
      enableV1Signing = false
      enableV2Signing = true
      enableV3Signing = true
      enableV4Signing = false
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = true
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      applicationIdSuffix = ".debug"
      resValue("string", "app_name", "Ciallo Reader · 调试版")
      signingConfig = signingConfigs.getByName("debugConfig")
      // 2026-09-21：debug 体积的主要来源已通过统一 arm64 解决（62MB → 41.8MB）。
      // 剩余与 release 的差距全部来自「不做混淆 / 资源精简」。
      // 需要更小体积时显式开启：./gradlew assembleDebug -PminifyDebug
      // （默认关闭 —— 混淆后断点与堆栈会难以阅读，日常调试得不偿失）
      isMinifyEnabled = project.hasProperty("minifyDebug")
    }
  }

  bundle {
    density {
      enableSplit = true
    }
    abi {
      enableSplit = true
    }
    language {
      enableSplit = true
    }
  }
  packaging {
    resources {
      // 依赖附带的开发文档、构建元数据和 proto 源描述不供运行时读取。
      // 仅排除打包副本；保留业务代码、生成类、服务注册及第三方授权说明。
      excludes += setOf(
        "META-INF/README.md",
        "kotlin-tooling-metadata.json",
        "google/protobuf/*.proto",
        // MDX uses RIPEMD128 directly, not the Picnic signature implementation.
        // R8 removes the Picnic code, but these dependency data files survive packaging.
        "org/bouncycastle/pqc/crypto/picnic/lowmcL1.bin.properties",
        "org/bouncycastle/pqc/crypto/picnic/lowmcL3.bin.properties",
        "org/bouncycastle/pqc/crypto/picnic/lowmcL5.bin.properties",
        // R8 keeps RIPEMD128 for MDX, not BC's legacy X.509 certificate reviewer.
        "org/bouncycastle/x509/CertPathReviewerMessages.properties",
        "org/bouncycastle/x509/CertPathReviewerMessages_de.properties"
      )
    }
    // 2026-09-21 瘦身：YOLO 气泡分割模型（4.0MB，压缩后约 2.3MB）不再打进 APK。
    // 实现方式：把文件从 app/src/main/assets/mt/ 移到仓库根的 models/ —— 它仍在 git 里
    // （jsDelivr CDN 需要），但不在任何 assets sourceSet 中，因此不会打进 APK。
    // （AGP 的 packaging {} 没有 assets 块，无法用 excludes 排除，故采用移目录方案。）
    // 运行时首次开启漫画翻译时与 det/rec 同批下载，源见 TranslateModelManager.bubbleModel。
    jniLibs {
      // ⚠️ 本值实测结论（2026-09-21）：**必须为 true**。
      //
      // true  = 原生库在 APK 内以**压缩**形式存储，安装时解压到文件系统
      //         （extractNativeLibs=true）→ APK 最小。实测 release 21.9MB。
      // false = 系统要直接从 APK 内 mmap 原生库，因此要求 .so **未压缩且按页对齐**
      //         （Android 官方文档对 extractNativeLibs=false 的硬性要求）。
      //         实测 release 直接涨到 42.2MB——libonnxruntime.so 未压缩 28.6MB 全计入。
      //
      // 中途曾按"false 才是压缩"的错误理解改成 false，实测体积翻倍后已改回。
      // 结论：想让 APK 小就用 true；false 换来的是安装后设备占用略小，代价是 APK 翻倍。
      useLegacyPackaging = true
    }
  }
  packagingOptions {
    jniLibs.useLegacyPackaging = true
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  kotlinOptions {
    jvmTarget = "11"
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val liveProbe = project.providers.gradleProperty("liveProbe").orElse("false").get()
        it.systemProperty("liveProbe", liveProbe)
        if (liveProbe == "true") {
          it.systemProperty("liveProbe.report", layout.buildDirectory.file("reports/comment-health.md").get().asFile)
          for (scheme in listOf("http", "https")) {
            for (setting in listOf("proxyHost", "proxyPort")) {
              val key = "$scheme.$setting"
              System.getProperty(key)?.let { value -> it.systemProperty(key, value) }
            }
          }
        }
        // MOBI regression fixtures need more heap than Gradle's default test worker.
        it.maxHeapSize = "2g"
        if (project.providers.gradleProperty("ciUnitTestDiagnostics").orNull == "true") {
          // Keep Robolectric's JVM provider consistent; real TLS assertions still execute.
          it.systemProperty("robolectric.conscryptMode", "OFF")
          project.providers.gradleProperty("ciRobolectricSdkDirectory").orNull?.let { sdkDirectory ->
            // All shards consume the same Maven Central artifacts prepared before testing.
            it.systemProperty("robolectric.dependency.dir", sdkDirectory)
          }
          // Each test class gets a clean process: no leaked Compose scheduler, cached
          // OkHttp platform, Android Keystore provider, or static application registry.
          it.forkEvery = 1L
          // The graphics-heavy comic shard has had a native SIGABRT with two concurrent
          // Robolectric workers. Serialize this shard; all test classes still run.
          it.maxParallelForks = if (project.providers.gradleProperty("ciUnitTestShard").orNull == "ui-comic") 1 else 2
          it.testLogging {
            events("started", "failed", "skipped")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
          }
        }
        if (project.providers.gradleProperty("ciUnitTestShard").isPresent) {
          // Truly live external service diagnostics are a separate manual suite.
          // Run locally with :app:testDebugUnitTest -PexternalSourceDiagnostics=true.
          it.useJUnit { excludeCategories("com.example.source.zlibrary.ExternalZLibrary") }
        }
        if (project.providers.gradleProperty("externalSourceDiagnostics").orNull == "true") {
          check(!project.providers.gradleProperty("ciUnitTestShard").isPresent)
          it.useJUnit { includeCategories("com.example.source.zlibrary.ExternalZLibrary") }
        }
        // CI shards are disjoint and exhaustive; local testDebugUnitTest still runs all tests.
        when (val shard = project.providers.gradleProperty("ciUnitTestShard").orNull) {
          null -> Unit
          "core" -> it.filter {
            excludeTestsMatching("com.example.source.*")
            excludeTestsMatching("com.example.ui.*")
          }
          "source" -> it.filter { includeTestsMatching("com.example.source.*") }
          "ui-comic" -> it.filter { includeTestsMatching("com.example.ui.comic.*") }
          "ui-components" -> it.filter { includeTestsMatching("com.example.ui.components.*") }
          "ui-other" -> it.filter {
            includeTestsMatching("com.example.ui.*")
            excludeTestsMatching("com.example.ui.comic.*")
            excludeTestsMatching("com.example.ui.components.*")
          }
          else -> error("Unknown CI test shard: $shard")
        }
        // JBR 21.0.10 的 C2 在编译 SQLiteStatement.executeInsert 时会 EXCEPTION_ACCESS_VIOLATION，
        // 整个测试 JVM 被杀掉（表现为"只跑了 183 个用例"而不是 600 个）。
        // 只把这个方法排除出 C2 编译，比整体降到 C1 更划算：Compose 测试不会因为解释执行变慢而超时。
        it.jvmArgs(
          "-XX:CompileCommand=exclude,android.database.sqlite.SQLiteStatement::executeInsert",
                    "-XX:CompileCommand=exclude,android.util.LruCache::evictAll",
                    "-XX:CompileCommand=exclude,android.database.sqlite.SQLiteConnection${'$'}PreparedStatementCache::entryRemoved",
          "-XX:+UseSerialGC",
        )
      }
    }
  }
}

// A CI-only dependency preparation task. Robolectric normally downloads these large
// Android jars from Maven Central inside every test worker. Resolve once, before
// running tests, instead of allowing transient HTTP 429 to fail hundreds of cases.
tasks.register("prepareCiTestDependencies") {
  group = "verification"
  description = "Resolve Android unit-test dependencies and pre-instrumented SDKs"
  doLast {
    // Match Robolectric 4.14.1 DefaultSdkProvider, for the SDKs exercised by the suite.
    val sdkVersions = listOf(
      "7.0.0_r1-robolectric-r1-i7", "7.1.0_r7-robolectric-r1-i7",
      "8.0.0_r4-robolectric-r1-i7", "8.1.0-robolectric-4611349-i7",
      "9-robolectric-4913185-2-i7", "11-robolectric-6757853-i7",
      "12.1-robolectric-8229987-i7", "13-robolectric-9030017-i7",
      "14-robolectric-10818077-i7", "15-robolectric-12650502-i7"
    )
    val directory = file(requireNotNull(project.providers.gradleProperty("ciRobolectricSdkDirectory").orNull))
    directory.mkdirs()
    // Only external artifacts need warming; Android project variants are built by the real test tasks.
    // A raw classpath file lookup is ambiguous for local Android libraries (AAR vs runtime classes).
    val externalArtifacts = configurations.getByName("debugUnitTestRuntimeClasspath").incoming.artifactView {
      componentFilter { it is org.gradle.api.artifacts.component.ModuleComponentIdentifier }
    }.files.files
    logger.lifecycle("Prepared ${externalArtifacts.size} external test artifacts")
    // Keep SDK requests serial and each artifact separately resolved/cached.
    for (version in sdkVersions) {
      val sdk = configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$version")
      ).apply { isTransitive = false }.singleFile
      sdk.copyTo(directory.resolve(sdk.name), overwrite = true)
    }
  }
}

// P5 防回归：需要 Compose 可组合项编译指标（跳过率/可重启性）时用
// `gradlew assembleDebug -PcomposeMetrics=true`，输出到 build/compose-metrics 与
// build/compose-reports。平时不开，不影响正常构建速度。
if (project.findProperty("composeMetrics") == "true") {
  composeCompiler {
    metricsDestination.set(layout.buildDirectory.dir("compose-metrics").get().asFile)
    reportsDestination.set(layout.buildDirectory.dir("compose-reports").get().asFile)
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  // Keep the original shader comparison fixtures out of production APKs.
  testImplementation(project(":liquidglass-core"))
  androidTestImplementation(project(":liquidglass-compose"))
  // 神回设置（排行榜风格 / 提示胶囊 / 陀螺仪视差）：小型 KV，与既有
  // SharedPreferences 体系并存，互不干扰。
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.core.ktx)
  implementation("androidx.window:window:1.3.0")
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.security.crypto)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(project(":backdrop"))
  // 第十一轮瘦身：flexible-bottomsheet-material3 引入后从未使用（全项目零 import），移除
  implementation("org.brotli:dec:0.1.2")
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // libavif + dav1d. Changing ImageDecoder's allocator still uses the device's AV1 codec.
  implementation("org.aomedia.avif.android:avif:1.3.0.841110fd")
  implementation("androidx.exifinterface:exifinterface:1.3.7")
  implementation(libs.jsoup)
  implementation("com.caverock:androidsvg-aar:1.4")
  implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
  implementation("org.commonmark:commonmark:0.24.0")
  implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
  implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.24.0")
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // 第十一轮瘦身：moshi-kotlin（连带 kotlin-reflect）已移除——仅有的两个序列化点
  //（BackupManager / RemoteEndpointProvider）改为 org.json 手写，JSON 兼容不变
  implementation(libs.okhttp)
  // 漫画翻译（第十五轮）：ONNX Runtime 跑 PP-OCR 检测/识别（纯 CPU，arm64）
  // 2026-09-21 瘦身尝试记录：官方精简版 `onnxruntime-mobile` 在 Maven 上没有 1.28.0
  //（其版本号与 android 版不同步），无法直接替换，保持完整版。
  // 若将来要继续瘦身，这是唯一的「大块」入口：换 mobile 版并实测 PP-OCR + YOLO 分割。
  implementation("com.microsoft.onnxruntime:onnxruntime-android:1.28.0")
  // 第十七轮：ML Kit 移除（国内设备普遍无谷歌服务）——在线兜底改腾讯交互翻译（国内直连免费）
  implementation(libs.quickjs.kt)
  implementation(libs.cronet.api)
  implementation(libs.cronet.embedded)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation("org.json:json:20240303")
  testImplementation(libs.mockwebserver)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  androidTestImplementation(libs.mockwebserver)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
}



// Keep the actual Room schema under version control for subsequent migrations.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
