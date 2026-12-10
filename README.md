# MyMusic

App Android per la riproduzione di musica locale, sviluppata con Kotlin, Jetpack Compose, Room e Media3.

## Tecnologie

- Kotlin e Jetpack Compose per l'interfaccia.
- Room per il database locale.
- Media3 / ExoPlayer per la riproduzione audio.
- ExecuTorch 1.6.0 con backend XNNPACK per il runtime del modello di classificazione musicale.

## Modello di riconoscimento dei generi

Il progetto contiene un modello CNN basato su GTZAN, con 10 classi:

- blues
- classical
- country
- disco
- hiphop
- jazz
- metal
- pop
- reggae
- rock

Il modello esportato per Android è `app/src/main/assets/genre_cnn.pte`.

Il runtime ExecuTorch è fornito da `app/libs/executorch.aar`.

Il codice Kotlin che carica il modello ed esegue un'inferenza è `app/src/main/java/com/mymusic/ai/GenreModelRunner.kt`.

### Stato attuale dell'integrazione AI

**Nota importante:** il runner è predisposto per caricare il modello e ricevere un tensore già elaborato, ma non esegue ancora la decodifica dei brani né il calcolo delle caratteristiche audio log-mel.

Inoltre, la scansione della libreria (`LocalMusicScanner`) al momento recupera i generi disponibili tramite MediaStore e conserva il genere già salvato nel database: non invoca ancora il classificatore AI.

La presenza del file `.pte` e del runner non significa quindi che i generi mancanti vengano già riconosciuti automaticamente nell'app.

Per completare l'integrazione occorre implementare il preprocessing audio compatibile con il modello e collegare l'inferenza alla scansione, salvando poi il genere previsto nel database.

### Input richiesto dal modello

Il runner si aspetta un tensore float32 con forma `[1, 1, 128, 150]`.

Prima dell'inferenza, l'audio deve essere convertito in mono a 16 kHz e trasformato in una rappresentazione log-mel coerente con il training:

- FFT: 1024
- Hop length: 320 campioni
- Mel bins: 128
- Frequenze: da 20 a 8000 Hz
- Potenza dello spettrogramma: 2
- Conversione in dB con riferimento 1.0 e floor a -80 dB
- Finestra: 150 frame (circa 3 secondi)
- Normalizzazione: media `-17.3050041199`, deviazione standard `15.4595794678`

Le etichette e i parametri sono riportati anche in `preprocess.json`. L'ordine delle 10 classi deve rimanere quello definito nel file.

### Sorgenti e rigenerazione del modello

I file sorgente e i pesi usati per esportare il modello sono:

- `genre_cnn.py`
- `model.safetensors`
- `preprocess.json`

Lo script di esportazione ExecuTorch è `esporta_genre_cnn_executorch.py`.

Per eseguirlo servono un ambiente Python compatibile con le versioni di PyTorch ed ExecuTorch usate per l'esportazione, oltre a `safetensors`.

Lo script legge `model.safetensors` e `preprocess.json` dalla cartella principale e genera `genre_cnn.pte` nella stessa cartella. Dopo l'esportazione, il modello va copiato in:

`app/src/main/assets/genre_cnn.pte`

Il file `.pte` nella cartella principale è un artefatto temporaneo di esportazione; quello negli assets dell'app è quello incluso nell'applicazione.

## Requisiti e build Android

- Android Studio
- JDK 17 per la compilazione dell'app
- Android SDK 35
- Gradle Wrapper incluso nel repository

Aprire il progetto in Android Studio, attendere il Gradle Sync e avviare la build.

Il progetto usa l'AAR locale `app/libs/executorch.aar`; il file deve essere presente perché è dichiarato tra le dipendenze di `app/build.gradle.kts`.

## File locali e generati

Non versionare configurazioni locali o output di build, ad esempio:

- `local.properties`
- `.gradle/`
- `**/build/`
- ambienti virtuali Python (`.venv/`, `.venv-ai/`)
- cache Python (`__pycache__/`)

Questi percorsi sono gestiti dal `.gitignore`.

## Limiti del modello

Il modello è basato sul dataset GTZAN e riconosce soltanto le 10 classi elencate sopra. Non è garantito che classifichi correttamente ogni brano della libreria: generi ibridi, registrazioni atipiche e generi non presenti nel dataset possono produrre previsioni poco accurate.