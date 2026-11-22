# ADR-0007 — Elaborazione asincrona con transactional outbox su PostgreSQL

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Dopo un trasferimento vanno create le notifiche e aggiornata la proiezione analytics. Ci sono tre modi di farlo, e i primi due sono sbagliati:

- **Nella stessa transazione:** allunga il tempo in cui i conti restano bloccati e fa fallire il bonifico se fallisce una funzione secondaria.
- **Dopo il commit, in memoria:** se il processo si ferma tra il commit e l'esecuzione, il lavoro è perso.
- **In modo affidabile e disaccoppiato:** l'evento va registrato in modo atomico con il fatto che lo genera, e consegnato più tardi.

Con più istanze dell'applicazione, ogni evento deve essere elaborato una sola volta negli effetti.

## Decisione

1. Nella transazione di business si inserisce una riga in `outbox_event` e una riga in `outbox_delivery` per ogni consumatore registrato per quel tipo di evento.
2. Un worker interno all'applicazione elabora le consegne **una per transazione**: la acquisisce con `FOR UPDATE SKIP LOCKED`, esegue il consumatore e la marca come completata, tutto nella stessa transazione. Il lock resta valido per tutto il lavoro. Un "gruppo" di consegne è un ciclo di queste transazioni.
3. In caso di errore la transazione viene annullata. Il fallimento si registra poi in una nuova transazione con un aggiornamento **condizionale** su stato e numero di tentativi attesi, così non può riportare in attesa una consegna che un altro worker ha già completato. La consegna è ripianificata con attesa crescente; dopo 10 tentativi passa allo stato `DEAD` ed è visibile nella sezione operativa, da cui un amministratore può ritentarla.
4. I consumatori sono idempotenti: vincoli di unicità sull'identificativo dell'evento o della registrazione.
5. Ogni evento porta una versione dello schema del payload; il contratto è definito in [DI-22](../DESIGN_ISSUES.md#di-22--contratto-degli-eventi-interni).
6. Non c'è garanzia di ordine tra eventi; i consumatori non ne dipendono.
7. Il worker usa al più 2 connessioni del pool.

Intervallo di polling iniziale: 1 secondo. Il protocollo completo, con i parametri da fissare, si chiude prima di M6 in [DI-21](../DESIGN_ISSUES.md#di-21--protocollo-del-worker-delloutbox).

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Kafka o RabbitMQ | Un componente in più da avviare e operare. Soprattutto, non elimina l'outbox: per pubblicare in modo affidabile su un broker l'evento va comunque scritto nella transazione di business. Il broker è quindi un'aggiunta successiva, alimentata dall'outbox come un consumatore in più. |
| `@Async` o `@TransactionalEventListener` | In memoria: l'evento si perde se il processo si ferma dopo il commit. |
| Registro eventi di Spring Modulith | Fa una cosa simile con meno codice, ma nasconde il meccanismo che il progetto vuole rendere esplicito; la riconsegna con più istanze resta da progettare. |
| Una sola riga per evento, senza consegne per consumatore | Un consumatore lento o in errore bloccherebbe gli altri sullo stesso evento. |
| Prelievo in blocco in una transazione ed elaborazione in transazioni separate | I lock si liberano al commit del prelievo, prima del lavoro: un secondo worker può prendere le stesse righe. |
| Savepoint per registrare il fallimento nella stessa transazione | Il persistence context di Hibernate non torna allo stato del savepoint: un consumatore JPA lascerebbe in memoria entità già persistite. |
| `LISTEN`/`NOTIFY` di PostgreSQL | Riduce la latenza ma non garantisce la consegna. Possibile ottimizzazione da affiancare al polling. |
| Change data capture (Debezium) | Infrastruttura pesante per un solo database e un solo processo. |

## Conseguenze

**Positive**

- Un evento esiste se e solo se il fatto che lo genera è stato confermato.
- Consegna *at-least-once*; poiché il consumatore scrive sullo stesso database e la marcatura avviene nella stessa transazione, gli effetti sono applicati una volta sola.
- Consumatori indipendenti tra loro; consegne fallite visibili e ritentabili.
- Funziona con più istanze senza coordinamento esplicito.

**Negative**

- Latenza pari all'intervallo di polling.
- Capacità limitata da quella del database, che si fa carico anche della coda.
- Tabelle da ripulire periodicamente.
- Il codice del worker (tentativi, attese, stati, aggiornamenti condizionali) è a carico del progetto. È un costo implementativo reale, accettato per ragioni didattiche.

## Verifica

- Rollback della transazione di business: nessun evento (INV-17).
- Arresto reale del processo a metà consegna: al riavvio la consegna viene ripresa e l'effetto applicato una volta (NFR-R1, RC-16).
- Consumatore che fallisce sempre: `DEAD` dopo 10 tentativi (NFR-R2).
- Due worker sulla stessa coda: ogni consegna elaborata una volta (RC-15).
- Worker A fermo dopo il rollback, B completa, A riprende: la consegna resta `DONE` (RC-27).
- Metriche: consegne in attesa, età della più vecchia, consegne `DEAD`.

## Note di implementazione

**M6, nucleo (migrazione `V6`). Non è tutta M6: mancano le notifiche, il monitor delle consegne e la prova con arresto reale del processo.**

- **API** (`platform.outbox`, interfaccia con nome): `OutboxPublisher.publish(…)` con propagazione `MANDATORY`; `OutboxHandler` (nome stabile, tipo di evento, `handle`); `OutboxEvent.payload(Class)`, che ignora i campi sconosciuti con un mapper proprio, perché quello dell'applicazione li rifiuta nelle richieste; `OutboxWorker.drain()` e `pauseHandlerForThisTransaction(nome)`.
- **Registro dei consumatori:** Spring inietta tutti i bean `OutboxHandler` come lista (`OutboxHandlers`); due consumatori con lo stesso nome fanno fallire l'avvio.
- **Worker** (`OutboxWorkerService`), esattamente come DI-21: una transazione per consegna (`FOR UPDATE SKIP LOCKED`, consumatore, `DONE`, commit); il fallimento si registra dopo il rollback, in una nuova transazione, con `WHERE id = ? AND status = 'PENDING' AND attempts = :visti`. Una consegna alla volta: mai più di una connessione.
- **Parametri fissati:** intervallo di polling 1 s (`@Scheduled(fixedDelay)`, su virtual thread); al più 500 consegne tentate per esecuzione, fallite comprese; attesa dopo un fallimento 2, 4, 8… secondi fino a 5 minuti; `DEAD` al 10° fallimento; in ogni transazione del worker `lock_timeout` 5 s e `statement_timeout` 30 s.
- **Pausa di un consumatore** (per DI-27), senza tabelle di stato: ogni consegna prende in modo condiviso un lock consultivo con il nome del consumatore (`pg_try_advisory_xact_lock_shared`); chi ricostruisce lo prende in modo esclusivo per la durata della propria transazione. Così attende la consegna in corso, e il worker salta quel consumatore senza contare tentativi.
- **Indice:** parziale su `(handler, next_attempt_at, id)` per le sole `PENDING`, perché il worker legge per consumatore.
- **Immutabilità:** l'applicazione non può aggiornare né cancellare un evento, e di una consegna può cambiare solo le colonne di avanzamento.
- **Evento `TransferPosted` v1:** pubblicato da `PostingService.write` nella transazione della registrazione; contratto nel [modello di dominio §15](../DOMAIN_MODEL.md#15-eventi).
- **Verifica** (`OutboxIT`, 11 test; `LedgerEventsIT`, 4 test): INV-17; pubblicazione fuori transazione rifiutata; RC-15 con due worker su 40 eventi e con il lock della riga tenuto dal test; RC-27; NFR-R2 con orologio di test; campo sconosciuto nel payload; pausa del consumatore; privilegi.
- **Prove di mutazione.** Senza la condizione nell'aggiornamento del fallimento: RC-27 rosso. Senza `FOR UPDATE SKIP LOCKED`: il test con il lock tenuto non termina (il worker resta in attesa della riga), fermato a mano. La stessa prova ha mostrato che la transazione che registra il fallimento non aveva limiti di attesa: ora li ha, e se non riesce a registrare lascia la consegna `PENDING` com'era.
- **Scostamenti dichiarati.** RC-27 è provato chiamando direttamente la registrazione del fallimento dopo il completamento altrui, non con un latch tra rollback e registrazione: nel codice di produzione non c'è un punto di aggancio. RC-16 (arresto reale del processo a metà consegna) **non** è provato da un test: per questo DI-21 resta aperta.
- **Non ancora:** pulizia delle consegne completate, monitor e nuovo tentativo manuale delle `DEAD` (M7), metriche (M9).

## Revisioni

- **Fase 0** — Precisato che acquisizione, elaborazione e completamento avvengono nella stessa transazione; aggiunto l'aggiornamento condizionale dopo un fallimento; limitate le connessioni del worker (DI-21, DI-23). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
