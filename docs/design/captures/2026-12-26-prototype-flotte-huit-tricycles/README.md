# Prototype : flotte à 8 tricycles et retour sur « Courses » après la création

Story L1-RID-02, suites de l'issue #117, relevées à la fusion de la PR #764. Le prototype du back-office (parcours 2) est réaligné sur ce qui est livré : huit tricycles numérotés 01 à 08 (ADR 0061), puis, après « Créer la course » depuis « Flotte en direct », la page « Courses » avec le message de création et la nouvelle course en tête (voir `../2026-12-26-backoffice-flotte-creer-course/`). L'état « Issue inconnue » est une **proposition à valider par le product owner titulaire** (proposition 65 de `../../README.md`).

Prototype ouvert en local (`file://`) dans Chromium, écrans joués au clic, 1280 × 800 en densité 2, police Outfit du site chargée pour la capture. Données toutes fictives. Script de capture non versionné.

| Fichier | État |
| --- | --- |
| `01-flotte-huit-tricycles-1280x800.png` | « Flotte en direct » : 8 tricycles (en course, disponible, tablette silencieuse) sur la carte et dans la liste |
| `02-courses-apres-creation-1280x800.png` | Après « Créer la course » : « Courses », message de création, nouvelle course en tête |
| `03-issue-inconnue-volet-1280x800.png` | Réponse perdue : volet ouvert avec le message d'erreur livré |
| `04-issue-inconnue-courses-1280x800.png` | Proposition : « Courses » avec l'avertissement, la course ne figure pas dans la liste |
| `05-issue-inconnue-course-presente-1280x800.png` | Proposition : même avertissement, la course figure dans la liste |

Sur « Courses », « Annuler la course » et « Actualiser » gardent une présentation compacte avec une zone tactile de 48 px de haut, mesurée par script (captures 02, 04 et 05).

## Limites de ces captures

- La carte est le plan schématique du prototype, non à l'échelle ; le rendu du vrai back-office Angular n'est pas en cause ici.
- Le prototype ne reprend pas toute la page livrée : filtre par statut de « Courses », entrée de menu « Demandes sans chauffeur », immatriculations dans la liste des véhicules. Le volet « Nouvelle course » reste le dessin d'origine (sans nom du client ni carte à placer).
- La mention « Proposition à valider par le product owner titulaire » appartient à la maquette, pas au texte proposé.
- « Appeler » et les remises de caisse ne sont pas modifiés (arbitrage ouvert, issue #57).
