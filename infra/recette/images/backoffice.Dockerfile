# Image du back-office Angular pour la recette, construite par la CI depuis la racine du dépôt :
#   docker build -f infra/recette/images/backoffice.Dockerfile -t fidju-backoffice .
# Fichiers envoyés au moteur : voir backoffice.Dockerfile.dockerignore.
#
# Build de production (`npm run build`), puis fichiers statiques servis par Caddy sur le port 8080,
# derrière le frontal. Lint et tests : workflow « Back-office ».

# Debian (glibc) plutôt qu'Alpine pour la construction : mêmes paquets natifs (esbuild, rollup)
# que la CI du back-office, qui tourne sur Ubuntu.
FROM node:24.22.1-bookworm-slim@sha256:55fb5f5a527ea2c5c4a95f963e48ef90aa38c7b346054fdc8ee9957a2b55d205 AS construction
WORKDIR /src
COPY backoffice/package.json backoffice/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY backoffice/ ./
RUN npm run build

FROM caddy:2.11.7-alpine@sha256:eb4d35b7452d1ab6171fbdbe8d9275b2301dad6dad92115d91e19fb9b24d510f
# HTTP sur 8080 : aucune capacité de liaison aux ports privilégiés nécessaire.
RUN setcap -r /usr/bin/caddy
COPY infra/recette/images/backoffice.Caddyfile /etc/caddy/Caddyfile
COPY --from=construction /src/dist/fidju-backoffice/browser/ /srv/
USER 65532:65532
EXPOSE 8080
