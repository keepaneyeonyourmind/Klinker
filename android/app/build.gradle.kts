import java.net.URI
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val useUsbServer = providers.gradleProperty("cementflowUsb").orNull == "true"
val debugApiPort = providers.gradleProperty("cementflowDebugPort").orNull?.let {
    requireNotNull(it.toIntOrNull()?.takeIf { port -> port in 1..65535 }) { "Invalid debug API port" }
} ?: 8080
val parallelInstall = providers.gradleProperty("cementflowParallelInstall").orNull == "true"
fun httpsOrigin(property: String) = providers.gradleProperty(property).orNull?.let { value ->
    URI(value).also {
        require(it.scheme == "https" && it.host != null && ':' !in it.host && it.port in -1..65535 && it.port != 0 &&
            it.userInfo == null && it.query == null && it.fragment == null && it.path in listOf("", "/")) {
            "$property must be an HTTPS origin (IPv4 or DNS name, optional port)"
        }
    }
}
val lanUrl = httpsOrigin("cementflowLanUrl")
val publicUrl = httpsOrigin("cementflowHttpsUrl")
val lanCa = providers.gradleProperty("cementflowLanCa").orNull?.let(::file)
require((lanUrl == null) == (lanCa == null)) { "Set cementflowLanUrl and cementflowLanCa together" }
require(listOf(lanUrl != null, publicUrl != null, useUsbServer).count { it } <= 1) {
    "Choose one of public HTTPS, LAN HTTPS, or USB debug mode"
}
val debugHttpsUrl = publicUrl ?: lanUrl
val debugHost = if (useUsbServer) "127.0.0.1" else "10.0.2.2"

abstract class DebugNetworkResources : DefaultTask() {
    @get:Input abstract val apiHost: Property<String>
    @get:Input abstract val allowCleartext: Property<Boolean>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val caPem: RegularFileProperty
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun generate() {
        val root = output.get().asFile
        root.deleteRecursively()
        val trust = caPem.orNull?.asFile?.let { file ->
            val pem = file.readText().trim()
            require(pem.matches(Regex("-----BEGIN CERTIFICATE-----\\s+[A-Za-z0-9+/=\\s]+-----END CERTIFICATE-----"))) {
                "cementflowLanCa must be one PEM CA certificate"
            }
            val ca = CertificateFactory.getInstance("X.509")
                .generateCertificate(pem.byteInputStream()) as X509Certificate
            require(ca.basicConstraints >= 0) { "cementflowLanCa must be a CA certificate, not the server leaf" }
            root.resolve("raw/klinker_lan_ca.crt").apply { parentFile.mkdirs(); writeText(pem + "\n") }
            """<trust-anchors><certificates src="@raw/klinker_lan_ca" /></trust-anchors>"""
        }
        root.resolve("xml/debug_network_security.xml").apply {
            parentFile.mkdirs()
            writeText(
                """
                <network-security-config>
                    <base-config cleartextTrafficPermitted="false" />
                    <domain-config cleartextTrafficPermitted="${allowCleartext.get()}">
                        <domain includeSubdomains="false">${apiHost.get()}</domain>
                        ${trust.orEmpty()}
                    </domain-config>
                </network-security-config>
                """.trimIndent() + "\n",
            )
        }
    }
}

androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    val task = tasks.register<DebugNetworkResources>("generateDebugNetworkResources") {
        apiHost.set(debugHttpsUrl?.host ?: debugHost)
        allowCleartext.set(debugHttpsUrl == null)
        lanCa?.let { caPem.fileValue(it) }
        output.set(layout.buildDirectory.dir("generated/res/debugNetwork"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(task, DebugNetworkResources::output)
}

android {
    namespace = "com.example.cementflow"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.cementflow"
        minSdk = 24
        targetSdk = 37
        versionCode = 2
        versionName = "1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val origin = publicUrl?.toASCIIString()?.trimEnd('/') ?: "http://10.0.2.2:8080"
        buildConfigField("String", "DEMO_API_URL", "\"$origin\"")
        buildConfigField("boolean", "NEEDS_LOCAL_NETWORK", (publicUrl == null).toString())
    }

    buildTypes {
        debug {
            val origin = debugHttpsUrl?.toASCIIString()?.trimEnd('/') ?: "http://$debugHost:$debugApiPort"
            buildConfigField("String", "DEMO_API_URL", "\"$origin\"")
            buildConfigField("boolean", "NEEDS_LOCAL_NETWORK", (publicUrl == null && !useUsbServer).toString())
            if (parallelInstall) applicationIdSuffix = ".ryoku"
        }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
