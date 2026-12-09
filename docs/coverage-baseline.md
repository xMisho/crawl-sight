x# Backend coverage baseline

Measured on the source at `efab45e` with JaCoCo 0.8.16 added to the build,
before introducing the audit engine. All 24 tests ran under JDK 26 with
Maven compiling for Java 21. GitHub Actions runs the build on Java 21.

| Package | Lines | Branches |
| --- | ---: | ---: |
| `com.crawlsight.crawler` | 86/92 (93.5%) | 51/68 (75.0%) |
| `com.crawlsight.model` | 13/13 (100.0%) | — |
| `com.crawlsight.inspection` | 88/96 (91.7%) | 33/46 (71.7%) |
| `com.crawlsight.export` | 26/27 (96.3%) | 10/12 (83.3%) |
| `com.crawlsight.analysis` | 71/73 (97.3%) | 46/56 (82.1%) |
| `com.crawlsight` | 0/135 (0.0%) | 0/72 (0.0%) |
| `com.crawlsight.http` | 88/95 (92.6%) | 95/99 (96.0%) | 26/36 (72.2%) | 32/36 (88.9%) |
| **Total** | **372/531 (70.1%)** | **166/290 (57.2%)** |

Run `mvn -f backend/pom.xml clean verify` to generate a fresh report at
`backend/target/site/jacoco/index.html`. GitHub Actions publishes that
directory as the `backend-coverage` artifact. The build records coverage
without enforcing a minimum.

## HTTP session and hreflang follow-up

Measured with JDK 26 and the Java 21 compilation target. The starting point
was `e32bf25` with 28 tests. The follow-up ran 36 tests.

| Scope | Lines before | Lines after | Branches before | Branches after |
| --- | ---: | ---: | ---: | ---: |
| All backend packages | 428/603 (71.0%) | 466/645 (72.2%) | 173/301 (57.5%) | 203/332 (61.1%) |
| `com.crawlsight.http` | 88/95 (92.6%) | 95/99 (96.0%) | 26/36 (72.2%) | 32/36 (88.9%) |
