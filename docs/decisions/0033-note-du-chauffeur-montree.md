# 0033 — Note du chauffeur montrée au passager, à partir de 5 notes

- Statut : acceptée
- Date : 31 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du 31 octobre 2026)
- Remplace : ADR 0018 pour la note moyenne ; l'avatar à la seule initiale du prénom reste en vigueur

## Contexte

L'ADR 0018 retirait la note moyenne du chauffeur des écrans du passager. Elle suivait l'avis de la conformité sur le prototype (constat C24 de `docs/conformite/revue-pr-54-prototype-parcours.md`), qui faisait trois remarques :

- la note est l'évaluation d'un salarié, montrée à chaque passager ;
- elle est instable au début du pilote, faute de notes en nombre suffisant ;
- elle ne sert pas au choix du passager, puisque le dispatch est automatique : le passager ne choisit pas son chauffeur.

Le 31 octobre 2026, le product owner titulaire a écrit : « les passagers doivent voir la note du chauffeur finalement ». Il a ensuite fixé le seuil d'affichage et le format.

Les trois remarques ne disparaissent pas, mais deux règles répondent à l'instabilité :

- **Seuil de 5 notes.** En dessous, aucune moyenne n'est affichée : une ou deux notes isolées ne suffisent pas à classer un chauffeur. Le passager voit « Nouveau chauffeur », qui ne dit rien de la qualité du chauffeur.
- **Fenêtre de 12 mois glissants.** La moyenne ne porte que sur les notes récentes. Une mauvaise série du début du pilote cesse de peser au bout d'un an, et la note suit le service rendu aujourd'hui.

Les deux autres remarques demeurent. La note reste l'évaluation d'un salarié : ce traitement doit être porté à la connaissance des chauffeurs (voir Conséquences). Le passager ne choisit toujours pas son chauffeur : la note l'informe et le rassure, elle ne modifie pas l'attribution.

## Décision

- **Où.** La note moyenne du chauffeur s'affiche sur les écrans de suivi de la course du passager : Acceptée, Sur place, En course (statuts `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`).
- **Format.** « 4,8 ★ » : une décimale, séparée par une virgule, suivie d'une étoile. Une moyenne entière garde sa décimale (« 5,0 ★ »).
- **Calcul.** Moyenne des notes reçues par le chauffeur de la part des passagers sur les 12 derniers mois glissants, à l'instant de la lecture.
- **Seuil.** La moyenne ne s'affiche qu'à partir de 5 notes sur la période. En dessous, le passager voit « Nouveau chauffeur ».
- **Côté serveur.** Le serveur calcule la moyenne, applique le seuil et arrondit à une décimale (au dixième le plus proche, la moitié vers le haut : 4,75 donne 4,8). L'app passager ne reçoit que la valeur arrondie, ou rien sous le seuil. Le nombre de notes et les commentaires ne sont jamais transmis au passager.

## Conséquences

- **Contrat d'API.** `DriverSummary` reçoit un champ facultatif et nullable `averageRating`, renseigné seulement dans la vue du passager et pendant `ACCEPTEE`, `SUR_PLACE` et `EN_COURSE` ; `null` sous le seuil. Version mineure du contrat (2.2.0). Le module `driver` expose la note montrée au passager, à partir des notes fournies par `safety` (`docs/conception/evenements-modules.md`).
- **Écrans du passager.** Le prototype (agent `design`) et l'app passager (agent `mobile`) affichent la note, ou « Nouveau chauffeur », sur la carte du chauffeur des trois écrans de suivi. La story L1-RID-04 porte les critères d'acceptation, la story L1-SAF-02 le calcul.
- **Accessibilité.** La note a un libellé accessible complet : « Note moyenne 4,8 sur 5 ». L'étoile seule n'est pas lue par le lecteur d'écran.
- **Wolof.** Les textes « Nouveau chauffeur » et « Note moyenne … sur 5 » sont dans les fichiers de traduction `fr` et `wo`. Le texte wolof est relu par un locuteur natif avant la publication.
- **Information des chauffeurs.** La note d'information des chauffeurs doit leur dire que leur note moyenne est montrée aux passagers, avec le seuil et la période de calcul. L'agent `conformite` met à jour, dans la même pull request, la note d'information, le registre des traitements et le dossier CDP (M16).
- **Conservation.** Cette décision ne fixe pas la durée de conservation des notes elles-mêmes. La fenêtre de 12 mois ne concerne que le calcul de la moyenne affichée. La durée de conservation reste ouverte (#58, registre des traitements), de même que le sort des notes d'un passager qui supprime son compte (question 9 de L1-ACC-03).
- **Avatar.** L'avatar du chauffeur garde la seule initiale de son prénom, ou sa photo si L1-DRV-03 la retient (ADR 0018, inchangée sur ce point).
