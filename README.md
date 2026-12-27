# MyWhoosh2Garmin — App Android

Scarica le attività da MyWhoosh e le carica su Garmin Connect, a mano o ogni N ore in background.

## Versione Windows

In `windows/` c'è la versione desktop (Java 21, JavaFX, Maven) con la stessa logica, icona nell'area
di notifica e controllo automatico. Istruzioni in [`windows/README.md`](windows/README.md).

## Aprire il progetto

1. Android Studio Ladybug (2024.2) o successivo, JDK 17
2. `File → Open` sulla cartella `mywhoosh2garmin`, poi attendi il Gradle sync
3. Il progetto include il Gradle wrapper (8.9), `libs.versions.toml` (AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.10.01)

Non servono librerie da aggiungere a mano (Jsoup e FIT SDK **non** sono più usati).

## Stato di verifica — leggere prima di fidarsi

| Parte | Stato |
|---|---|
| `FitFileProcessor` (fix medie potenza/FC, temperatura, CRC) | **Testato** su JVM con file FIT sintetici (vedi `tools/fit-test`) |
| `FitDeviceSpoofer` (dispositivo Garmin nel FIT) | **Testato** su JVM, 66 controlli con file FIT sintetici e `fitdecode` (vedi `tools/fit-spoof-test`). Che Garmin conti davvero l'attività nel Training Load va verificato col primo upload reale |
| Build Android / Compose / Retrofit | **Non compilato** in sviluppo: serve il primo sync in Android Studio, aspettati qualche ritocco |
| Login Garmin (WebView + scambio DI) | **Mai eseguito.** Costanti confrontate con fonti pubbliche, ma non provate con un account reale |
| API MyWhoosh (`users/login`, `ridelogs`) | **Non verificate.** Endpoint e nomi dei campi vengono da documentazione non ufficiale |
| Upload su Garmin | Endpoint `upload-service/upload/.fit` non verificato in questa sessione |

## Architettura

```
MainActivity (Compose Navigation) ── HomeScreen / LoginScreen
        │
   MainViewModel  ──  stato connessioni osservabile, sync manuale, toggle auto-sync
        │
   ├── MyWhooshRepository   login, lista attività (ordinate per data), download FIT
   ├── GarminRepository     scambio ticket → token DI, refresh, upload
   ├── FitFileProcessor     fix in-place del FIT (fail-safe: se non capisce il file lo lascia invariato)
   │     └── FitDeviceSpoofer  dichiara il FIT come registrato da un Garmin Edge (Java)
   └── TokenStorage         EncryptedSharedPreferences (AES-256)

SyncWorker (WorkManager)    controllo periodico, notifiche
GarminWebViewLoginActivity  login Garmin, cattura il serviceTicketId
```

## Login Garmin

Il service ticket **non** arriva da un redirect: è il campo `serviceTicketId` della risposta JSON di
`/mobile/api/login`. La WebView inietta uno script che intercetta fetch/XHR e lo inoltra all'app
(ripiego: controlla anche un eventuale redirect). Il ticket scade in pochi secondi e viene scambiato subito su
`diauth.garmin.com` con `grant_type=…/oauth/grant/service_ticket` e `service_url`.
I client ID DI sono provati in ordine (`…_2025Q2`, `…_2024Q4`, `…_DI`); il refresh usa quello che ha funzionato.

Se Garmin cambia il flusso, il punto da guardare è `GarminWebViewLoginActivity` (`HOOK_JS`) e `GarminApiService.kt` (costanti in fondo).

## Cosa fa `FitFileProcessor`

- Se `session.avg_power` / `avg_heart_rate` sono mancanti, li calcola dai `record` (potenza: media includendo gli zeri; FC: escluse le misure non valide)
- Invalida il campo temperatura dei `record`
- Ricalcola il CRC. Modifiche solo in-place, la lunghezza del file non cambia
- Con più `session`, file concatenati, header anomali o compressed timestamp su record/session: **non tocca nulla**

## Training Load su Garmin (`FitDeviceSpoofer`)

Garmin calcola Training Load, Training Effect, Recovery e Training Status solo per attività registrate da un
suo dispositivo o arrivate da partner certificati (Zwift, ROUVY, TrainerRoad, Tacx). I FIT di MyWhoosh caricati
così verrebbero ignorati. `FitDeviceSpoofer`, chiamato da `FitFileProcessor` dopo il fix:

- `file_id`: manufacturer = Garmin (1), product = Edge 840 (4062), product_name svuotato
- `device_info` del creatore (device_index 0): stesse modifiche; sensori (rullo, fascia) invariati
- CRC ricalcolato, lunghezza invariata, dati della pedalata non toccati
- Fail-safe: CRC errato, file concatenati/troncati, `file_id` senza manufacturer → file invariato, motivo in `notes`

Attivo di default; si disattiva con `TokenStorage.spoofGarminDevice = false`. Sull'orologio attiva **Physio TrueUp**.
È scritto in Java per poterlo compilare e testare senza il compilatore Kotlin.

⚠️ Dichiarare un dispositivo che non ha registrato l'attività va contro le condizioni d'uso di Garmin,
che può bloccare la cosa in qualsiasi momento. Pensato per uso personale.

## Sincronizzazione automatica

WorkManager, intervallo predefinito 6 ore (minimo di sistema per i lavori periodici: 15 minuti). Android può ritardare
l'esecuzione con Doze/risparmio energetico. Il puntatore all'ultima attività è dell'ID MyWhoosh e lo aggiorna solo il Worker;
la sincronizzazione manuale non lo sposta (eventuali duplicati li scarta Garmin con HTTP 409).

### Sincronizzazione chiesta da un'altra app

Altre app (es. [Hybrid Coach](https://github.com/andreaferra/hybrid-coach)) possono avviare subito la stessa
sincronizzazione del Worker con l'azione `com.mywhoosh2garmin.action.SYNC_NOW` (`ui/SyncRequestActivity`, senza schermata):

```kotlin
startActivity(Intent("com.mywhoosh2garmin.action.SYNC_NOW").setPackage("com.mywhoosh2garmin"))
```

Se manca il login a MyWhoosh o Garmin si apre l'app. L'esito arriva con la solita notifica del Worker.

## Limiti noti

- Senza `FitDeviceSpoofer` le attività **non contribuiscono** a Training Load/Status su Garmin (vedi sopra);
  con lo spoofer dovrebbero, ma non è ancora stato provato con un account reale.
- L'intervallo del controllo automatico nell'app è fisso a 6 ore (`SyncWorker.schedule(context, intervalHours)` lo supporta già; manca solo il selettore nella `HomeScreen`, vedi prototipo `mywhoosh2garmin-settings.jsx`).
- Credenziali e token sono salvati cifrati, ma le API usate sono non ufficiali: possono cambiare o essere bloccate senza preavviso.

## Test FIT

```bash
cd tools/fit-test
kotlinc ../../app/src/main/java/com/mywhoosh2garmin/processor/FitFileProcessor.kt TestMain.kt -include-runtime -d fittest.jar
pip install fitdecode
python3 run_tests.py
```

## Test spoofer

```bash
mkdir -p /tmp/cls
javac -d /tmp/cls app/src/main/java/com/mywhoosh2garmin/processor/FitDeviceSpoofer.java tools/fit-spoof-test/SpoofCli.java
pip install fitdecode
python3 tools/fit-spoof-test/test_spoof.py /tmp/cls
```
