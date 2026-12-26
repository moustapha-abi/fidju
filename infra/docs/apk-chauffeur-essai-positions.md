# APK chauffeur d'essai avec les positions (téléphone de test)

Issue #762, suite de #731. Réponse écrite du product owner titulaire, 20 décembre 2026 : « #731 B ».

L'APK chauffeur publié sur `/apk/` ne lit ni n'envoie aucune position. Pour montrer la flotte en direct et la course hélée (critères de sortie 4 et 5 du lot 1), un APK **à part** les allume. Il sort du workflow `.github/workflows/apk-chauffeur-essai-positions.yml` et n'est publié nulle part.

## Limites de « #731 B »

- **Un seul téléphone : le téléphone de test.** Jamais un téléphone de flotte.
- **Les seules positions du product owner titulaire**, avec un compte chauffeur fictif. Personne d'autre ne porte le téléphone tant que cet APK y est installé. Le fichier ne se transmet à personne.
- **Le risque accepté** : une clé de déploiement volée donne la main sur tout le serveur de recette, donc sur ces positions (`infra/recette/README.md`, C34).
- **L'option A de C34 reste obligatoire avant tout vrai chauffeur.** Cet APK n'est pas une étape vers son téléphone.
- L'APK reste débogable par `adb` (ADR 0087) : débogage USB coupé.

## Qui lance

**Le product owner titulaire, et lui seul.** Aucun agent ne lance ce workflow.

## Avant de lancer

1. La clé stable de recette est en service (`docs/backlog/actions/recette-signature-apk-chauffeur.md`) : sans la variable `SIGNATURE_RECETTE_CERT_SHA256`, le workflow échoue avant de compiler.
2. Le téléphone de test porte l'APK chauffeur de `/apk/` **signé par cette clé**, et il est enrôlé (`docs/backlog/actions/recette-enrolement-telephone-test.md`). Un APK d'essai posé par-dessus une version en clé de débogage est refusé par Android.
3. Les points à régler avant d'allumer, listés dans l'issue #762 (« Questions ouvertes »), sont réglés, dont la confirmation écrite de la fin de la limite « connexion seulement » de l'ADR 0087 (#641).
4. **Service oublié** (#24) : rien ne ferme aujourd'hui un service resté ouvert, ni automatiquement ni de force, et l'app continue alors d'envoyer des positions. Avant d'allumer, la fermeture automatique ou forcée est en place, ou le titulaire accepte explicitement, par écrit, ce risque pour ses seules positions.
5. La valeur de l'intervalle est choisie. C'est l'intervalle, en secondes, auquel l'app relit sa configuration d'envoi des positions ; les cadences d'envoi, elles, viennent du cœur. Aucune valeur par défaut n'existe.

## Lancer

1. GitHub, onglet **Actions**, workflow **APK chauffeur d'essai (positions)**, **Run workflow**.
2. **Use workflow from** : `main`. Toute autre branche est refusée.
3. Saisir l'intervalle en secondes : un entier strictement positif, chiffres seuls. Puis **Run workflow**.
4. Quatre jobs : **Contrôler la demande**, **Compiler l'APK chauffeur d'essai**, **Signer l'APK d'essai (clé de recette)**, **Supprimer l'APK intermédiaire**. En cas d'échec, rien n'est à installer ; le message dit la cause. Pour recommencer, **Re-run all jobs** (et non « Re-run failed jobs » : l'APK intermédiaire a été supprimé).
5. Le résumé de l'exécution donne le commit, l'intervalle, l'empreinte du certificat et l'empreinte SHA-256 du fichier.

## Installer sur le téléphone de test

1. Ouvrir l'exécution et télécharger l'artefact **`fidju-chauffeur-essai-positions.apk`** (gardé 3 jours ; il faut être connecté à GitHub). Ne jamais prendre `essai-positions-a-signer`, l'APK intermédiaire : il est supprimé à la fin de l'exécution, et gardé un jour au plus si la suppression échoue.
2. Le télécharger sur le téléphone de test lui-même, ou sur votre ordinateur puis le copier par le câble en transfert de fichiers, sans activer le débogage USB.
3. Vérifier que l'empreinte SHA-256 du fichier est celle du résumé.
4. Installer **par-dessus** l'app chauffeur, sans la désinstaller : l'identifiant et la clé de l'appareil sont censés rester (à confirmer sur le téléphone, ADR 0087). Si Android refuse l'installation, ne pas désinstaller sans avoir compris pourquoi : la désinstallation oblige à enrôler de nouveau.
5. Ouvrir l'app et ouvrir un service. Accepter la demande d'autorisation de position. Rien n'est mesuré sans service ouvert (ADR 0065), sauf la position lue au geste « Course hélée ».

Les deux APK ont le même nom et la même icône : **rien à l'écran ne les distingue**. Terminer chaque essai par le retour ci-dessous.

## Revenir aux positions éteintes

1. **Fermer le service** dans l'app.
2. Sur le téléphone, ouvrir `https://recette.fidju.sn/apk/`, télécharger l'app **chauffeur** (signée par la même clé) et l'installer par-dessus, sans désinstaller.
3. **Ouvrir l'app une fois** : la version éteinte vide au démarrage les points encore gardés sur le téléphone, non envoyés (`mobile/chauffeur/README.md`).
4. Retirer l'autorisation de position de l'app dans les réglages du téléphone (l'installation ne la retire pas).
5. Au back-office, vérifier que le tricycle n'envoie plus de position.

Si Android refuse de réinstaller la version de `/apk/` parce qu'elle est plus ancienne que la version d'essai, il faut désinstaller puis enrôler de nouveau (fiche d'enrôlement) ; pour l'éviter, lancer l'essai sur un `main` dont la version d'app est celle publiée sur `/apk/`.

## Ce qui reste sur le serveur de recette

Revenir aux positions éteintes **n'efface rien** de ce que le serveur a déjà reçu.

- **Points bruts en service** : conservés **3 mois** après la mesure, puis supprimés par une purge horaire (`fidju.tracking.in-service-positions.retention: P3M` dans `backend/src/main/resources/application.yml` ; ADR 0022 et 0073).
- **Sauvegardes** : quand les sauvegardes pgBackRest de la recette sont activées (`infra/recette/README.md`), elles gardent aussi ces points. La conservation y est de 28 jours : un point purgé de la base en sort 30 jours au plus après, plus une nuit par sauvegarde manquée (`infra/runbooks/sauvegarde-restauration.md`).
- **Course hélée** : la course créée pendant l'essai garde son point de départ, selon la conservation des courses et non celle des points.
- **Aucune procédure d'effacement anticipé n'existe aujourd'hui.** Question ouverte au product owner titulaire : faut-il pouvoir effacer ses positions d'essai avant ces échéances ?

## Ce que la CI contrôle

- `infra/scripts/valider-intervalle-positions.sh` : intervalle refusé avant toute compilation s'il est absent, nul, négatif ou non numérique.
- `infra/scripts/controler-apk-essai-positions.py` : mêmes réglages de compilation que l'APK chauffeur de recette, plus les positions ; aucun autre workflow ne les allume ; `apk-recette.yml` n'est déclenché que par « Mobile ». Le workflow d'essai tient dans des listes fermées : lancement à la main seul, environnement `recette-signature` et les deux secrets de la clé dans le seul job de signature, aucune permission d'écriture hors la suppression de l'APK intermédiaire. Joué dans le job « périmètre » de `mobile.yml` (un échec empêche l'APK de recette), avant la compilation d'essai, et dans `infra.yml`.
- `infra/scripts/tester-apk-essai-positions.sh` : essaie ces deux contrôles, cas refusés compris.
