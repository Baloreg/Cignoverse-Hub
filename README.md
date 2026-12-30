# Cignoverse Hub — app Android

Portale del Club del Cigno e app manager: scarica, installa e aggiorna le app
del Cignoverse dal catalogo `https://www.cignoverse.it/apps.json`.

- Package: `it.cignoverse.hub`, minSdk 26, Kotlin, nessuna libreria esterna.
- Permessi: internet e installazione pacchetti (consenso Android richiesto
  all'utente alla prima installazione).
- Per pubblicare una nuova versione di un'app: carica l'APK firmato con la
  stessa chiave, aggiorna `versionName`, `versionCode` e `apkUrl` in
  `public/apps.json`. L'hub mostrerà «Aggiorna» a chi ha una versione vecchia.
- Build: `./gradlew assembleRelease` (firma da configurare con la chiave
  custodita fuori dal repository).

## Installazione e Google Play Protect

L'APK è distribuito dal sito, fuori da Google Play: Play Protect può mostrare
un avviso perché lo sviluppatore non è ancora riconosciuto e perché l'app
manager dichiara il permesso di installazione pacchetti. Non è di per sé un
segno di malware, ma installa solo l'APK scaricato da cignoverse.it.

1. Se compare «Scansione app consigliata» o un avviso con «Altri dettagli» /
   «Dettagli», tocca i dettagli e poi «Installa comunque», se presente, e
   conferma «Installa».
2. Se l'installazione è bloccata senza «Installa comunque», controlla in
   Play Store → icona profilo → Play Protect → Impostazioni: puoi disattivare
   temporaneamente «Analizza le app con Play Protect», installare e
   riattivarla subito dopo. Fallo solo per questo APK, di cui conosci la fonte.
3. Se hai attiva la Protezione avanzata dell'account Google, le installazioni
   fuori da Play possono essere bloccate del tutto: in quel caso serve
   installare da Google Play (test interno/chiuso) o rimuovere la protezione
   avanzata dal dispositivo, scelta da valutare con attenzione.
4. Alternativa pulita a lungo termine: account Play Console (25 USD una
   tantum), caricamento AAB in test interno (fino a 100 tester) e, per gli
   account personali nuovi, test chiuso con almeno 12 tester per 14 giorni
   prima della produzione. Da Play l'installazione non mostra questi avvisi.
