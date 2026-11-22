# ADR-0003 — Ledger a partita doppia, in sola aggiunta, con saldo materializzato

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Il requisito più importante del prodotto è che il denaro simulato non si crei e non si distrugga, e che lo si possa dimostrare. Servono anche:

- uno storico dei movimenti affidabile e non modificabile;
- un saldo leggibile rapidamente, anche con storici lunghi;
- un modo per correggere gli errori senza cancellare la traccia.

Senza un modello esplicito, un deposito diventerebbe `UPDATE saldo = saldo + 1000`: nessuna invariante permetterebbe di accorgersi di un errore.

C'è poi una seconda domanda: **chi garantisce le invarianti**. Se le garantisce solo il codice applicativo, un difetto in un percorso di scrittura (storno, seed, simulatore) può confermare dati sbagliati che rispettano tutti i vincoli dichiarati, e la riconciliazione se ne accorge solo ore dopo.

## Decisione

1. **Partita doppia.** Ogni trasferimento genera esattamente due registrazioni di uguale importo: un addebito sull'ordinante e un accredito sul beneficiario.
2. **Conti di sistema.** Il denaro entra ed esce solo da conti di sistema (`WORLD`, controparti), che possono andare in negativo. Ne segue che, per ogni valuta, la somma di tutti i saldi è zero. `WORLD` non può essere beneficiario di un bonifico disposto da un cliente.
3. **Sola aggiunta.** Trasferimenti e registrazioni non si modificano né si cancellano. Un errore si corregge con uno storno: un nuovo trasferimento uguale e contrario.
4. **Saldo materializzato.** Il saldo corrente sta sulla riga del conto ed è aggiornato nella stessa transazione delle registrazioni. Ogni registrazione porta il progressivo nel conto e il saldo risultante.
5. **Il database garantisce la struttura**, indipendentemente dal codice:
   - chiavi esterne composte da `transfer` e `ledger_entry` verso `account (id, currency)`, quindi la valuta di trasferimento, registrazioni e conti coincide sempre;
   - un *constraint trigger* `transfer_balanced`, `DEFERRABLE INITIALLY DEFERRED`, che al commit verifica che ogni trasferimento abbia esattamente un addebito sull'ordinante e un accredito sul beneficiario, con importo e valuta del trasferimento;
   - unicità `(transfer_id, direction)` e `(account_id, account_seq)`;
   - privilegi: sola aggiunta su `transfer` e `ledger_entry`; su `account`, modificabili solo saldo, progressivo, stato e chiusura.
6. **Il servizio applicativo resta responsabile** del saldo materializzato, dei progressivi senza buchi e della catena dei saldi: sono invarianti che dipendono dalla storia del conto e non si esprimono con un vincolo senza trigger costosi su ogni registrazione.
7. **La riconciliazione rileva** gli scostamenti su saldo materializzato, catena dei saldi e somma globale, e ricontrolla la struttura come seconda difesa. Se fallisce: esito `FAILED` con elenco degli scostamenti, metrica e audit; nessuna correzione automatica; l'operatore blocca i conti coinvolti; un saldo materializzato si ricalcola dalle registrazioni con una procedura documentata; un errore nelle registrazioni si corregge con nuovi movimenti.

