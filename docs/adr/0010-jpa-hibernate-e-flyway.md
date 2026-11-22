# ADR-0010 — JPA e Hibernate per il dominio, SQL nativo per le analisi, Flyway

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

Il progetto ha due tipi di accesso ai dati:

- **transazionale:** caricare poche entità, applicare regole, salvarle, spesso sotto lock;
- **analitico:** aggregazioni su molte righe, con raggruppamenti e funzioni finestra.

Lo schema deve evolvere in modo controllato e revisionabile. JPA e Hibernate sono la tecnologia di persistenza più diffusa nei progetti Java aziendali, ed è tra le competenze che il progetto vuole costruire.

## Decisione

- **Spring Data JPA e Hibernate** per il modello transazionale.
- **SQL nativo** (`JdbcClient` o query native) per analisi, riconciliazione, inserimenti massivi e istruzioni specifiche di PostgreSQL (`ON CONFLICT`, `SKIP LOCKED`, lock consultivi).
- **Le entità di dominio sono entità JPA.** Non esiste un modello di persistenza separato con mapper.
- **Flyway** con script SQL scritti a mano. La generazione automatica dello schema da parte di Hibernate è disattivata in tutti i profili; all'avvio Hibernate verifica soltanto che lo schema corrisponda alle entità.

Regole d'uso:

- associazioni sempre `LAZY`, caricamento esplicito di ciò che serve;
- letture per l'API tramite proiezioni (record), non entità;
- `spring.jpa.open-in-view=false`;
- le entità da modificare sotto lock si caricano con la query che acquisisce il lock, e **le letture che precedono il lock usano proiezioni**, mai le entità che verranno bloccate ([ADR-0005](0005-lock-pessimistico-ordinato.md));
- le colonne che non devono cambiare dopo l'inserimento sono `updatable = false` nelle entità e protette dai **privilegi per colonna** nel database. Senza `updatable = false` Hibernate includerebbe nell'`UPDATE` anche le colonne non modificate, e il database rifiuterebbe l'istruzione;
- i test contano le query dei casi d'uso principali.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| jOOQ | SQL tipizzato eccellente, ideale per un ledger. Ma JPA è la competenza che il progetto vuole costruire. |
| Spring Data JDBC | Più semplice di JPA: niente persistence context, niente caricamento pigro, aggregati salvati per intero. Alternativa seria; scartata per la stessa ragione di jOOQ. |
| Solo JDBC | Massimo controllo, ma si rinuncia a capire persistence context e dirty checking. |
| MyBatis | Mapping SQL esplicito; meno diffuso nei progetti Spring recenti. |
| Modello di dominio separato dalla persistenza (esagonale) | Raddoppia le classi per proteggersi da un cambio di tecnologia non previsto. |
| Liquibase | Equivalente nella sostanza; i changelog in XML o YAML aggiungono un'astrazione sopra l'SQL che qui non serve. |
| Generazione automatica dello schema (`ddl-auto`) | Schema non revisionabile, migrazioni non riproducibili, vincoli spesso incompleti. |
| `@DynamicUpdate` al posto di `updatable = false` | Aggiorna solo le colonne cambiate, ma lascia aperta la possibilità di cambiare per errore una colonna immutabile; `updatable = false` dichiara l'intenzione. |

## Conseguenze

**Positive**

- Le regole di dominio vivono nelle entità; il dirty checking riduce il codice di salvataggio.
- SQL esplicito dove l'ORM non aiuta.
- Lo schema è codice revisionato: vincoli, indici, trigger e privilegi stanno negli script.

**Negative**

- Il dominio porta annotazioni JPA e subisce alcune regole di Hibernate: costruttore senza argomenti, attenzione a `equals` e `hashCode`, campi non `final`.
- Hibernate può emettere query inattese (N+1, caricamenti pigri, flush anticipati) se non osservato; la sua mappa di identità può restituire stato vecchio se un'entità viene caricata prima del lock.
- Due stili di accesso ai dati convivono, con criteri d'uso da rispettare.

**Confronto con ciò che già conosci.** Il persistence context corrisponde al `DbContext` di EF Core; il dirty checking al change tracker; il `flush` a `SaveChanges`. La differenza principale: in Spring il persistence context è legato alla transazione corrente e al thread, non a un oggetto che si passa in giro.

## Verifica

- Avvio con validazione dello schema: fallisce se entità e migrazioni divergono.
- Database creato da zero dalle sole migrazioni in CI.
- Test sui privilegi per colonna: modificare valuta, intestatario o numero di un conto fallisce.
- Test con conteggio delle query sui casi d'uso principali.

## Revisioni

- **Fase 0** — Aggiunte le regole su proiezioni prima del lock (DI-04) e su `updatable = false` con privilegi per colonna (DI-02). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
