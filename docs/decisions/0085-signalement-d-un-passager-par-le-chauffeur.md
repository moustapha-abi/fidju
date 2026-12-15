# 0085 — Signalement d'un passager par le chauffeur : la course passe devant

- Statut : acceptée
- Date : 15 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 15 décembre 2026, dans la session de travail : « #657 A A A A A, #644 AAA, #512 1A 2A 3A, #641 A A ». La présente ADR consigne la partie « #644 AAA ». Options et recommandation : description de la PR #644. Chaque réponse suit la recommandation.
- Complète : ADR 0013 (périmètre du lot 1) ; story L1-SAF-02.
- Numérotation : 0085 était libre sur `main` et sur les branches distantes le 15 décembre 2026 (précédente : 0084, même branche).
- Issues et pull requests : #635, PR #636 (maquette, proposition 58 de `docs/design/README.md`), PR #644 (écran, fusionnée).

## Décision

1. **Une course arrive pendant que le chauffeur écrit, après une annulation de sa part : la course passe devant.** L'écran se ferme et le texte est perdu. Options écartées : B, texte gardé en mémoire et écran qui revient ensuite ; C, signalement prioritaire.
2. **Le bouton « Signaler le passager » reste 8 secondes sur « Disponible »** après une annulation par le chauffeur. L'option était recommandée pour le pilote. Options écartées : B, jusqu'à la prochaine proposition de course ; C, 60 secondes.
3. **Les textes absents de la maquette sont gardés** :
   - « Le signalement n'est pas confirmé. Touchez de nouveau « Envoyer le signalement » pour le renvoyer. »
   - « Pas de réseau : le signalement n'est pas confirmé. Au retour du réseau, touchez de nouveau « Envoyer le signalement » pour le renvoyer. »
   - « Le signalement est en cours de traitement. Touchez de nouveau « Envoyer le signalement » dans un instant. »
   - « FIDJU a refusé le signalement. Revenez à la course pour voir son état. »
   - « FIDJU a refusé le renvoi. Le premier envoi a peut-être été enregistré. Touchez de nouveau « Envoyer le signalement ». »
   - « Votre premier envoi a peut-être été enregistré : FIDJU ne peut pas le confirmer. »
   - « Une erreur est survenue. Touchez de nouveau « Envoyer le signalement » pour réessayer. »

   Option écartée : B, les changer.

## Rappel : sans réseau, rien n'est gardé

Ce point ne vient pas de la réponse ci-dessus, mais d'une réponse écrite antérieure du titulaire, le même jour, sur la PR #636 (choix 2, « A ») : sans réseau, le bouton est inactif et le signalement n'est pas gardé sur le téléphone. C'est aussi une exception à l'ADR 0014 (file locale et renvoi), limitée à ce signalement. Elle est rappelée ici parce qu'aucune ADR ne la portait.

## Ce qui reste ouvert

- Message au retour quand une course a fermé l'écran et que le signalement n'est pas parti.
- Durée de 8 secondes, jugée courte par `design` : à revoir si l'usage le montre ; toute autre valeur demande une nouvelle décision.
- Qui lit un signalement grave pendant le pilote.
- Depuis « Course payée », une course attribuée ne ferme pas l'écran (défaut antérieur) : la décision 1 ne porte que sur le cas après une annulation.

## Conséquences

- Agent `mobile` : aucun changement pour les décisions 1 à 3, déjà appliquées par la PR #644. Suites dans #635 : message au retour, signalement en double après un envoi non confirmé, tests à ajouter.
- Agent `design` : proposition 58 mise à jour (textes retenus) ; dessin du message au retour.
- Agent `architecte` : référence de course lisible, absente du contrat.
- Agent `conformite` : registre T8.
- Aucune autre ADR n'est modifiée.
