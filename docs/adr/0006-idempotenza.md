# ADR-0006 — Idempotenza con risposta salvata nella stessa transazione

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Una richiesta di bonifico può andare a buon fine sul server mentre la risposta si perde (timeout, rete instabile, pagina chiusa). Il client non sa se l'operazione è avvenuta; se riprova, rischia un doppio addebito. Lo stesso accade con un doppio clic o con un retry automatico.

Il problema ha tre parti:

1. **Effetto:** una richiesta ripetuta non deve produrre un secondo effetto.
2. **Risposta:** chi ripete deve ricevere una risposta precisa e verificabile, non una rappresentazione che dipende da quando la chiede.
3. **Esito incerto:** chi ha perso la risposta, anche dopo aver chiuso la pagina, deve poter sapere che cosa è successo senza rischiare di ripetere l'operazione.

Riguarda tutte le operazioni non idempotenti per natura: bonifici, aperture di conto, depositi, prelievi, storni.

## Decisione

**Chiave.** Il client invia un header `Idempotency-Key`, obbligatorio sulle operazioni sensibili: un UUID casuale generato quando l'utente conferma l'operazione e riusato in ogni tentativo. La chiave vale per la coppia (utente, chiave).

**Dove vive.** Nel **servizio applicativo**, dentro la transazione del caso d'uso, con una chiamata esplicita. Un filtro HTTP non può farlo, perché gira fuori dalla transazione aperta dal servizio.

**Meccanismo**, nella stessa transazione dell'effetto:

