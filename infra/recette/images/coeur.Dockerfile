# Image du cœur Spring Boot pour la recette, construite par la CI depuis la racine du dépôt :
#   docker build -f infra/recette/images/coeur.Dockerfile -t fidju-coeur .
# Fichiers envoyés au moteur : voir coeur.Dockerfile.dockerignore (backend/ seulement).
#
# Les tests ne tournent pas ici : le workflow « Back-end » lance `./mvnw verify` sur chaque
# poussée vers main, et le workflow « Recette » ne construit que main.

FROM eclipse-temurin:21.0.12.1_1-jdk-noble@sha256:107215954359f1ab0be058a247d7c64ed6e69c71c1682d471d38ef751ec8e964 AS construction
WORKDIR /src
COPY backend/.mvn/ .mvn/
COPY backend/mvnw backend/pom.xml ./
COPY backend/src/ src/
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw --batch-mode --no-transfer-progress -DskipTests package \
    && cp target/fidju-core-*.jar /fidju-core.jar

FROM eclipse-temurin:21.0.12.1_1-jre-noble@sha256:35501d3f93173b420ac9001658eb68157e813316b865087e345c187fca422c4c
RUN useradd --system --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin fidju
COPY --from=construction /fidju-core.jar /app/fidju-core.jar
USER fidju
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/fidju-core.jar"]
