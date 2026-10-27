# 0025 — Sortie du lot 0 (G1) et ouverture du lot 1

- Statut : acceptée
- Date : 26 octobre 2026
- Décideur : Moustapha, product owner (réponse écrite au point du 26 octobre 2026, décision 1, issue #55)

## Contexte

Le 24 octobre, le product owner a posé une dernière condition à la sortie du lot 0 : la fusion de la story des dossiers de plateforme des apps mobiles, du `pubspec.lock` et de la compilation iOS (#55). Les autres critères de G1 étaient remplis : contrat d'API v1, environnement de développement en une commande, CI verte sur les quatre applications, prototype des parcours, couverture OpenStreetMap (L0-06). La PR #71 a été fusionnée le 26 octobre et #55 fermée.

## Décision

- La sortie du lot 0 (G1) est prononcée le 26 octobre 2026.
- Le lot 1 (MVP pilote) est ouvert à la même date.

## Conséquences

- Les stories de `docs/backlog/lot-1.md` deviennent le travail en cours. Leurs issues sont à créer et à prioriser selon les critères de sortie du lot 1 (section 11 du dossier de conception).
- Le dossier de conception prévoit le chiffrage des durées des lots à la fin du lot 0. Ce chiffrage est à produire au début du lot 1.
- Les actions humaines du lot 0 non terminées (L0-H2 à L0-H9) restent ouvertes et suivies. Elles ne bloquent pas G1.
- La story L0-08 (site public, #81, ADR 0026), décidée le même jour, reste rattachée au lot 0 et se mène en parallèle du lot 1. Elle est à reporter dans `docs/backlog/lot-0.md`.
