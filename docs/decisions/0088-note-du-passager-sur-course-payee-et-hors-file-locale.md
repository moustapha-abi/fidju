# 0088 — Note du passager : sur « Course payée » seulement, rien de gardé sans réseau

- Statut : acceptée
- Date : 17 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 17 décembre 2026, vers 09 h 11 (UTC), dans la session de travail : « A A B A », aux quatre choix de la PR #706. Options et recommandation : description de la PR #706 ; réponse reportée dans son commentaire du même jour. Chaque réponse suit la recommandation.
- Exception à : ADR 0014 (file locale et renvoi), pour la note donnée par le passager seulement. Le texte de l'ADR 0014 n'est pas modifié et sa règle reste en vigueur pour le reste.
- Complète : ADR 0033 (note du chauffeur montrée au passager) ; story L1-SAF-02.
- Numérotation : 0088 était libre sur `main` et sur les branches distantes le 17 décembre 2026 (dernière ADR : 0087).
- Issues et pull requests : #704, PR #706 (maquette, proposition 62 de `docs/design/README.md`).

## Contexte

Le passager peut noter sa course de 1 à 5, avec un commentaire facultatif (L1-SAF-02). Le cœur est prêt (`rateRide`), l'app passager n'a pas encore d'écran. L'ADR 0014 pose que « toute action est mise en file sur l'appareil et renvoyée ». La base locale de l'app passager n'est pas encore branchée, et elle n'est pas chiffrée au pilote : le commentaire, texte libre sur une personne, y serait écrit en clair.

## Décision

1. **Moment : sur « Course payée » seulement.** Options écartées : B, dès l'arrivée, avant le paiement ; C, aux deux moments.
2. **Sans réseau : bouton inactif, rien de gardé.** La note n'entre pas dans la file locale. C'est l'exception à l'ADR 0014. Options écartées : B, note gardée sur le téléphone et envoyée plus tard ; C, bouton actif qui finit en « Note non confirmée ».
3. **Avertissement près du commentaire**, dans ces termes : « FIDJU peut lire votre commentaire. Le chauffeur ne le voit pas dans son application, mais il peut demander à le connaître. N'écrivez ni nom, ni numéro de téléphone, ni détail de santé. » Options écartées : A, aucun avertissement ; C, la dernière phrase seulement.
4. **Course quittée sans note : non reproposée.** Option écartée : B, la reproposer plus tard, ce qui demande de mémoriser les courses déjà notées.

Les autres textes nouveaux de la proposition 62 sont retenus avec la réponse, comme l'annonçait la description de la PR #706.

## Ce que cela coûte

- Une note non envoyée est perdue si le passager quitte l'écran sans réseau. Comme elle n'est pas reproposée, elle l'est définitivement.
- Une course jamais encaissée ne peut pas être notée par le passager dans l'app.

## Précisions de l'équipe

- **Le renvoi d'un envoi parti n'est pas une mise en file.** Si la note est partie et que la réponse n'arrive pas, l'écran dit « Note non confirmée ». Le passager renvoie lui-même, avec la même `Idempotency-Key`, gardée en mémoire tant que l'écran est ouvert et écrite nulle part sur le téléphone.
- **Le cœur ne change pas.** `rateRide` reste idempotent : une note rejouée avec la même clé n'est comptée qu'une fois.
- **L'ADR 0033 n'est pas contredite.** Sa phrase « une note envoyée depuis une file hors ligne compte à sa réception » fixe l'heure retenue, elle n'impose pas de file. L'heure du serveur à la réception reste la règle ; le cas de la file ne se présente plus pour la note du passager.

## Ce qui reste ouvert

- Note du passager par le chauffeur : le contrat la permet, aucun écran n'est décidé. La présente ADR n'en dit rien.
- Réponse à un chauffeur qui demande à connaître ses commentaires, sans révéler le passager.
- Usage des notes par l'employeur, note abusive, notes d'un compte supprimé (#58).
- Place de la note quand le reçu (L1-PAY-04, reporté par l'ADR 0064) sera repris : à confirmer à ce moment.

## Conséquences

- Agent `architecte` : aucun changement du contrat ni du modèle de données.
- Agent `backend` : aucun changement ; les tests d'idempotence de la note restent.
- Agent `mobile` : écran de l'app passager selon la proposition 62, après la fusion de la présente ADR. Tests : ni la note ni le commentaire dans la file locale ou dans les journaux ; bouton inactif sans réseau ; renvoi avec la même clé.
- Agent `design` : proposition 62, choix marqués comme tranchés (fait avec la présente ADR) ; relecture des captures de l'app.
- Agent `conformite` : politique de confidentialité (§5), dire qui lit les commentaires ; registre T8, ajouter la copie gardée 30 jours par l'idempotence (ADR 0047, point 6) ; note d'information des chauffeurs, à remettre avant l'affichage de la moyenne et de préférence avant les premières notes réelles ; procédure de demande d'accès d'un chauffeur.
- Agent `product-owner` : critère « rejouée depuis la file hors ligne » de L1-SAF-02 ajusté par un renvoi (fait avec la présente ADR).
- Agent `qa` : scénario G2-2.12 (note enregistrée), sans réseau, réponse perdue, course déjà notée.
- Aucune autre ADR n'est modifiée.
