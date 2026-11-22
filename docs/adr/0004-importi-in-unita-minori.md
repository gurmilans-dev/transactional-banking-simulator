# ADR-0004 — Importi come interi in unità minori

- **Stato:** Accettata
- **Data:** novembre 2026

## Contesto

Gli importi devono essere esatti in ogni punto: database, codice Java, JSON, frontend. Gli errori tipici sono tre:

- la virgola mobile, che non rappresenta esattamente valori come `0,10`;
- gli arrotondamenti impliciti;
- in Java, la scala di `BigDecimal`: `1.0` e `1.00` sono diversi per `equals`.

## Decisione

| Livello | Rappresentazione |
|---|---|
| Database | `bigint` in unità minori della valuta (centesimi per l'euro), sempre con la colonna `currency`. |
| Dominio | Value object `Money(long amountMinor, Currency currency)`, unico tipo per il denaro. Somme con controllo di overflow (`Math.addExact`), solo tra la stessa valuta. |
| API | Oggetto `{ "amount": "125.50", "currency": "EUR" }`, con l'importo come stringa decimale. |
| Frontend | Stringhe per visualizzazione e trasporto; `BigInt` in unità minori per eventuali calcoli. Mai `number`. |

La conversione da stringa a unità minori usa `BigDecimal` con modalità `UNNECESSARY`: un importo con più decimali di quelli della valuta viene rifiutato, non arrotondato. Il numero di decimali di una valuta viene da `java.util.Currency.getDefaultFractionDigits()`.

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| `NUMERIC(19,4)` nel database e `BigDecimal` ovunque | Esatto, ed è la scelta di molti sistemi bancari. Lascia però aperti scala ed equals di `BigDecimal` e gli arrotondamenti impliciti, che vanno disciplinati in ogni punto del codice. Resta la soluzione naturale se servissero frazioni di centesimo (tassi, cambi). |
| `double` o `float` | Inesatti. |
| Numeri JSON | Il `number` di JavaScript è un double IEEE 754. |
| JSR 354 (`javax.money`, implementazione Moneta) | API completa per valute e arrotondamenti, ma più ampia del necessario; un value object piccolo e scritto a mano rende visibile ogni regola. |

## Conseguenze

**Positive**

- Somme e confronti su interi: semplici, veloci, senza ambiguità di scala.
- Un'intera classe di errori diventa impossibile: arrotondamenti nascosti, scale diverse, decimali in eccesso.
- La valuta accompagna sempre l'importo: aggiungere una valuta non cambia lo schema.

**Negative**

- Conversione ai confini (API, visualizzazione), concentrata in `Money`.
- Le frazioni di unità minore non sono rappresentabili. Interessi, commissioni percentuali e cambi richiederanno una decisione nuova sulle regole di arrotondamento e di allocazione dei resti.
- Nelle query SQL di analisi gli importi vanno convertiti in `numeric` per percentuali e medie.

## Verifica

- Test di unità su `Money`: scala rifiutata, overflow, valute diverse, conversione andata e ritorno.
- Test dell'API: `"10.005"` in euro produce un errore di validazione.
- Test di architettura: nessun campo `double`, `float`, `Double` o `Float` nei moduli `ledger` e `analytics` né nei DTO.
- Test frontend: formattazione di importi molto grandi senza perdita di precisione.
