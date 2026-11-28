# 0073 — Points GPS en service supprimés à 3 mois, sans agrégats

- Statut : acceptée
- Date : 28 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 28 novembre 2026, vers 15 h 20 (heure de Dakar), dans la session de l'équipe : « #459 A », à l'arbitrage posé dans la PR #459 (option A, recommandée par l'agent `product-owner`).
- Remplace : ADR 0022, première puce de l'option A, pour la seule partie « puis remplacés par des agrégats sans identifiant de chauffeur ni de véhicule ». Le reste de l'ADR 0022 est inchangé.
- Numérotation : 0073 était libre sur `main` et sur les branches distantes le 28 novembre 2026 (dernière ADR : 0072).
- Issues et pull requests : #123 (L1-TRK-01) et PR #459 ; remarque P1 de Codex sur la PR #459.

## Contexte

L'ADR 0022 (option A) prévoit que les points bruts en service sont conservés 3 mois, « puis remplacés par des agrégats sans identifiant de chauffeur ni de véhicule ». Aucun document ne définit ces agrégats, et aucune fonction du pilote ne les utilise. La PR #459 supprime les points en service après 3 mois sans rien produire ; Codex a relevé qu'une suppression rend impossible le calcul ultérieur des agrégats des périodes purgées, et que l'ADR 0022 n'autorisait pas cet abandon.

## Décision

Option A. Après 3 mois, les points bruts en service sont **supprimés**, sans production d'agrégats. Options écartées : B, définir et produire les agrégats avant d'activer la purge ; C, fusionner la purge désactivée en attendant B.

## Conséquences

- La purge de la PR #459 s'applique telle quelle.
- Des statistiques de déplacement, si elles deviennent utiles, seront calculées sur les points de moins de 3 mois, par une story et une décision nouvelles ; les périodes déjà purgées restent sans statistique.
- Agent `conformite` : la politique de confidentialité publiée (§7, « ne subsistent que sous forme de statistiques »), le registre des traitements (T3), le dossier CDP et la note d'information des chauffeurs (§7) sont à corriger pour dire que les points sont supprimés. Réserve R1 de l'avis `conformite` sur la PR #459.
- Restent ouvertes, hors de cette décision : positions liées à une course, positions pendant une alerte de sécurité, dernier point d'un véhicule (questions 1 à 3 de la PR #459).
