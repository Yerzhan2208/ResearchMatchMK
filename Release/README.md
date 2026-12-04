# Release

Pre-built, runnable artifact of ResearchMatch (Group 22), submitted to match the
course `Group_##_Project` layout.

## Contents

| File | What it is |
| --- | --- |
| `researchmatch.jar` | Executable Spring Boot fat jar, built from `Source/` |

## Run it

Needs **Java 17** on the `PATH`:

```bat
java -jar Release\researchmatch.jar
```

Then open <http://localhost:8080>.

The app uses an in-memory H2 database, so everything starts from the seeded demo
data and is reset on each launch — there is nothing to install or configure.

## Rebuild it from source

```bat
cd Source
mvn clean package
copy target\researchmatch.jar ..\Release\researchmatch.jar
```

`mvn clean verify` also enforces the JaCoCo coverage gate (≥ 85 % branch).

## Dev profile

`Source/src/main/resources/application-dev.properties` enables the H2 web
console and verbose logging for local debugging:

```bat
java -jar Release\researchmatch.jar --spring.profiles.active=dev
```
