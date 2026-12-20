# Samurai AA — Progetto Android Studio (Kotlin)

Progetto nativo Android Auto per **Suzuki Samurai 1.3 (1988)** calibrato sul monitor portatile **10,26" (1600×600, 8:3)** con palette `#121212` + `#F5A623` ricavata dalla tua schermata di avvio.

## Cosa include
- **Android for Cars App Library 1.7.0** (`NavigationTemplate` + `SurfaceCallback` personalizzato a tutta larghezza 1600×600).
- **Sensori del telefono che esegue l'app** (`SamuraiSensorEngine.kt`): gravità/accelerometro filtrati, tara salvata e GPS. Android Auto visualizza lo stato ricevuto dall'app sul telefono, non legge i sensori della radio.
- **Traccia locale persistente**, statistiche ed esportazione GPX tramite selettore file; il grafico mostra solo i 300 punti più recenti, il file esporta tutti i punti salvati.
- **Banner Google Maps opzionale** (`MapsNotificationListenerService.kt`): basato sulle notifiche permanenti di Maps; il rilevamento è indicativo e può non riconoscere correttamente ogni notifica.
- **Logo animato monocromatico Samurai Cabrio** stile MudRunner/SnowRunner nell'angolo in basso a sinistra.
- **`dhu_1600x600.ini`**: configurazione pronta per testare il monitor da 10,26" sul PC con il Desktop Head Unit (DHU).

## Come aprirlo e testarlo in Android Studio
1. Estrai la cartella `SamuraiAA`.
2. Apri **Android Studio** → **Open** → seleziona la cartella `SamuraiAA` e attendi il **Gradle Sync**.
3. Collega il telefono Android via USB (o avvia un emulatore) ed esegui `app` (`Run`).
4. Sul telefono apri **Samurai AA** e premi:
   - **`1. Attiva permessi GPS`** e scegli la **posizione precisa**. Consenti anche le notifiche per vedere l'avviso di registrazione.
   - *(opzionale)* **`2. Notifiche Google Maps`** per mostrare il banner delle svolte solo quando Maps sta guidando.
5. Per vederla su **schermo Android Auto 1600×600 dal PC** (Desktop Head Unit):
   - In Android Studio installa **Android Auto Desktop Head Unit Emulator** da *SDK Manager → SDK Tools*.
   - Sul telefono: *Impostazioni → Android Auto → tocca 10 volte su "Versione"* per attivare la modalità sviluppatore → menu in alto a destra → **Avvia server unità principale** e abilita **Sorgenti sconosciute**.
   - Da terminale:
     ```bash
     adb forward tcp:5277 tcp:5277
     desktop-head-unit -c dhu_1600x600.ini
     ```
   *(Puoi copiare la tua immagine di boot reale dentro `app/src/main/res/drawable/` se vorrai aggiungerla anche allo splash nativo.)*

## Inclinometro e registrazione

- Fissa il telefono **piano, schermo verso l'alto, parte superiore verso la marcia**. Su terreno piano e a veicolo fermo premi **Tara zero**. Se ruoti o sposti il telefono, ripeti la tara.
- È un indicatore estetico/orientativo: accelerazioni, frenate, vibrazioni e posizione del supporto possono alterarlo. Non usarlo per decisioni di sicurezza o per determinare il rischio di ribaltamento.
- Avvia la traccia dal telefono o da Android Auto. In registrazione l'app prova ad avviare un servizio di posizione con notifica; alcuni dispositivi possono vietarne l'avvio da Android Auto in background: in tal caso apri l'app sul telefono e avvia lì la registrazione. Il GPS richiede posizione precisa e segnale disponibile.
- Ferma e riprendi per creare segmenti separati. La traccia resta nel database privato dell'app fino a cancellazione o disinstallazione; **la disinstallazione elimina i dati**. Esporta preventivamente il GPX dal telefono per conservarne una copia. Interruzione forzata, riavvio del telefono, spazio esaurito e restrizioni del produttore possono interrompere l'acquisizione; la registrazione non riparte automaticamente.
- L'odometro iniziale è zero se non ne esiste uno già salvato; è una stima GPS, non la lettura del veicolo. Direzione e quote GPS sono indicative.

## Installazione e Google Play Protect

- L'APK `app/build/outputs/apk/debug/app-debug.apk` è una **build debug** firmata con la chiave di debug locale; va usata solo per prove da una fonte di cui ci si fida. La presenza della firma debug non garantisce l'approvazione di Play Protect.
- Per distribuire l'app, genera una **release firmata** con una chiave personale conservata in sicurezza (Android Studio → Build → Generate Signed Bundle / APK) e valuta una distribuzione tramite Google Play, ad esempio un test interno. Anche una release firmata può essere segnalata: il giudizio dipende da Google e dal motivo specifico dell'avviso, non è risolvibile con una modifica certa al codice.
- Controlla il testo esatto della segnalazione e, se ritieni che sia un falso positivo, invia l'app a Google per la revisione tramite i canali ufficiali di Play Protect. Non è necessario disattivare Play Protect per analizzare il problema.
- Un errore di firma incompatibile durante l'aggiornamento è distinto da Play Protect: una nuova build deve usare la stessa chiave della versione installata. Non disinstallare alla leggera: prima esporta le tracce perché la disinstallazione cancella i dati dell'app.

