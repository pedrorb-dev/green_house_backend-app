# Greenhouse Backend — Spring Boot

## Reality check
- This folder is a bare Spring Boot skeleton: one `@SpringBootApplication` in `com.green.house.proyecto.green_house_backend_app`, one `@SpringBootTest` (`contextLoads`), and an `application.properties` containing only `spring.application.name`. No domain/mqtt/influx/api/config packages, controllers, DTOs, or docker-compose file exist yet.
- `README.md` is design intent for the future ESP32 → MQTT → InfluxDB → REST system (SPEC 01–04 are all unchecked). Its package name `com.greenhouse.backend`, "Spring Boot 3.x", MQTT/InfluxDB stack, and `docker compose up -d` step do **not** match the current `pom.xml` or file tree. Trust `pom.xml` and `src/`.
- Actual toolchain: Spring Boot **4.2.0**, Java **21**, Maven wrapper 3.3.4 → Maven 3.10.1. Boot 4 artifact names here are `spring-boot-starter-webmvc`, `spring-boot-starter-webmvc-test`, and `spring-boot-starter-validation-test`; don't substitute the Boot 3 `web`/`test` names.

## Commands (PowerShell on Windows)
- Use `.\mvnw.cmd ...`; the README's `./mvnw` is the Unix script. `.\mvnw.cmd -v` confirms Maven 3.10.1 / Java 21.
- `.\mvnw.cmd clean compile` — compile. `.\mvnw.cmd test` — the only verification gate (passes; one context test).
- Focused test: `.\mvnw.cmd test "-Dtest=GreenHouseBackendAppApplicationTests#contextLoads"`.
- `.\mvnw.cmd spring-boot:run` — starts on default port 8080 (no `server.port` set).
- No formatter, lint, typecheck, codegen, CI workflows, or test fixtures/services are configured. Don't invent a lint gate.

## Wiring & conventions
- `spring-boot-starter-integration` is already a dependency (Integration creates an `errorChannel` on startup), but there are **no** MQTT/InfluxDB dependencies or configuration. Adding messaging code requires adding the deps and properties first.
- `pom.xml` overrides the compiler plugin with explicit `annotationProcessorPaths`: Lombok in both `default-compile` and `default-testCompile`, `spring-boot-configuration-processor` only in `default-compile`. Keep that configuration when adding Lombok annotations or `@ConfigurationProperties`.
- README's "Contratos de Datos" (17-field `TelemetryDTO`, `type`-discriminated `CommandDTO`, fan PWM clamped to 230..245, pump 10 s / 30 s cooldown) is the cross-repo contract with the ESP32 firmware and the sibling `green_house_frontend-app` (Expo). If implementing DTOs or endpoints, match those names/types/limits exactly — do not invent replacements.

## Spec workflow
- `.agents/skills/spec` and `spec-impl` (pinned in `skills-lock.json`) define the team workflow: specs live in `specs/NN-slug.md`; `/spec-impl` only runs on an "Approved" spec, creates `spec-NN-slug` by default, and pauses after each step. It assumes a git repo; this folder is currently not one.
- `.gitignore` ignores `.agents/*` and `.specs/*` (plural), but the skills write to `specs/` (singular) — spec files are not ignored. Don't assume they are untracked.
