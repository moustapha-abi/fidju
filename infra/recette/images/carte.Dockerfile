# Image du fond de carte de Ziguinchor pour la recette (L1-TRK-03, partie 2a).
#
# Construite par infra/recette/images/image-carte.sh, jamais à la main : le script lance
# l'extraction (infra/recette/carte/extraire.py) puis construit cette image depuis un dossier
# temporaire qui ne contient que :
#   Caddyfile   copie de infra/recette/carte/Caddyfile ;
#   srv/carte/  fichiers produits par l'extraction (tuiles PMTiles, glyphes, provenance, licences,
#               texte de l'OFL 1.1).
# Fichiers statiques servis par Caddy sur le port 8080, derrière le frontal (/carte/*).
FROM caddy:2.11.7-alpine@sha256:eb4d35b7452d1ab6171fbdbe8d9275b2301dad6dad92115d91e19fb9b24d510f
# HTTP sur 8080 : aucune capacité de liaison aux ports privilégiés nécessaire.
RUN setcap -r /usr/bin/caddy
COPY Caddyfile /etc/caddy/Caddyfile
COPY srv/ /srv/
USER 65532:65532
EXPOSE 8080
