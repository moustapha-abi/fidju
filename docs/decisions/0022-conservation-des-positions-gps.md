# 0022 — Durées de conservation des positions GPS

- Statut : acceptée
- Date : 25 octobre 2026
- Décideur : Moustapha, product owner (accord écrit du 25 octobre 2026 en réponse au point quotidien, décision 6 ; issue #17)
- Complète l'ADR 0011.

## Contexte

Les positions des tricycles sont des données de localisation de salariés. L'action L0-H8 (#17) demandait d'en fixer la durée de conservation avant le dépôt du dossier CDP (point M4).

Repères relevés :

- au Sénégal, la délibération n° 2020-00491/CDP sur la géolocalisation des véhicules plafonne la conservation à 2 ans, selon la presse. Le texte intégral n'a pas été obtenu ;
- en France, la CNIL retient en principe 2 mois. Ce n'est qu'une référence de prudence, non applicable au Sénégal.

Trois options étaient ouvertes :

- A, proposition de la conformité : 3 mois en service ; hors service, 7 jours, ou 30 jours après une alerte ;
- B : 2 mois en service ; hors service, 48 heures, ou 30 jours après une alerte ;
- C : 2 ans.

## Décision

**Option A.**

- **Points bruts en service.** Ils sont conservés 3 mois, puis remplacés par des agrégats sans identifiant de chauffeur ni de véhicule.
- **Positions liées à une course.** Elles sont conservées avec la course.
- **Positions hors service (ADR 0011).** Elles sont conservées 7 jours. Si elles fondent une alerte de circulation hors service (`OFF_DUTY_MOVEMENT`, ADR 0011), elles sont conservées 30 jours après la fermeture de cette alerte.
- **Purge.** Elle est automatique, par catégorie.
- **Avis juridique.** Un juriste valide ces durées avant le dépôt du dossier CDP.

## Conséquences

- Le backend met en place une politique de rétention TimescaleDB par catégorie au lot 1, avec un test de la purge.
- La durée de conservation d'une course, et donc de ses positions, reste à fixer avec le point M6 du dossier CDP.
- L'agent `conformite` met à jour le registre des traitements (§T3), le dossier CDP (M4) et la note d'information des chauffeurs.
- Questions à soumettre au juriste avec ces durées :
  - la collecte hors service de l'ADR 0011 (véhicule au dépôt, sans chauffeur connecté) est-elle assimilable à une collecte « hors temps de travail » au sens de la délibération ?
  - la note d'information doit-elle indiquer qu'aucune décision disciplinaire ne repose sur ces seules positions sans vérification contradictoire ?
- Les durées peuvent être révisées après l'avis du juriste ou la réponse de la CDP. Une révision passe par une nouvelle décision.
