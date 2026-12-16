# Image Keycloak de FIDJU avec l'extension « ticket passager » (L1-ACC-01, ADR 0077 et 0086).
# Construite par la CI depuis ce dossier :
#   docker build --tag fidju-keycloak:ci infra/keycloak/extension-ticket
# Les tests de l'extension tournent pendant la construction : pas d'image si un test échoue.
# Versions : Keycloak 26.7.5 (la recette déploie l'image construite depuis ce fichier, donc le même condensé) ; JDK de construction : celui du
# Dockerfile du cœur (infra/recette/images/coeur.Dockerfile). Maven vient du wrapper (mvnw), comme pour le cœur.
# Utilisée par le développement (construite par docker compose) et par la recette (construite et publiée sur GHCR par
# le workflow « Recette », désignée par empreinte : infra/recette/compose.yaml, FIDJU_KEYCLOAK_IMAGE) : issue #669, partie 2.

FROM eclipse-temurin:21.0.12.1_1-jdk-noble@sha256:107215954359f1ab0be058a247d7c64ed6e69c71c1682d471d38ef751ec8e964 AS construction
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw --batch-mode --no-transfer-progress verify \
    && cp target/fidju-keycloak-ticket.jar /fidju-keycloak-ticket.jar

FROM quay.io/keycloak/keycloak:26.7.5@sha256:37dbaf6f0722c9ec246335f36e1ef8b2e6cb960f7c27e0d8c615121a3d475a85
COPY --from=construction /fidju-keycloak-ticket.jar /opt/keycloak/providers/fidju-keycloak-ticket.jar
# Les fournisseurs sont repérés à la construction de Keycloak. Les options de construction propres à un
# environnement (base, santé) ne sont pas fixées ici : au démarrage sans --optimized, Keycloak reconstruit
# si elles diffèrent (partie 2 de l'issue #669).
RUN /opt/keycloak/bin/kc.sh build
