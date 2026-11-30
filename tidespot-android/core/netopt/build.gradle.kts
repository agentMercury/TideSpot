plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.tidespot.core.netopt"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Windows 非 ASCII 项目路径下，test worker 需显式 UTF-8 编码才能正确加载测试类（与 :core:data 一致）
tasks.withType<Test>().configureEach {
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8")
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
    }
}

dependencies {
    // 依赖 :core:data 以复用 TideSpotUrls 主机白名单（api 暴露，:app 侧无需再显式依赖）
    api(project(":core:data"))
    // api 暴露 okhttp3.Dns / Call.Factory / OkHttpClient 给 :app 注入使用
    api(libs.okhttp)
    // api 暴露 MapLibre 的 HttpRequestUtil，供 :app 间接安装自定义 OkHttp 客户端（避免 :app 直接依赖 maplibre）
    api(libs.maplibre.android.sdk)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // P1：定时/换网刷新优选池（Worker + 唯一周期任务）
    implementation(libs.work.runtime.ktx)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}
