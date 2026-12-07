# Integrare FitDeviceSpoofer in MyWhoosh2Garmin

## 1. Copia il file

`app/src/main/java/com/mywhoosh2garmin/processor/FitDeviceSpoofer.java`
va nello stesso package di `FitFileProcessor.kt`. Android Studio compila Java e Kotlin
insieme, quindi non serve nessuna dipendenza nuova.

## 2. Chiamalo dopo il fix e prima dell'upload

In tutti i punti in cui fai download → fix → upload (`SyncWorker.doWork()` e la sync
manuale in `MainViewModel`), subito dopo `fitProcessor`:

```kotlin
// bytes = output di FitFileProcessor
val spoof = FitDeviceSpoofer.spoof(bytes, FitDeviceSpoofer.PRODUCT_EDGE_840)
if (!spoof.changed) Log.w("Sync", "FIT non modificato: ${spoof.reason}")
val toUpload = spoof.bytes   // passa questo a garminRepo.upload…
```

Se il file non è come se lo aspetta, `spoof` restituisce i byte originali: l'upload va
comunque, ma l'attività non conterà nel Training Load (vedi `reason` nel log).

## 3. (Opzionale) Interruttore nelle impostazioni

In `TokenStorage`:

```kotlin
var spoofGarminDevice: Boolean
    get() = prefs.getBoolean("spoof_garmin_device", true)
    set(value) = prefs.edit().putBoolean("spoof_garmin_device", value).apply()
```

e chiama lo spoofer solo `if (storage.spoofGarminDevice)`.

## 4. Sull'orologio

Attiva **Physio TrueUp**, così il Training Load passa dal Connect al dispositivo.

## Cosa modifica

- `file_id`: manufacturer = Garmin, product = Edge 840 (4062), product_name svuotato
- `device_info` del creatore (device_index 0): stesse modifiche. I sensori (rullo, fascia) restano invariati
- CRC ricalcolato; la lunghezza del file non cambia; i dati (potenza, FC, ...) non vengono toccati

Altri ID disponibili: `PRODUCT_EDGE_530`, `PRODUCT_EDGE_830`, `PRODUCT_EDGE_1040`.

## Test

```bash
mkdir -p /tmp/cls
javac -d /tmp/cls app/src/main/java/com/mywhoosh2garmin/processor/FitDeviceSpoofer.java tools/fit-spoof-test/SpoofCli.java
pip install fitdecode
python3 tools/fit-spoof-test/test_spoof.py /tmp/cls
```

66 controlli: little/big-endian, header 12/14 byte, developer fields, compressed timestamp,
sensori non toccati, record identici, CRC validato da fitdecode, idempotenza; nessuna
modifica su CRC errato, file concatenati/troncati, file_id senza manufacturer, file non FIT.
