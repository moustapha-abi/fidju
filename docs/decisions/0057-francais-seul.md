# 0057 — Français seul : le wolof est abandonné

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 12 novembre 2026, 14 h 46 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, en réponse à la présentation de l'écran de connexion du chauffeur en français et en wolof (PR #305) : « On oublie le wolof , on utilise uniquement le français ».
- Lecture retenue par l'équipe : le message est général. Il vaut pour l'app passager, l'app chauffeur, les SMS, les notifications et les pages de connexion. Le titulaire en est informé le jour même ; s'il ne visait que l'app chauffeur, une nouvelle ADR le dira.
- Remplace en partie (le texte des ADR citées n'est pas modifié) :
  - ADR 0002, conséquence « Langues : français et wolof au lot 1 » ;
  - ADR 0016, décision « Les apps passager et chauffeur restent en français et en wolof » et la mention « Hors périmètre » sur les gabarits et la préférence de langue ;
  - ADR 0055, décision 3, pour la bascule FR · WO de l'écran de connexion, la transmission de la langue à Keycloak et l'ajout de la langue `wo` au royaume.
- Inchangé : ADR 0016 pour le back-office (français seul) ; le reste de l'ADR 0055.
- Numérotation : 0057 était libre sur `main` et sur les branches distantes le 12 novembre 2026.
- Issue : #306.

## Contexte

Le lot 1 prévoyait des apps passager et chauffeur en français et en wolof, avec une bascule FR · WO, des SMS et des notifications dans la langue du profil. Chaque écran demandait deux jeux de textes et de captures, et chaque texte wolof une relecture par un locuteur natif, encore à faire.

## Décision

1. **Toutes les interfaces de FIDJU sont en français seul** : app passager, app chauffeur, back-office, site public, pages de connexion de Keycloak.
2. **Les SMS et les notifications sont en français seul.**
3. **Aucune bascule de langue** n'est affichée. Les apps s'affichent en français quelle que soit la langue de l'appareil.
4. **Les textes restent dans les fichiers de traduction**, jamais en dur. Chaque app n'a qu'un fichier, `fr`. Une autre langue reste possible plus tard, par ajout d'un fichier, sur nouvelle décision.

## Mise en œuvre, sans changement du contrat

Pour ne rien casser et ne pas retarder le lot 1 :

- le contrat d'API garde le champ de langue et la valeur `wo` ; le cœur garde l'énumération `Language` et la colonne en base. La valeur `wo` devient **réservée** : aucune interface ne la propose, les apps envoient `fr`. Aucune migration, aucune nouvelle version du contrat ;
- un compte enregistré en `wo` reçoit ses messages en français ;
- le retrait de la valeur `wo` du contrat et du cœur pourra être proposé plus tard par l'architecte, hors lot 1.

## Conséquences

- **Agent `mobile`** : suppression de `app_wo.arb` dans les deux apps et des réglages de langue `wo` ; pas de bascule de langue ; captures en français seul.
- **Mission 2 de Codex (issue #282)** : le « choix de langue » sort du périmètre. `localeProvider`, s'il est gardé, renvoie le français ; ni bascule, ni préférence enregistrée.
- **Agent `design`** : bascule FR · WO retirée du prototype et de la PR #305 ; `docs/design/textes-wolof.md` n'est plus tenu ; issue #289 réduite aux écrans de connexion du passager.
- **Agent `devops`** : thème Keycloak de l'issue #294 en français seul, sans langue `wo` au royaume ni paramètre `ui_locales`.
- **Agent `backoffice`** : le choix « Wolof » disparaît du champ de langue d'un compte.
- **Agent `backend`** : gabarits de SMS et de notifications en français seul ; rien à retirer aujourd'hui.
- **Agent `product-owner`** : critères d'acceptation de `docs/backlog/lot-1.md` qui citent le wolof, `docs/codex/missions.md`, dossier de conception (lignes « Notifications » et « Langues »), planning.
- **Règles communes** : `CLAUDE.md`, `AGENTS.md`, le modèle de pull request et les fiches des agents `design`, `mobile` et `product-owner` disent « `fr` seul ».
- **Risque accepté** : des passagers et des chauffeurs sont peu à l'aise avec le français écrit. Les parades déjà prévues restent : pictogrammes doublés d'un libellé, parcours courts, repères locaux.
