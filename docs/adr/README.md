# Architecture Decision Records

Ogni ADR registra una decisione architetturale: il problema, la scelta, le alternative scartate e le conseguenze, comprese quelle negative. Serve a chi legge il codice tra sei mesi per capire *perché* è fatto così, e a chi vuole cambiare una decisione per sapere che cosa rimette in discussione.

## Indice

| ADR | Decisione | Stato | Ultima revisione |
|---|---|---|---|
| [0001](0001-modular-monolith.md) | Modular monolith con confini verificati | Accettata | M5 |
| [0002](0002-postgresql-unico-data-store.md) | PostgreSQL come unico archivio dati | Accettata | — |
| [0003](0003-ledger-partita-doppia.md) | Ledger a partita doppia, in sola aggiunta, con saldo materializzato | Accettata | Fase 0 |
| [0004](0004-importi-in-unita-minori.md) | Importi come interi in unità minori | Accettata | — |
| [0005](0005-lock-pessimistico-ordinato.md) | Lock pessimistico ordinato sui conti | Accettata | Fase 0 |
| [0006](0006-idempotenza.md) | Idempotenza con risposta salvata nella stessa transazione | Accettata | Fase 0 |
| [0007](0007-transactional-outbox.md) | Elaborazione asincrona con transactional outbox su PostgreSQL | Accettata | Fase 0 |
| [0008](0008-autenticazione-jwt-refresh-rotation.md) | JWT di breve durata e refresh token a rotazione | Accettata | Fase 0 |
| [0009](0009-spring-mvc-virtual-threads.md) | Spring MVC con virtual threads | Accettata | Fase 0 |
| [0010](0010-jpa-hibernate-e-flyway.md) | JPA e Hibernate per il dominio, SQL nativo per le analisi, Flyway | Accettata | Fase 0 |
| [0011](0011-contratto-api.md) | Contratto REST: OpenAPI generato, Problem Details, cursori | Accettata | Fase 0 |
| [0012](0012-audit-sincrono-e-immutabilita.md) | Audit sincrono e immutabilità garantita dal database | Accettata | Fase 0 |
| [0013](0013-test-con-postgresql-reale.md) | Test di integrazione su PostgreSQL reale | Accettata | Fase 0 |
| [0014](0014-stessa-origine-e-docker-compose.md) | Stessa origine tramite reverse proxy; deployment con Docker Compose | Accettata | Fase 0 |

Le revisioni segnate "Fase 0" nascono dalla revisione indipendente di quella fase; ogni ADR le elenca nella sezione "Revisioni", con il rimando alle voci del [registro delle questioni](../DESIGN_ISSUES.md).

## Stati

- **Proposta:** in discussione.
- **Accettata:** in vigore.
- **Sostituita da ADR-NNNN:** non più in vigore; la nuova decisione spiega perché.
- **Ritirata:** abbandonata senza sostituzione.

## Regole

1. **Fino al primo commit di implementazione** (Fase 0) un ADR accettato si può correggere direttamente, con una nota datata nella sezione "Revisioni".
2. **Dal primo commit di implementazione** un ADR accettato non si riscrive. Se la decisione cambia in modo sostanziale, si crea un nuovo ADR che sostituisce il precedente, e il precedente cambia solo stato.
3. Si possono sempre aggiungere a un ADR accettato le **verifiche** emerse durante l'implementazione (ad esempio l'SQL effettivamente generato), datate, nella sezione "Note di implementazione". Non cambiano la decisione.
4. Un ADR nuovo si scrive quando una decisione è costosa da cambiare, oppure quando qualcuno potrebbe ragionevolmente chiedere "perché non avete fatto X?".

## Modello

```markdown
# ADR-NNNN — Titolo

- **Stato:** Proposta | Accettata | Sostituita da ADR-NNNN | Ritirata
- **Data:** AAAA-MM-GG

## Contesto
Il problema e i vincoli che lo rendono difficile.

## Decisione
Che cosa si fa, in modo abbastanza preciso da poterlo verificare.

## Alternative considerate
Ogni alternativa seria, con il motivo per cui non è stata scelta.

## Conseguenze
Positive e negative. Le negative non sono facoltative.

## Verifica
Come si dimostra che la decisione funziona e che il codice la rispetta.

## Note di implementazione
Fatti osservati durante lo sviluppo, datati.

## Revisioni
Solo per le correzioni della Fase 0: data, che cosa è cambiato e perché.
```
