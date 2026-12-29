# Partage du trajet par lien (L1-RID-04, issue #822, proposition 75)

Maquettes à valider par le product owner. Parcours 14 du prototype : `docs/design/prototype/index.html#p14/pt-suivi-acceptee`. Données toutes fictives. Tranché le 28 décembre 2026 : « Course terminée » ou « annulée » affichée 15 minutes après la course, lien valable 2 heures comptées depuis sa création, et au plus tard 15 minutes après la fin de la course (choix 1 A). « [à fixer] » marque ce qui n'est pas décidé ; les questions sont à la proposition 75 de `docs/design/README.md`.

Régénérer : `node docs/design/apercus/capturer-partage-trajet.js`.

| Dossier | Contenu |
| --- | --- |
| `app/` | App passager, 360 × 800 dp, densité 2. Suffixe `-100`, `-130`, `-200` : taille de texte ; `-bas` : même écran défilé jusqu'en bas |
| `page-proche/` | Page web ouverte par le proche, `-360` et `-1280` (largeur en px), densité 2 |

La feuille de partage (`app/09`) est un composant du téléphone, simulé : son contenu n'est pas à coder. La carte est le plan schématique du prototype, non à l'échelle.

## Pour le développement

- À texte agrandi : actions du suivi empilées, étapes en lignes, indicatif au-dessus du numéro, écran entier qui défile (règles simulées par le script de captures).
- Le statut `RECHERCHE` sur la page couvre une course revenue sans chauffeur après le partage. `PAYEE` s'affiche comme `TERMINEE` : rien sur le paiement.
- Page du proche : ne pas transmettre `pickup` ni `dropoff`. Pour l'option A dessinée (question 2), ces champs sont à retirer de la réponse publique ; le retrait au contrat revient à l'agent `architecte`, hors de cette pull request.
- Page du proche : `noindex`, aucune adresse transmise à un tiers (le jeton est dans l'adresse), aucune police, tuile ou mesure d'audience d'un tiers ; heures en `Africa/Dakar`.
- Réponse non reçue : le doute reste après un réessai en échec (`app/16b`) et après un retour au suivi, jusqu'à un SMS envoyé ou un lien créé sans SMS ; même clé d'idempotence, numéro non modifiable.
- Feuille de partage : l'app ne sait pas si le message est parti et ne l'affirme pas.
- Les réponses 401, 403 et 404 de `createRideShareLink` ne sont pas dessinées à part : elles suivent le traitement commun de l'app.

## Libellés (français seul, ADR 0057)

À reporter dans les fichiers de traduction. `{fixer}` et `{url}` sont des emplacements. Les durées (2 heures, 15 minutes) viennent de la configuration du cœur : ne pas les écrire en dur dans l'app. Le texte `sms.partage` est envoyé par le cœur, sans accents (ADR 0062), et reste à valider.

| Clé du prototype | Texte |
| --- | --- |
| `p.partage.titre` | Partager mon trajet |
| `p.partage.vuTitre` | La personne qui ouvre le lien verra : |
| `p.partage.vuStatut` | où en est la course |
| `p.partage.vuChauffeur` | le prénom du chauffeur |
| `p.partage.vuTricycle` | le numéro et la plaque du tricycle |
| `p.partage.vuPosition` | la position du tricycle sur une carte ; pendant la course, c’est la vôtre |
| `p.partage.sansNumero` | Aucun numéro de téléphone n’est montré. |
| `p.partage.ouvert` | Toute personne qui reçoit le lien peut ouvrir la page. |
| `p.partage.duree` | Le lien est valable 2&nbsp;heures au plus, et s’arrête 15&nbsp;minutes après la fin de la course. |
| `p.partage.parSms` | Envoyer par SMS |
| `p.partage.autre` | Partager avec une application |
| `p.partage.preparation` | Préparation du lien… |
| `p.partage.smsTitre` | Envoyer par SMS |
| `p.partage.numeroLib` | Numéro de votre proche |
| `p.partage.numeroEx` | 77 123 45 67 |
| `p.partage.numeroErreur` | Ce numéro n’est pas valable. Saisissez les 9 chiffres d’un numéro du Sénégal. |
| `p.partage.apercuTitre` | FIDJU enverra ce SMS : |
| `p.partage.conservation` | Conservation de ce numéro : {fixer} |
| `p.partage.vide` | Saisissez les 9 chiffres du numéro. |
| `p.partage.pret` | Vérifiez le numéro, puis envoyez. |
| `p.partage.envoyer` | Envoyer le SMS |
| `p.partage.envoi` | Envoi en cours… |
| `p.partage.reessayer` | Réessayer |
| `p.partage.retourSuivi` | Retour au suivi |
| `p.partage.hl` | Pas de réseau : rien n’est envoyé. Réessayez quand le réseau revient. |
| `p.partage.incertainHl` | Pas de réseau : nous ne savons pas si le SMS est parti. |
| `p.partage.incertain` | La réponse n’est pas arrivée : nous ne savons pas si le SMS est parti. |
| `p.partage.incertainEchec` | Le nouvel essai a échoué. Nous ne savons toujours pas si le premier SMS est parti. |
| `p.partage.incertainTrop` | Nous ne savons pas si le SMS est parti. Trop de demandes : réessayez plus tard. Délai : {fixer} |
| `p.partage.erreurSms` | L’envoi a échoué. Réessayez dans un moment. |
| `p.partage.erreurLien` | Le lien n’a pas pu être créé. Réessayez dans un moment. |
| `p.partage.trop` | Trop de demandes de partage. Réessayez plus tard. Délai : {fixer} |
| `p.partage.envoyeTitre` | SMS envoyé |
| `p.partage.envoyeTexte` | Le lien est parti au {num}. |
| `p.partage.envoyeVerifier` | Demandez à votre proche s’il l’a bien reçu. |
| `p.partage.nonPartiTitre` | Le SMS n’est pas parti |
| `p.partage.nonPartiTexte` | Le lien est prêt. Vous pouvez l’envoyer avec une autre application. |
| `p.partage.inactiveTitre` | Partage impossible |
| `p.partage.inactiveTexte` | Cette course n’est plus en cours. Aucun lien n’a été créé. |
| `p.partage.inactiveTexteDoute` | Cette course n’est plus en cours. Nous ne savons pas si le premier SMS est parti. |
| `p.partage.voirCourse` | Voir ma course |
| `p.partage.message` | Suivez mon trajet FIDJU : {url} |
| `sms.partage` | Un proche partage son trajet FIDJU avec vous. Suivez-le ici : {url} |
| `web.titre` | Trajet partagé |
| `web.st.recherche` | En attente d’un chauffeur |
| `web.st.rechercheTexte` | Aucun chauffeur n’est attribué pour le moment. |
| `web.st.acceptee` | Chauffeur en route |
| `web.st.accepteeTexte` | Il va chercher votre proche. |
| `web.st.surplace` | Chauffeur sur place |
| `web.st.surplaceTexte` | Il est au point de départ. |
| `web.st.encourse` | Course en cours |
| `web.st.encourseTexte` | Votre proche est en route. |
| `web.st.terminee` | Course terminée |
| `web.st.termineeTexte` | Le partage de ce trajet est fini. |
| `web.st.annulee` | Course annulée |
| `web.st.annuleeTexte` | Le partage de ce trajet est fini. |
| `web.chauffeur` | Chauffeur |
| `web.releve` | Position relevée à {h} |
| `web.carteA11y` | Carte : position du tricycle relevée à {h} |
| `web.sansPosition` | La position du tricycle n’est pas encore disponible. |
| `web.attribution` | © les contributeurs d’OpenStreetMap |
| `web.actualiser` | Actualiser |
| `web.actualiserEchec` | Impossible d’actualiser pour le moment. Dernières informations : {h}. |
| `web.hl` | Pas de réseau. Dernières informations : {h}. |
| `web.chargement` | Chargement du trajet… |
| `web.echecTitre` | La page ne peut pas se charger |
| `web.echecTexte` | Réessayez dans un moment. |
| `web.echecHl` | Vérifiez votre réseau, puis réessayez. |
| `web.reessayer` | Réessayer |
| `web.indispoTitre` | Ce lien n’est pas disponible |
| `web.indispoTexte` | Il a peut-être expiré, ou l’adresse est incomplète. Si vous attendez quelqu’un, appelez cette personne. |
| `web.confidentialite` | Confidentialité |
| `commun.annuler` | Annuler |
| `commun.retour` | Retour |
| `commun.sansReseau` | Pas de réseau |
| `p.suivi.partager` | Partager mon trajet |
| `commun.aFixer` | (prototype seulement) [à fixer] |
