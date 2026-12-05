# Third-party notices

Transactional Banking Simulator is released under the [MIT License](LICENSE). This file lists the third-party material it
contains or depends on, and the obligations that come with it. It is a summary for readers; the
license text of each component, shipped with the component itself, is authoritative.

## Included in this repository

| Material | Source | License |
|---|---|---|
| Maven Wrapper: `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/` | Apache Maven | Apache-2.0 (headers kept in the files) |

Nothing else in the repository is copied from a third party. Logo, favicon, screenshots, charts and
dashboards are produced by the project; icons and fonts are installed as dependencies, not copied.

## Dependencies (downloaded at build time, not included)

The repository distributes source code only. No built JAR, front-end bundle or container image is
published. If you distribute one, include the notices that the licenses below require.

### Backend (Maven)

Most dependencies (Spring, Hibernate, Jackson, Micrometer, Flyway, HikariCP, Tomcat) are Apache-2.0.
The others in the application's runtime:

| Component | License |
|---|---|
| Logback (`logback-classic`, `logback-core`) | EPL-2.0 or LGPL-2.1, at the user's choice |
| AspectJ weaver | EPL-2.0 |
| Jakarta Annotation, Jakarta Transaction APIs | EPL-2.0 or GPL-2.0 with Classpath Exception |
| Jakarta Persistence API | EPL-2.0 or BSD-3-Clause |
| Jakarta XML Binding, Jakarta Activation, JAXB runtime, Angus Activation, istack, ANTLR runtime, ASM | BSD-3-Clause |
| PostgreSQL JDBC driver | BSD-2-Clause |
| Bouncy Castle (`bcprov-jdk18on`), for Argon2id | Bouncy Castle Licence (MIT-style) |
| HdrHistogram | CC0-1.0 or BSD-2-Clause |
| SLF4J, Checker Framework qualifiers | MIT |

Test only, never part of the application: JUnit (EPL-2.0), Mockito and Testcontainers (MIT),
ArchUnit (Apache-2.0), JNA (Apache-2.0 or LGPL-2.1), Hamcrest (BSD-3-Clause).

Build only, run inside the compiler and never part of the application: Error Prone (Apache-2.0), with
its own dependencies (Apache-2.0, MIT, BSD, and the EISOP dataflow library under GPL-2.0 with the
Classpath Exception).

### Front end (npm), in the production bundle

| Component | License |
|---|---|
| React, React DOM, scheduler, React Router, route-pattern, cookie-es, TanStack Query | MIT |
| Lucide icons (`lucide-react`) | ISC |
| Fonts: Bricolage Grotesque, Figtree, IBM Plex Mono (Fontsource packages) | SIL Open Font License 1.1 |

The build tools (Vite, TypeScript, Tailwind CSS, Vitest, Playwright, ESLint and their dependencies)
are used only during development and are not part of the bundle.

A distributed bundle contains the font files: the SIL Open Font License 1.1 then requires shipping its
text with them. It allows bundling and embedding in software, but not selling the fonts on their own.

### Container images (development only)

`infra/compose.yaml` and `infra/perf/compose.yaml` pull PostgreSQL, Prometheus and Grafana images from
their publishers for local use. They are not redistributed by this project and keep their own licenses.

## Regenerating the inventory

The lists above come from CycloneDX software bills of materials:

```bash
cd backend && ./mvnw -q org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeBom -DincludeTestScope=true
cd frontend && npm sbom --sbom-format cyclonedx --omit dev > sbom-runtime.cdx.json
```

Update this file when a dependency with a license not listed here is added.
