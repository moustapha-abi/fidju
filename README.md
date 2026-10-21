# FIDJU

Plateforme de transport de passagers en tricycle à petit prix, à Ziguinchor (Sénégal). Réalisée par Africa Blue Interaction (ABI) pour M. THIAM Christian.

> Petit prix, grand confort !

## Le pilote

- 3 tricycles, chauffeurs salariés, Ziguinchor ville.
- App passager sur Android et iOS ; app chauffeur sur tablette Android fixée au tricycle, qui sert aussi de tracker GPS.
- Back-office web d'exploitation.
- Paiement en espèces, Wave et Orange Money.
- Hébergement sur un serveur cloud OVHcloud en Europe.

## Organisation du dépôt

| Dossier | Contenu |
| --- | --- |
| `docs/conception/` | Dossier de conception technique, description des maquettes |
| `docs/decisions/` | Décisions validées (ADR) |
| `docs/backlog/` | User stories et critères d'acceptation, par lot |
| `docs/api/` | Contrat d'API OpenAPI et messages temps réel (lot 0) |
| `docs/conformite/` | Registre des traitements, dossier CDP, règles des stores |
| `docs/rapports/` | Points d'avancement quotidiens, rapports de recette |
| `backend/` | Cœur Spring Boot 3 |
| `backoffice/` | Back-office Angular |
| `mobile/passager/`, `mobile/chauffeur/` | Apps Flutter |
| `infra/` | Docker, CI, déploiement, supervision |

## Fonctionnement de l'équipe

La réalisation est confiée à une équipe de huit agents spécialisés, définis dans `.claude/agents/` : product owner délégué, architecte, back-end, mobile, back-office, QA, DevOps, conformité et sécurité. Leurs règles communes sont dans `CLAUDE.md`.

Chaque contribution suit le même chemin : une story du backlog devient une issue, puis une branche, puis une pull request testée. Un point d'avancement est rédigé chaque matin dans `docs/rapports/`.

## Points de contrôle humains

| Moment | Qui | Quoi |
| --- | --- | --- |
| Chaque semaine | Product owner | Valide le backlog et tranche les questions ouvertes du point quotidien |
| Chaque pull request | Développeur relecteur | Relit et fusionne ; les pull requests `validation-humaine` (paiement, authentification, données personnelles, positions GPS) exigent un développeur expérimenté |
| Fin de lot | Product owner, technicien terrain | Recette, y compris les tests dans les tricycles |
| Mise en production | ABI | Déploiement, publication sur les stores, activation des paiements réels |

Restent aussi humains : contrats Wave et Orange Money, comptes Apple et Google, déclaration à la CDP, autorisations municipales, secrets de production.

## Mise en route

Après le clonage, lancer une fois :

```sh
./scripts/install-hooks.sh
```

Ce script refuse sur le poste toute poussée directe vers `main`. Un commit arrivé sur `main` sans pull request fusionnée ouvre automatiquement une issue `anomalie`.

## État

Lot 0 (cadrage) en cours. Voir `docs/backlog/lot-0.md`.
