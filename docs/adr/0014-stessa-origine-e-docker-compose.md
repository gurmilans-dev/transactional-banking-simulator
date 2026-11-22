# ADR-0014 — Stessa origine tramite reverse proxy; deployment con Docker Compose

- **Stato:** Accettata
- **Data:** novembre 2026
- **Revisione:** dopo la revisione indipendente della Fase 0 (vedi "Revisioni")

## Contesto

La SPA deve chiamare l'API e ricevere il cookie del refresh token. Se SPA e API stanno su origini diverse servono CORS e cookie cross-site, con regole del browser più restrittive e più occasioni di errore.

Il sistema deve avviarsi in locale con un comando, poter girare con due istanze dell'applicazione e restare operabile su una sola macchina.

## Decisione

- **Stessa origine.** In sviluppo e nella demo del nucleo (M4) il server di Vite inoltra `/api` al backend. Da M5, in esecuzione containerizzata, lo fa nginx, che serve anche i file statici della SPA. CORS resta disattivato.
- **nginx come unico punto d'ingresso** da M5: proxy verso una o più istanze, limiti di frequenza, header di sicurezza.
- **Timeout del proxy dentro la gerarchia dei tempi:** nginx attende il backend più a lungo del tempo massimo lato server e meno del timeout del client, e non inoltra una richiesta il cui corpo non è arrivato per intero (sezione 10.3 dell'[architettura](../SOFTWARE_ARCHITECTURE.md#103-tempi-massimi)). Questa proprietà rende valida la finestra di assestamento della verifica degli esiti ([ADR-0006](0006-idempotenza.md)).
- **Docker Compose** per l'intero sistema: PostgreSQL, applicazione, nginx, e da M9 Prometheus e Grafana, con profili per sviluppo e ambiente completo.
- **Nessun TLS in locale.** In un ambiente reale terminerebbe su nginx. I browser principali trattano `localhost` come contesto sicuro, quindi il cookie `Secure` funziona anche in HTTP locale; va verificato in M2 sul browser usato.
- **Nessun ambiente cloud nella v1.**

## Alternative considerate

| Alternativa | Motivo dello scarto |
|---|---|
| Origini diverse con CORS | Configurazione CORS, cookie cross-site, richieste preliminari: più superficie da configurare e da sbagliare, nessun vantaggio qui. |
| SPA servita da Spring Boot come risorse statiche | Un container in meno. Lega la build del frontend all'artefatto del backend; nginx servirebbe comunque per limiti di frequenza e bilanciamento tra due istanze. |
| nginx già nella demo del nucleo | Più vicino all'ambiente completo, ma aggiunge immagini, configurazione e problemi di cookie proprio nella fase con meno margine. |
| Kubernetes (anche locale) | Orchestrare un'applicazione e un database su una macchina sola non risolve problemi esistenti, e il tempo andrebbe in manifest e strumenti. |
| Piattaforma cloud gestita | Costi, account e configurazione fuori dall'obiettivo del progetto. Il passaggio è facilitato dalle immagini già pronte. |

## Conseguenze

**Positive**

- Nessuna configurazione CORS; cookie `SameSite=Strict` senza eccezioni.
- Una demo del nucleo con il minimo di infrastruttura; da M5 un comando per avviare tutto.
- Limiti di frequenza e header di sicurezza fuori dal codice applicativo.

**Negative**

- Un componente in più (nginx) e un percorso diverso tra sviluppo (proxy di Vite) e ambiente completo (nginx), da tenere allineati.
- Nella demo del nucleo i limiti di frequenza non sono attivi.
- Nessuna dimostrazione di deployment su cloud.
- I limiti di frequenza su nginx sono per indirizzo IP e per istanza di nginx: con più proxy andrebbero condivisi.

## Verifica

- Il copione della demo del nucleo funziona da un clone pulito seguendo il README.
- Da M5: avvio dell'ambiente completo con Docker Compose; test nel browser attraverso nginx; verifica di header di sicurezza, limiti di frequenza e timeout con una procedura scritta.
- Test con due istanze dietro nginx (M11, livello 2).

## Revisioni

- **Fase 0** — La demo del nucleo usa il proxy di Vite e nginx arriva in M5 (DI-17); i timeout del proxy entrano nella gerarchia dei tempi (DI-05). Vedi il [registro delle questioni](../DESIGN_ISSUES.md).
