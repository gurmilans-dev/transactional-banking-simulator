# ADR-0008 — JWT di breve durata e refresh token a rotazione

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Una SPA deve autenticare l'utente verso un'API servita da istanze senza stato. La sessione deve:

- sopravvivere al ricaricamento della pagina;
- essere revocabile (uscita, cambio password, disabilitazione, cambio ruoli, furto sospetto), anche con richieste concorrenti;
- non esporre credenziali riutilizzabili a script iniettati nella pagina.

Il progetto vuole inoltre rendere visibile il funzionamento di Spring Security.

## Decisione

### Access token

JWT di 10 minuti, che la SPA tiene in memoria e invia nell'header `Authorization`. L'applicazione lo valida con il supporto *resource server* di Spring Security, secondo questo profilo:

| Elemento | Regola |
|---|---|
| Algoritmo | Solo `RS256`; qualunque altro valore, compreso `none`, è rifiutato. |
| Header | `typ: at+jwt`; `kid` che identifica la chiave pubblica. |
| `iss` | Valore fisso configurato per l'applicazione; deve coincidere. |
| `aud` | Valore fisso dell'API; deve essere presente. |
| `sub` | Identificativo dell'utente. |
| `iat`, `exp` | Obbligatori; `exp` = `iat` + 10 minuti; tolleranza sull'orologio di 30 secondi. |
| `jti` | Identificativo unico del token. |
| `roles` | Elenco di ruoli noti; un ruolo sconosciuto rende il token non valido. |
| `av` | `security_version` dell'utente al momento dell'emissione. |

Il client non interpreta il token: lo tratta come una stringa opaca.

### Refresh token e sessioni