1. Il servizio acquisisce il lock consultivo transazionale derivato da (utente, chiave), con `pg_advisory_xact_lock`. Un'altra richiesta con la stessa chiave attende, al più per il tempo massimo di lock; oltre, riceve `409 IDEMPOTENCY_IN_PROGRESS`.
2. Se esiste una riga confermata per quella chiave, confronta l'impronta (SHA-256 della forma canonica del comando): se coincide restituisce la risposta salvata, altrimenti `422 IDEMPOTENCY_KEY_REUSED`.
3. Altrimenti inserisce la riga (la chiave primaria resta l'ultima difesa), esegue l'operazione e **salva la risposta**: codice, header rilevanti da un elenco chiuso (oggi `Location`) e corpo esatto, in una colonna `text`.
4. Il controller invia **sempre** il corpo salvato, anche alla prima esecuzione: prima risposta e replay sono identici per costruzione.

**Semantica del replay.**

- Si riproducono solo le esecuzioni riuscite (`2xx`), con lo stesso codice, gli stessi header salvati e lo stesso corpo byte per byte, più `Idempotent-Replayed: true`. `X-Request-Id` e `Date` sono quelli della nuova richiesta.
- Il corpo descrive la risorsa al momento della prima esecuzione, non il suo stato attuale.
- Un errore non consuma la chiave.
- La chiave è onorata per **almeno 24 ore**; finché la pulizia non la rimuove resta onorata; dopo la rimozione, una richiesta con quella chiave è nuova.

**Verifica di un esito incerto.** `GET /idempotency-keys/{key}`:

- tenta il lock consultivo della chiave per al più 2 secondi: se non lo ottiene risponde `IN_PROGRESS`;
- se lo ottiene e trova la riga, risponde `COMPLETED` con la risposta salvata;
- se lo ottiene e non trova la riga, risponde `404 IDEMPOTENCY_KEY_NOT_FOUND`.

**Obblighi del client** ([specifica API §8.4](../API_SPECIFICATION.md#84-obblighi-del-client)).

- Prima dell'invio salva in `localStorage` solo chiave, tipo di operazione e istante: nessun dato finanziario. I dettagli si recuperano dal backend.
- Dopo un timeout o un ricaricamento mostra "esito da verificare" e verifica.
- Considera conclusivo un `404` solo dopo una finestra di assestamento di 60 secondi dall'invio, perché il server conclude ogni richiesta interattiva in circa 7 secondi.
- Non si affida alla verifica oltre 23 ore.
- Non trasforma mai un esito incerto in una nuova operazione senza una conferma esplicita dell'utente.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Rigenerare la risposta dalla risorsa corrente | Il corpo cambierebbe nel tempo (saldo di un conto appena aperto, nomi delle parti): il contratto "stessa risposta" sarebbe falso e i test non deterministici. |
| Ricevuta fatta solo di dati immutabili | DTO diversi e nomi "fotografati" sul trasferimento, cioè dati in più nel ledger, per ottenere ciò che il salvataggio della risposta dà con una colonna. |
| Promettere "stessa risorsa", non "stessa risposta" | Semplice e legittimo, ma più debole e più difficile da verificare. |
| Identificativo della risorsa scelto dal client (`PUT /transfers/{id}`) | Elegante e idempotente per natura. Meno generale: non si applica a comandi che non creano una risorsa con identificativo scelto dal client. |
| Chiavi in Redis con scadenza | Non transazionale con il database: chiave registrata ed effetto mancante (o il contrario) dopo un guasto. |
| Deduplica per contenuto in una finestra di tempo | Euristica: blocca anche due bonifici identici e legittimi, e non protegge oltre la finestra. |
| Riga di idempotenza in una transazione separata, con stato "in corso" | Necessaria quando l'operazione ha effetti esterni. Qui ogni effetto è nel database; lo stato "in corso" porterebbe la pulizia degli stati rimasti appesi dopo un crash. L'esecuzione in corso si riconosce invece dal lock consultivo. |
| Filtro HTTP o annotazione con aspetto | Il filtro gira fuori dalla transazione; l'aspetto nasconde l'ordine dei passi, mentre la chiave deve venire prima dei lock sui conti. |
| Corpo in `jsonb` | `jsonb` riordina le chiavi e normalizza gli spazi: l'identità byte per byte andrebbe persa. |
| Richiesta completa salvata nel browser | Permetterebbe di reinviarla dopo un ricaricamento, ma lascerebbe dati finanziari sul dispositivo. Ripetere un'operazione "non eseguita" è comunque sicuro. |

## Conseguenze

**Positive**

- Garanzia forte: al più un'esecuzione riuscita per chiave, anche con richieste concorrenti.
- Replay verificabile con un confronto di byte.
- Nessuno stato intermedio da gestire o ripulire dopo un crash.
- Un esito incerto è sempre verificabile entro la finestra, e non autorizza mai da solo una nuova esecuzione.
- Due richieste identiche si mettono in fila sulla chiave, non sui conti.

**Negative**

- Una tabella che cresce a ogni operazione sensibile, con il corpo delle risposte, e richiede pulizia periodica.
- Una richiesta concorrente con la stessa chiave attende tenendo una connessione occupata; il tempo massimo di attesa va limitato.
- Il controller invia un JSON già serializzato: lo schema della risposta va dichiarato esplicitamente perché compaia nel documento OpenAPI.
- Il meccanismo funziona perché l'operazione è interamente nel database. Un'operazione con effetti esterni richiederebbe la variante con stato "in corso".
- Dopo un ricaricamento il client non può reinviare la stessa richiesta con la stessa chiave: se l'operazione non è avvenuta, l'utente la ripete.
- La finestra di assestamento di 60 secondi vale solo finché la gerarchia dei tempi resta quella dichiarata: modificarla richiede di rivedere anche questa decisione.

## Verifica

- Stessa richiesta ripetuta in sequenza: un solo trasferimento, corpo identico, `Idempotent-Replayed: true` (RC-04).
- 20 richieste identiche in parallelo: un solo trasferimento e 19 replay identici byte per byte (RC-05).
- Conto aperto, movimentato, apertura ripetuta: corpo originale. Nome dell'ordinante modificato, bonifico ripetuto: nomi originali.
- Stessa chiave con contenuto diverso: `422`. Prima richiesta fallita, seconda con la stessa chiave dopo un deposito: riesce.
- Orologio avanti di 25 ore senza pulizia: replay. Dopo la pulizia: nuova esecuzione.
- Verifica con il lock della chiave tenuto dal test: `IN_PROGRESS` (RC-25). Risposta scartata dopo il commit: `COMPLETED`, poi replay.
- Client: macchina a stati delle operazioni da verificare, incluse le soglie di 60 secondi e 23 ore; il `localStorage` contiene solo i campi ammessi.
- Scenario k6 con retry (M10).

## Note di implementazione

**M5 (nomi degli intestatari, DI-33; la decisione non cambia).** I nomi delle parti vengono ora da `identity` attraverso `platform.directory.AccountHolders`, letti dentro la transazione dell'operazione e salvati nel corpo della risposta. Il replay invia il corpo salvato e non interroga di nuovo la directory. Verificato da `HolderNamesIT.aReplayAfterANameChangeIsTheSavedResponseAndAGetShowsTheNewName`: bonifico, cambio del nome di ordinante e beneficiario, stesso bonifico con la stessa chiave → stato, corpo (byte per byte), `Location` e `Content-Type` identici all'originale, `Idempotent-Replayed: true`, denaro mosso una volta; una `GET` successiva mostra i nomi nuovi.

## Revisioni

- **Fase 0** — La risposta non si rigenera più dalla risorsa ma si salva nella stessa transazione (DI-08); fissata la posizione nel servizio applicativo, con lock consultivo della chiave (DI-09); definita la finestra di conservazione (DI-10); aggiunti la verifica degli esiti incerti e gli obblighi del client (DI-11). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
