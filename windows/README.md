# MyWhoosh2Garmin per Windows

Versione desktop dell'app Android: Java 21, JavaFX, Maven. Stessa logica: scarica le attività da
MyWhoosh, corregge il FIT, lo dichiara come registrato da un Garmin Edge (opzionale) e lo carica su Garmin Connect.

- Finestra con stato dei collegamenti, sincronizzazione manuale e registro
- Icona nell'area di notifica: chiudendo la finestra l'app resta attiva e continua i controlli
- Controllo automatico ogni 1/2/3/6/12/24 ore, con notifiche di Windows
- Avvio automatico con Windows (ridotta a icona)
- Token cifrati con DPAPI di Windows (leggibili solo dal tuo utente)

## Requisiti

- JDK 21 e Maven 3.9 nel PATH (`java -version`, `mvn -v`)

## Compilare e avviare

```bat
cd windows
mvn package
avvia.bat
```

`mvn package` crea `target\mywhoosh2garmin.jar` con dentro tutto (JavaFX incluso): si avvia anche con
`javaw -jar target\mywhoosh2garmin.jar`. Il jar contiene le librerie native di JavaFX per il sistema su
cui compili: compilalo su Windows.

Per sviluppo: `mvn javafx:run`.

## Primo utilizzo

1. **MyWhoosh → Accedi…**: email e password. La password non viene salvata, solo il token.
2. **Garmin Connect → Accedi…**: si apre la pagina di login Garmin in un Chromium integrato; dopo il login la
   finestra si chiude da sola. **La prima volta** scarica Chromium (~100 MB) in `%APPDATA%\MyWhoosh2Garmin\jcef-bundle`:
   può volerci qualche minuto. Se Chromium non parte, l'app ripiega sul browser di JavaFX.
3. **Sincronizza ultima attività** per provare, poi attiva il **controllo automatico**.
4. Sull'orologio attiva **Physio TrueUp**, così il Training Load arriva anche al dispositivo.

Dati dell'app in `%APPDATA%\MyWhoosh2Garmin`: `settings.json`, `secrets.bin` (token cifrati), `app.log`.
Per ripartire da zero basta chiudere l'app e cancellare la cartella.

## Stato di verifica — leggere prima di fidarsi

| Parte | Stato |
|---|---|
| `FitFileProcessor` (porting Java del Kotlin) | **Testato**: stessi 35 controlli della versione Android (`tools/fit-test`) |
| `FitDeviceSpoofer` | **Testato**: 66 controlli (`tools/fit-spoof-test`) |
| Sync, client MyWhoosh e Garmin, salvataggio token, controllo automatico | **Testati** contro un server finto locale: 54 controlli su richieste, header, form, multipart, refresh, 401/409, puntatore (`tools/core-test`) |
| UI JavaFX (finestra, dialog, WebView di ripiego) | **Non compilata** in sviluppo: JavaFX non era scaricabile. Aspettati qualche ritocco al primo `mvn package` |
| Login Garmin in Chromium (`GarminCefLogin`, JCEF) | Controllata solo contro uno schema delle API JCEF scritto a mano: firme reali non verificate |
| Script che cattura il ticket nella pagina Garmin | **Testato** in Node con fetch/XHR simulati: 12 controlli (`tools/hook-test`) |
| DPAPI (JNA) | Non eseguita: compilata contro la firma di `Crypt32Util` |
| Login Garmin con un account reale | **Mai provato**, né con Chromium né con JavaFX |
| API MyWhoosh e Garmin reali | **Non verificate**, come nella versione Android (endpoint non ufficiali) |

## Architettura

```
Launcher ── MainApp (JavaFX) ── finestra, TrayManager (AWT), MyWhooshLoginDialog
                 │               login Garmin: GarminCefLogin (Chromium/JCEF, Swing) → ripiego GarminLoginWindow (WebView JavaFX)
                 │
            SyncService ──────── syncLatest() manuale / syncNew() automatica (puntatore in settings.json)
             │        │
   MyWhooshClient   GarminClient     java.net.http + Gson
             │        │
            FitFileProcessor → FitDeviceSpoofer
                 │
   SecretStore (DPAPI) · Settings · AutoSyncScheduler · WindowsStartup · AppLog
```

Il core (`core`, `fit`, `mywhoosh`, `garmin`, `sync`) non dipende da JavaFX.

## Training Load su Garmin

Come nella versione Android: con l'opzione **Fai contare le attività nel Training Load Garmin** il FIT
dichiara un Garmin Edge 840 come dispositivo (`FitDeviceSpoofer`), così Garmin calcola Training Load,
Training Effect e Recovery.

⚠️ Va contro le condizioni d'uso di Garmin, che può bloccare la cosa in qualsiasi momento. Pensato per uso personale.

## Test

Dopo `mvn package` (il jar contiene Gson e JNA), da `windows\`:

```bat
mkdir target\test-tools
javac -cp target\mywhoosh2garmin.jar -d target\test-tools tools\fit-test\FitTestMain.java tools\fit-spoof-test\SpoofCli.java tools\core-test\com\mywhoosh2garmin\win\garmin\CoreTest.java tools\core-test\com\mywhoosh2garmin\win\sync\SchedulerTest.java

java -cp "target\mywhoosh2garmin.jar;target\test-tools" com.mywhoosh2garmin.win.garmin.CoreTest
java -cp "target\mywhoosh2garmin.jar;target\test-tools" com.mywhoosh2garmin.win.sync.SchedulerTest

pip install fitdecode
python tools\fit-test\run_tests.py "target\mywhoosh2garmin.jar;target\test-tools"
python tools\fit-spoof-test\test_spoof.py "target\mywhoosh2garmin.jar;target\test-tools"

rem script di cattura del ticket (serve Node.js)
javac -cp target\mywhoosh2garmin.jar -d target\test-tools tools\hook-test\PrintHook.java
java -cp "target\mywhoosh2garmin.jar;target\test-tools" PrintHook target\hooks
node tools\hook-test\hook_test.mjs target\hooks mw2g-ticket:
```
