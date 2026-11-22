# ADR-0011 — Contratto REST: OpenAPI generato, Problem Details, cursori

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Frontend e backend evolvono insieme e non devono divergere in silenzio. Gli errori devono essere interpretabili dal codice del client. Gli elenchi (soprattutto l'estratto) possono diventare molto lunghi e devono restare stabili mentre arrivano nuovi dati.

## Decisione

- **REST su HTTP con JSON**, con le convenzioni della [specifica API](../API_SPECIFICATION.md).
- **Contratto ricavato dal codice:** springdoc genera il documento OpenAPI da controller e DTO; il documento è salvato nel repository e da esso si generano i tipi TypeScript del frontend. Da M5 la CI fallisce se documento o tipi differiscono da quelli salvati; fino ad allora il controllo si esegue in locale.
- **Schemi dichiarati esplicitamente** dove il controller invia un corpo già serializzato (le risposte salvate dell'idempotenza, [ADR-0006](0006-idempotenza.md)), perché springdoc non può ricavarli dal tipo restituito.
- **Errori in formato Problem Details (RFC 9457)** con un campo `code` stabile, su cui il client basa la logica, e `requestId`.
- **Paginazione a cursore opaco** per tutti gli elenchi, senza conteggio totale. La garanzia sul costo di una pagina indipendente dalla profondità vale **per l'estratto senza filtri**; con filtri è un obiettivo da misurare ([DI-30](../DESIGN_ISSUES.md#di-30--prestazioni-dellestratto-filtrato)).
- **Ogni `Location` restituita è leggibile da chi ha creato la risorsa.**
- **Versione maggiore nel percorso** (`/api/v1`), con regole esplicite su che cosa è compatibile.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| GraphQL | Flessibile per letture composite. Complica autorizzazione per campo, cache HTTP, limiti di costo delle query e idempotenza dei comandi, senza un requisito che lo chieda. |
| gRPC (con gRPC-Web) | Contratto forte e prestazioni, ma richiede un proxy per il browser ed è meno ispezionabile. |
| Contratto scritto prima del codice, con generazione del server | Rigore maggiore, ma più strumenti e codice generato da adattare. Con un solo sviluppatore il contratto ricavato dal codice e verificato dà la stessa garanzia contro le divergenze. |
| Paginazione a offset | Costo che cresce con la profondità; righe duplicate o saltate quando arrivano nuovi dati. |
| Versione nell'header o nel tipo di contenuto | Più "pura", meno visibile, più difficile da provare con strumenti semplici. Spring Framework 7 supporta più strategie: la scelta del percorso resta compatibile con quel supporto. |
| Formato di errore proprietario | Problem Details è uno standard, supportato nativamente da Spring (`ProblemDetail`). |

## Conseguenze

**Positive**

- Un cambio del contratto è sempre visibile nella revisione del codice.
- Il frontend usa tipi corretti per costruzione.
- Errori gestibili per codice, con messaggi tradotti dal client.
- Paginazione stabile anche quando arrivano nuovi dati.

**Negative**

- Il contratto dipende dalla qualità delle annotazioni nel codice; tipi allineati non dimostrano che il requisito sia soddisfatto, e servono comunque test di contratto sulle operazioni privilegiate.
- Nessun numero totale di elementi, né salto diretto a una pagina.
- L'ordinamento degli elenchi è fisso nella v1.
- L'estratto filtrato può richiedere indici aggiuntivi, da decidere con le misure.

## Verifica

- Controllo di allineamento di documento OpenAPI e tipi (in locale fino a M5, poi in CI).
- Test dell'API sul formato degli errori e sui codici HTTP.
- Test di stabilità dei cursori con inserimenti tra una pagina e l'altra (RC-20).
- Per ogni `201` e `202`, la `Location` risponde `200` all'attore che ha creato la risorsa.
- Piani di esecuzione a profondità diverse sul dataset di volume, anche con filtri rari e distribuzioni sbilanciate (NFR-P1).

## Note di implementazione

**M0, incremento 8.** springdoc-openapi 3.2.0 (24 ottobre 2026) ha come POM genitore `spring-boot-starter-parent` 4.1.2: è compatibile con la versione in uso e il ripiego di un documento OpenAPI scritto a mano non serve. La dipendenza si aggiunge in M3, con i primi endpoint.

## Revisioni

- **Fase 0** — Limitata la garanzia sul costo all'estratto senza filtri (DI-30); aggiunte la regola sulle `Location` (DI-25) e la dichiarazione esplicita degli schemi per i corpi già serializzati (DI-08); controllo del contratto in CI da M5 (DI-17). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
