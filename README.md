# MyMusic

App Android Kotlin + Jetpack Compose, Room e Media3.

## Riconoscimento automatico dei generi (offline)

MyMusic include il modello GTZAN Music Genre CNN del repository
[anmolsehgal/gtzan-genre-cnn](https://huggingface.co/anmolsehgal/gtzan-genre-cnn).
Il modello viene eseguito sul dispositivo; i file audio non vengono caricati né
inviati a servizi remoti.

Durante la scansione della libreria:

- i generi già presenti nei metadati MediaStore hanno la precedenza;
- i brani senza genere vengono analizzati e ricevono una delle 10 etichette
  del modello (blues, classical, country, disco, hiphop, jazz, metal, pop,
  reggae, rock);
- il genere inferito viene salvato nel database e mantenuto nelle scansioni
  successive, senza sovrascrivere i generi già presenti nei metadati;
- la classificazione usa finestre audio da 3 secondi sovrapposte al 50% e
  media le probabilità delle finestre del brano.

Il modello mobile è `app/src/main/assets/genre_cnn.ptl`; la configurazione di
normalizzazione e le etichette sono in `preprocess.json`.
La dipendenza Android attuale è `org.pytorch:pytorch_android_lite:2.1.0`.
È un runtime Lite legacy: il progetto lo usa come ponte pratico per il modello
TorchScript già convertito; per una distribuzione a lungo termine è opportuno
pianificare la migrazione a ExecuTorch.

### Limiti

Il modello è stato valutato sul dataset GTZAN (10 generi occidentali e 1.000
clip). L'accuratezza dichiarata nel test è 91% su 100 brani; non è una garanzia
sulla libreria personale. Brani ibridi, generi non inclusi e registrazioni
molto diverse dal dataset possono essere classificati male.

### Rigenerare il modello mobile

Per rigenerare `genre_cnn.ptl`, mettere `genre_cnn.py` e `model.safetensors`
accanto a `tools/export_genre_model.py` ed eseguire lo script con PyTorch,
`safetensors` e `huggingface_hub` installati. Il modello risultante viene
salvato negli assets.

## Build

Aprire il progetto in Android Studio con JDK 17 e Android SDK 35, eseguire
Gradle Sync e poi avviare l'app su un dispositivo Android. La prima build deve
scaricare le dipendenze Maven, incluso il runtime PyTorch Lite.
