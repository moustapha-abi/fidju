# 0091 — Redmi A7, modèle du téléphone de l'essai et de toute la flotte

- Statut : acceptée
- Date : 23 décembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 23 décembre 2026, dans la session de travail avec l'agent `product-owner`, accompagné d'une photo de la boîte : « Voici le téléphone qui sera utilisé pour les tests et toute la flotte sera identique ».
- Remplace en partie (le texte de l'ADR citée n'est pas modifié) : ADR 0056, décision 3, pour le seul modèle de l'appareil d'essai (le Samsung Galaxy A07 4G n'est plus le modèle retenu).
- Tranche : l'entrée « le modèle retenu après l'essai » de l'ADR 0061 (« Ce que cette ADR ne décide pas ») : le modèle de la flotte est celui de l'essai.
- Inchangé : ADR 0056, décisions 1, 2 et 4 (téléphone Android fixe, portrait 360 × 800 dp, nom technique « tablette ») ; ADR 0003 tel que l'ADR 0056 le lit (carte SIM propre, tracker GPS, mode kiosque par MDM, alimentation câblée, fixation antivol, alerte « tablette silencieuse », appareil de rechange) ; ADR 0087 (téléphone de test en recette).
- Numérotation : 0091 était libre sur `main` et sur les branches distantes le 23 décembre 2026 (dernière ADR : 0090).
- Issue : #13 (L0-H4).

## Décision

1. **Modèle : Xiaomi Redmi A7**, version de la boîte photographiée : écran de 6,88 pouces, batterie de 5 200 mAh, 3 Go de mémoire vive (extension virtuelle de 3 Go), 64 Go de stockage.
2. **Le téléphone de l'essai et ceux des 8 tricycles sont du même modèle**, rechanges comprises.

## Ce qui reste ouvert

- **Commande en série avant ou après l'essai.** L'ADR 0056 (décision 3) ne passe la commande en série qu'après un essai réussi (kiosque, appel vocal par la SIM, enrôlement, GPS). Le message du 23 décembre fixe le modèle, il ne dit pas si la commande attend l'essai. Lecture retenue en attendant la réponse du titulaire : la condition de l'ADR 0056 s'applique toujours.
- **Points à vérifier pendant l'essai**, relevés sur les caractéristiques publiées (Xiaomi, GSMArena) et absents du Galaxy A07 :
  - **Android 15, édition Go.** Les modes « appareil entièrement géré » et « appareil dédié » (kiosque) d'Android Enterprise sont annoncés sur l'édition Go ; certaines fonctions des MDM y sont limitées (affichage par-dessus les autres apps). Le mode kiosque par la MDM retenue est le premier test de la fiche d'essai.
  - **3 Go de mémoire vive** : tenue de l'app chauffeur, de la carte et de la file locale pendant un service complet.
  - **Luminosité : 450 nits typiques, 600 en pointe**, sous le seuil de 500 nits demandé le 29 octobre (issue #13) : lisibilité au soleil sur un tricycle.
  - **Aucun indice IP publié** (« résistant aux poussières et aux éclaboussures ») : boîtier étanche indispensable.
  - **Bandes 4G** : celles de la version vendue au Sénégal sont à relever sur l'appareil et à essayer avec la carte SIM de l'opérateur retenu (L0-H5, issue #14).
  - **Batterie non amovible** : tenue à la chaleur en charge permanente.
- **Prix au Sénégal** et **chiffrage du support, du boîtier et de l'alimentation 12 V** pour ce format (171,8 × 77,8 × 8,3 mm, 193 g) : à relever (issue #303).
- **Repli si l'essai échoue** : à proposer au titulaire avec le résultat, sans choisir à sa place (ADR 0056).

## Conséquences

- **Agent `devops`** : fiche d'essai `docs/backlog/actions/essai-tablette-mdm.md` adaptée au Redmi A7, avec en premier le test du mode kiosque sur l'édition Go (issue #303).
- **Agent `design`** : la charte cite le Galaxy A07 comme appareil d'essai (`docs/design/charte.md`) ; les tailles en dp ne changent pas (format de référence 360 × 800 dp).
- **Agent `mobile`** : `minSdk = 29` compatible avec Android 15 ; captures toujours en portrait 360 × 800.
- **Agent `conformite`** : rien de nouveau pour les règles de perte et de vol (ADR 0048 et 0053), déjà écrites pour un téléphone.
- **Agent `product-owner`** : issue #13, chiffrage du matériel pour 8 tricycles avec le prix relevé.
- **Cœur, back-office, contrat d'API** : aucun changement.

## Sources

- Caractéristiques Xiaomi : https://www.mi.com/africa-fr/product/redmi-a7/specs/
- GSMArena : https://m.gsmarena.com/xiaomi_redmi_a7-14623.php
- Gestion d'Android Go par les MDM : https://bayton.org/blog/2022/08/android-go-emm/