- **Refresh token:** valore casuale opaco di 256 bit, salvato solo come hash SHA-256, nel cookie `fb_refresh` (`HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/auth`). Scade dopo 7 giorni di inattività.
- **Famiglia di sessione:** ogni accesso crea una famiglia, con la `security_version` dell'utente e una scadenza assoluta di 30 giorni. I refresh token sono anelli della sua catena.
- **Validità:** un refresh token vale solo se non è consumato né scaduto, la famiglia non è revocata né scaduta, la versione della famiglia coincide con quella corrente dell'utente e l'utente è attivo.
- **Rotazione:** il rinnovo legge famiglia e utente con `FOR SHARE`, consuma il token con un `UPDATE` condizionale ed emette un successore nella stessa famiglia.
- **Revoca atomica:** revocare significa aggiornare una sola riga, quella della famiglia (uscita, riuso) oppure la `security_version` dell'utente (cambio password, disabilitazione, cambio ruoli). Un successore creato in concorrenza con la revoca nasce già inutilizzabile.
- **Riuso:** un token consumato da meno di 10 secondi è una collisione tra schede e riceve `401 REFRESH_TOKEN_ROTATED`, senza revoca e senza `Set-Cookie`. Oltre la tolleranza è un riuso: la famiglia viene revocata, con voce di audit e notifica di sicurezza. Il coordinamento tra schede è in [DI-18](../DESIGN_ISSUES.md#di-18--rinnovo-della-sessione-tra-più-schede).
- **Protezioni del cookie:** rinnovo e uscita richiedono un header `Origin` presente e uguale all'origine dell'applicazione. Le risposte che contengono token hanno `Cache-Control: no-store`.

### Credenziali e accesso

- **Password:** Argon2id tramite `DelegatingPasswordEncoder`, con parametri scelti in M2 secondo le raccomandazioni OWASP correnti e misurando il tempo sulla macchina.
- **Limite agli hash:** un semaforo limita gli hash simultanei; oltre il limite l'accesso risponde subito `503`.
- **Accesso senza finestre:** la password si verifica fuori transazione. Poi, nella transazione che crea la sessione, l'utente si rilegge con `FOR SHARE` e si controlla che hash, versione e stato non siano cambiati nel frattempo.
- **Esiti negativi che modificano lo stato** (tentativi falliti, blocco, revoca per riuso): i casi d'uso restituiscono un risultato (`sealed interface`) e confermano la modifica. Il controller traduce in `401` o `429` fuori dalla transazione. Un'eccezione annullerebbe proprio la modifica di sicurezza.
- **Forza bruta:** blocco di 15 minuti dopo 5 tentativi falliti, con contatore nel database; limiti di frequenza su nginx.

### Chiavi di firma

Fornite dalla configurazione, mai generate all'avvio, così che riavvii e più istanze condividano le stesse chiavi.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Keycloak o altro identity provider (OIDC) | Più vicino a una banca reale. Costa circa un giorno di configurazione e nasconde la catena dei filtri, che è ciò che si vuole capire. La validazione come resource server resterebbe identica: è l'evoluzione naturale. |
| Sessione lato server con cookie | Più semplice e con revoca immediata. Con più istanze richiede un archivio di sessioni condiviso, e insegna meno del modello a token, il più diffuso nelle architetture a servizi. |
| JWT a lunga durata senza refresh | Un token rubato varrebbe per giorni e non sarebbe revocabile. |
| Token in `localStorage` | Leggibile da qualunque script iniettato. |
| HS256 (chiave simmetrica) | Più semplice, e sufficiente con un solo emittente che è anche l'unico verificatore. RS256 costa poco in più e permette a un futuro verificatore esterno di validare i token senza poterli firmare. |
| Refresh token come JWT | Non serve che sia autodescrittivo: va comunque cercato nel database per la rotazione e la revoca. |
| Revoca aggiornando tutte le righe dei token della famiglia | Un `UPDATE` vede solo le righe esistenti all'inizio dell'istruzione: un successore inserito in concorrenza sfuggirebbe alla revoca. |
| Verifica dello stato dell'utente su ogni richiesta | Elimina la finestra dei 10 minuti, ma aggiunge una lettura a ogni richiesta. Si applica solo alle operazioni privilegiate ([DI-19](../DESIGN_ISSUES.md#di-19--verifica-corrente-delle-autorizzazioni)). |
| `noRollbackFor` sulle eccezioni di autenticazione | Fragile: basta un'eccezione diversa per perdere la modifica, e il comportamento non è visibile nella firma del metodo. |

## Conseguenze

**Positive**

- Istanze senza stato: ogni istanza valida l'access token da sola, con un profilo che rifiuta token emessi per altri usi.
- Revoca atomica anche con richieste concorrenti.
- Un refresh token rubato e usato viene scoperto alla prima collisione con il legittimo proprietario.
- Il refresh token non è accessibile a JavaScript.

**Negative**

- **La revoca non è immediata per gli access token già emessi:** uscita, cambio password, disabilitazione e cambio ruoli valgono per quei token solo alla scadenza, cioè al più dopo 10 minuti. Il blocco dei conti **non** copre questo rischio, perché un operatore può agire anche sui conti bloccati e disabilitare un cliente non blocca i suoi conti. Da M5 le operazioni privilegiate e quelle che muovono denaro confrontano la claim `av` con la versione corrente ([DI-19](../DESIGN_ISSUES.md#di-19--verifica-corrente-delle-autorizzazioni)). Per le letture dei propri dati la finestra resta, documentata.
- Un cambio di ruoli invalida anche le sessioni in corso: l'utente deve rifare l'accesso. È accettato, perché i cambi di ruolo sono rari.
- Più parti mobili di una sessione: famiglie, versioni, rotazione, tolleranza, pulizia.
- Se la risposta vincente di un rinnovo si perde del tutto, dopo la tolleranza il token consumato viene trattato come riuso: logout e notifica di sicurezza. È un falso positivo raro e dichiarato.
- Argon2id costa memoria e CPU per ogni accesso; il semaforo ne limita la concorrenza, a costo di rifiutare accessi durante un picco.
- La rotazione delle chiavi di firma (più chiavi pubbliche attive insieme) non è implementata nella v1; il `kid` la rende possibile in seguito.

## Verifica

- Profilo del token: firma alterata, algoritmo diverso o `none`, `typ`, `iss` o `aud` errati, claim mancanti, token non ancora valido o scaduto: tutti rifiutati.
- Rotazione: il token precedente non vale più.
- Rinnovo contro revoca, in entrambi gli ordini (RC-23); accesso contro cambio di password o disabilitazione (RC-24).
- Rinnovi paralleli: un solo successore, nessuna revoca, nessun cookie cancellato (RC-11).
- Riuso oltre la tolleranza: famiglia revocata, verificata da una nuova connessione, voce di audit presente.
- Contatore dei tentativi esatto con richieste parallele e confermato nonostante la risposta `401` (RC-12).
- Limite agli hash: accessi oltre il limite rifiutati con `503`.
- `Origin` assente, `null` o diverso: `403`.
- Matrice ruolo × endpoint; test di accesso incrociato; formato `{argon2}` degli hash salvati.
- Da M5: token di un operatore conservato e poi superato, rifiutato sulle operazioni privilegiate.

## Note di implementazione

**M5 (blocco e riuso; la decisione non cambia).**

- **Blocco** (`UserStore.recordFailedLogin`): un solo `UPDATE … RETURNING` conta il fallimento e, al 5° consecutivo, imposta `locked_until` e azzera il contatore; nelle espressioni di `SET` PostgreSQL legge la riga precedente, quindi le due `CASE` vedono lo stesso valore. La clausola `WHERE locked_until IS NULL OR locked_until <= :now` fa sì che un fallimento durante il blocco non cambi nulla. Con il blocco attivo l'accesso non calcola l'hash. Il ricontrollo `FOR SHARE` nella transazione della sessione copre un blocco confermato mentre l'hash era in corso. Rischi residui (blocco deliberato, enumerazione) in [DI-34](../DESIGN_ISSUES.md#di-34--blocco-deliberato-ed-enumerazione-tramite-il-blocco).
- **Riuso** (`AuthenticationService.consumedAgain`): la revoca per riuso è un `UPDATE` condizionale della famiglia, **senza** leggerla prima `FOR SHARE`. Due riusi simultanei che prendessero entrambi il lock condiviso e poi volessero scrivere si attenderebbero a vicenda: deadlock, `40P01`. La mutazione che aggiunge il `FOR SHARE` fa fallire `RefreshReuseIT`.
- **`consume()` che non aggiorna nulla** significa che un'altra richiesta ha appena consumato lo stesso token: è `REFRESH_TOKEN_ROTATED`, non un errore.
- **Tolleranza** misurata con il `Clock` dell'applicazione su `consumed_at`, così i test la verificano spostando l'orologio di test (9 s e 11 s).
- **Non ancora implementati:** voce di audit e notifica di sicurezza per `REUSE_DETECTED` e per il blocco (i moduli `audit` e `notifications` sono vuoti); limiti di frequenza su nginx.

**M5 (cambio password e verifica corrente; la decisione non cambia).**

- **Cambio password** (`ProfileService.changePassword`, `UserStore.changePassword`): gli hash si calcolano fuori transazione, come all'accesso. Un solo `UPDATE` sostituisce l'hash, incrementa `security_version` e azzera contatore e blocco, **condizionato all'hash appena verificato**: di due cambi concorrenti ne riesce uno (`ProfileIT`, ordine forzato con il lock della riga). L'incremento della versione è la revoca: nessuna famiglia di sessione va aggiornata, perché il rinnovo confronta la versione della famiglia con quella dell'utente.
- **Password attuale errata = accesso fallito.** Usa lo stesso `recordFailedLogin`: al 5° errore scatta il blocco di 15 minuti, che vale anche per l'accesso. È una scelta: impedisce di indovinare la password da una sessione rubata, al prezzo di permettere a chi ha quella sessione di bloccare l'accesso con password (rischio già descritto in DI-34).
- **Verifica corrente** (DI-19): `@RequiresCurrentAuthorization` e `CurrentAuthorizationInterceptor` confrontano la claim `av` con la versione corrente prima di ogni operazione che modifica qualcosa. Errore `401 ACCESS_TOKEN_OUTDATED`. È una lettura, non un lock: resta una finestra di millisecondi tra il controllo e il commit dell'operazione.

## Revisioni

- **Fase 0** — Aggiunti:
  - il profilo completo del token (DI-12);
  - le famiglie di sessione, la versione di sicurezza e la revoca atomica (DI-14);
  - i risultati al posto delle eccezioni per gli esiti di sicurezza (DI-13);
  - il limite agli hash e il ricontrollo all'accesso (DI-15);
  - la tolleranza tra schede (DI-18).
  
  Corretta la conseguenza che indicava il blocco dei conti come copertura dei token residui, perché non vale per gli operatori (DI-19). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