Il trasferimento non ha uno stato "in attesa": se esiste, è avvenuto. La tabella completa di chi garantisce ogni invariante è nel [modello di dominio](../DOMAIN_MODEL.md#7-invarianti-del-dominio).

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Colonna saldo più tabella dei movimenti a partita singola | Nessuna invariante globale: un movimento perso o duplicato non si vede. |
| Saldo calcolato con `SUM` a ogni lettura | Corretto per costruzione, ma il costo cresce con lo storico, e il controllo dei fondi andrebbe fatto su un aggregato che cambia sotto i piedi. |
| Saldi periodici (snapshot) più somma delle registrazioni successive | Riduce il costo della somma, ma aggiunge un meccanismo di consolidamento. Possibile evoluzione se servisse eliminare il saldo materializzato. |
| Event sourcing con CQRS completo | Il ledger è già un registro di eventi in sola aggiunta; ricostruire ogni stato dagli eventi aggiungerebbe infrastruttura senza un requisito che lo chieda. |
| Trasferimenti con stato (`PENDING`, `COMPLETED`, `FAILED`) | Mescola intenzioni e fatti nella stessa tabella. Le operazioni future o da approvare saranno entità separate che, quando si realizzano, producono un trasferimento. |
| Struttura garantita solo dal codice e dalla riconciliazione | Nessun costo, ma un difetto si scopre tardi e dopo che notifiche e analytics lo hanno propagato. Contraddice la regola "un'invariante esprimibile nel database si esprime nel database". |
| Chiavi esterne composte anche su importo (`transfer (id, amount_minor, currency)`) | Coprono importo e valuta, ma non "esattamente due registrazioni" né "conto giusto per direzione", e richiedono un indice univoco in più su una tabella ad alto volume. Il trigger copre tutto con un solo controllo. |
| Trigger su ogni registrazione che verifica anche la catena dei saldi | Sposterebbe nel database anche INV-03 e INV-05, ma con un costo su ogni scrittura e una logica di dominio importante nascosta in PL/pgSQL. |

## Conseguenze

**Positive**

- Le invarianti strutturali valgono anche se il codice è difettoso: una scrittura sbilanciata non arriva mai al commit.
- Lettura del saldo a costo costante; estratto con saldo progressivo senza calcoli.
- Storico immutabile, correzioni tracciabili.
- Poiché il controllo è differito al commit, l'ordine degli `INSERT` dentro la transazione non conta.

**Negative**

- Due rappresentazioni dello stesso fatto (saldo e registrazioni) possono divergere per un difetto del servizio. Lo si accetta in cambio della riconciliazione, che lo rileva.
- Ogni trasferimento scrive molte righe: trasferimento, due registrazioni, due conti, audit, evento, consegne, idempotenza. Il trigger aggiunge una query al commit; il costo si misura in M10.
- Una parte delle regole sta in PL/pgSQL, meno visibile a chi legge solo Java. Contromisura: documentazione nel modello di dominio e test dedicati.
- Una violazione del trigger si manifesta come errore al commit, quindi lontano dal punto del codice che l'ha causata. È accettabile, perché indica sempre un difetto del servizio e mai un errore dell'utente.
- Le registrazioni di un conto sono serializzate: un conto molto usato (ad esempio una controparte che riceve molti pagamenti, o `WORLD` durante molti depositi) è un collo di bottiglia. Le contromisure possibili, come più sotto-conti per una controparte, si valutano solo dopo le misure di M10.

## Verifica

- Con l'utente applicativo e commit reale: trasferimento senza accredito, accredito con importo diverso, addebito su un conto diverso dall'ordinante, valuta diversa da quella di un conto. Tutti respinti.
- Riconciliazione eseguita alla fine di ogni test di concorrenza e come lavoro pianificato.
- Test che introduce di proposito uno scostamento sui saldi e verifica che la riconciliazione lo trovi.
- Test sui privilegi di tabella e di colonna.

## Note di implementazione

**M1.**

- **Ordine degli `INSERT`.** `LedgerEntry` ha un'associazione `@ManyToOne` verso `Transfer`, così Hibernate inserisce sempre prima il trasferimento: la chiave esterna non differita da `ledger_entry` a `transfer` non viene mai violata. Osservato nel log SQL: `insert into ledger.transfer`, poi due `insert into ledger.ledger_entry`, poi i due `update ledger.account`.
- **Trigger.** `transfer_balanced` è un *constraint trigger* `DEFERRABLE INITIALLY DEFERRED` (migrazione `V2__ledger.sql`). Una coppia sbagliata fa fallire il `COMMIT` con SQLState `23514` (`check_violation`) e il messaggio `transfer … is not balanced (entries: …, debit ok: …, credit ok: …)`. Verificato da `LedgerConstraintsIT` con l'utente applicativo: senza accredito, con un accredito di importo diverso, con l'addebito su un altro conto, ogni `INSERT` riesce e il `COMMIT` fallisce.
- **Traduzione.** Una violazione del trigger indica un difetto del motore: arriva al gestore globale come eccezione non applicativa e diventa `500 INTERNAL_ERROR`, registrata nel log con l'identificativo di richiesta.
- **Seconda difesa.** Senza il lock sui conti (prova di mutazione), le registrazioni concorrenti collidono sull'unicità `(account_id, account_seq)`: il database impedisce il commit di una catena corrotta.

## Revisioni

- **Fase 0** — Aggiunte le garanzie del database (chiavi esterne composte, trigger differito, privilegi per colonna), la ripartizione delle responsabilità tra database, servizio e riconciliazione, e la risposta operativa a una riconciliazione fallita (DI-01, DI-02, DI-03). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
