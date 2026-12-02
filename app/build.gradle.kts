plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/**
 * Quanti commit ha questo ramo, e a quale commit sta: `versionCode` e suffisso
 * della debug, cosi' chi ha l'app da `apk-latest` sa quale build ha in mano.
 * Senza git (un sorgente in zip) si ripiega su 1 e "ignoto".
 *
 * `providers.exec` e non `ProcessBuilder`: con la configuration cache accesa
 * Gradle vieta i processi lanciati a mano durante la configurazione.
 */
fun comando(vararg argomenti: String): String? = runCatching {
    providers.exec {
        commandLine(argomenti.toList())
        // Un git che non risponde non e' un errore di build: e' il caso dello
        // zip senza storia, e sotto ha gia' il suo ripiego.
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().ifEmpty { null }
}.getOrNull()

// Senza git il numero si da' a mano, `-Pcaelum.versionCode=410`: con 1 Android
// rifiuta di installare sopra la build di `apk-latest`.
val commitCount: Int = comando("git", "rev-list", "--count", "HEAD")?.toIntOrNull()
    ?: providers.gradleProperty("caelum.versionCode").orNull?.toIntOrNull()
    ?: 1
val commitSha: String = comando("git", "rev-parse", "--short", "HEAD") ?: "ignoto"

/** La versione che si legge sullo store: si alza a mano a ogni rilascio. */
val VERSIONE = "1.0.0"

/**
 * La chiave dello store, letta da fuori: `CAELUM_KEYSTORE` (percorso),
 * `CAELUM_KEYSTORE_PASSWORD`, `CAELUM_KEY_ALIAS`, `CAELUM_KEY_PASSWORD`, come
 * variabili d'ambiente o proprieta' Gradle. Il file non entra mai nel
 * repository. Senza, la release esce non firmata. Vedi `PUBBLICAZIONE.md`.
 */
fun segreto(nome: String): String? =
    providers.environmentVariable(nome).orElse(providers.gradleProperty(nome)).orNull?.ifBlank { null }

val chiaveStore: String? = segreto("CAELUM_KEYSTORE")
val chiaveStorePassword: String? = segreto("CAELUM_KEYSTORE_PASSWORD")
val chiaveAlias: String? = segreto("CAELUM_KEY_ALIAS")
val chiavePassword: String? = segreto("CAELUM_KEY_PASSWORD")
val firmaDiRilascio: Boolean =
    chiaveStore != null && chiaveStorePassword != null && chiaveAlias != null && chiavePassword != null


/** Gli agganci della galleria nella build di debug: `-Pcattura=true`. */
val agganciCattura = providers.gradleProperty("cattura").orNull == "true"

android {
    namespace = "com.caelumweather"
    // 37.2: Compose 1.13 (BOM 2026.11.01) vuole almeno la 37.1.
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.caelumweather"
        minSdk = 26
        targetSdk = 36

        versionCode = commitCount
        // "1.0.0" per lo store; la debug aggiunge lo SHA (`versionNameSuffix`).
        versionName = VERSIONE
    }

        // Chiave di debug fissa e versionata (le credenziali pubbliche di
        // Android): le build di `apk-latest` si installano una sopra l'altra.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (firmaDiRilascio) {
            create("release") {
                storeFile = rootProject.file(chiaveStore!!)
                storePassword = chiaveStorePassword
                keyAlias = chiaveAlias
                keyPassword = chiavePassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = "-$commitSha"
            // Non debuggabile: con le ottimizzazioni ridotte la geometria a ogni
            // fotogramma costa piu' del doppio, e si misurerebbe un'app che non esiste.
            isDebuggable = false

            // Gli agganci della galleria non possono dipendere da
            // `BuildConfig.DEBUG`, che AGP ricava da `isDebuggable` (spento qui
            // sopra). Accesi solo con `-Pcattura=true` (galleria in CI, profilo,
            // prove sul telefono): l'APK di `apk-latest` non li ha, perche'
            // l'Activity e' esportata e chiunque potrebbe far mostrare a Caelum
            // un'allerta che nessuno ha diramato.
            buildConfigField("boolean", "AGGANCI_CATTURA", agganciCattura.toString())
        }
        release {
            // R8 con le regole di proguard-rules.pro: senza le regole di
            // kotlinx.serialization la previsione non si legge piu', in silenzio.
            // La CI la compila a ogni giro, cosi' il flag e' verificato.
            isMinifyEnabled = true
            isShrinkResources = true

            // Mai agganci nella release (vedi debug).
            buildConfigField("boolean", "AGGANCI_CATTURA", "false")
            // Firmata solo se la chiave di caricamento c'e' (vedi `segreto`).
            if (firmaDiRilascio) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true

        // Per `BuildConfig.AGGANCI_CATTURA`; da AGP 8 va chiesto.
        buildConfig = true
    }

    lint {
        // Lint referta e non blocca: il rapporto va nel log della CI.
        textReport = true
        warningsAsErrors = false
        abortOnError = false
        checkDependencies = false
    }

    testOptions {
        unitTests {
            // I test leggono colori del tema e stringhe.
            isIncludeAndroidResources = true
            // I test parlano italiano anche sui runner in inglese (`tr()`);
            // Robolectric legge la lingua da `robolectric.properties`. CONTESTO §49.
            all {
                it.systemProperty("user.language", "it")
                it.systemProperty("user.country", "IT")
                // Robolectric scarica `android-all` alla prima prova: Maven
                // Central risponde spesso 429 ai runner condivisi, il mirror
                // di Google no.
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2",
                )
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // Il ViewModel arriva da `by viewModels()` (activity-ktx), niente `viewModel()`.

    // Per collectAsStateWithLifecycle: con il semplice collectAsState la
    // raccolta continua anche con l'app in sottofondo.
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)

    // Installa il baseline profile anche fuori dal Play Store (l'APK di
    // `apk-latest`); la raccolta in CI la usa per leggerlo. CONTESTO §45.
    implementation(libs.androidx.profileinstaller)

    // Niente `ui-tooling`: il progetto non ha `@Preview`, si guarda in mano
    // o negli scatti della CI.

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)

    // Il Data Layer: localita', unita' e lingua all'orologio (`sync/`).
    implementation(libs.play.services.wearable)

    implementation(libs.glance.appwidget)
    // WorkManager: la rete garantita quando l'app non e' aperta (widget, notifiche).
    implementation(libs.androidx.work.runtime.ktx)
    // I widget dipingono una bitmap su un Canvas loro (`widget/paint/`): niente glance-material3.

    // Solo test, fuori dall'APK: Robolectric per i parser che passano da android.util.Xml.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
