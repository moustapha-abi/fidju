# 0059 — Connexion du chauffeur : bouton « Afficher » gardé, rappel hors service complet

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 12 novembre 2026, 15 h 15 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « A1, B1 », en réponse aux deux choix de l'avis de conformité sur la PR #305 (commit 4c1837f) :
  - A. Bouton « Afficher » le mot de passe : A1, le garder, avec retour automatique au masquage (recommandé) ; A2, le retirer ;
  - B. Rappel « Hors service » de l'écran de connexion : B1, le texte complet annoncé par la note d'information des chauffeurs (recommandé) ; B2, le texte court, la conformité alignant alors la note et le registre.
- Complète : ADR 0055 (décision 3, écran de connexion), ADR 0011 (collecte hors service), ADR 0058 (vocabulaire « téléphone »).
- Numérotation : 0059 était libre sur `main` et sur les branches distantes le 12 novembre 2026.
- Issue : #313.

## Décision

1. **Le bouton « Afficher » du mot de passe est gardé**, aux conditions de l'avis de conformité :
   - mot de passe masqué par défaut à chaque chargement de la page ;
   - retour automatique au masquage après 5 secondes au plus, à la sortie du champ et à l'envoi ;
   - bascule faite par la page de Keycloak elle-même, sans intervention de l'app (ADR 0055, règle 4 a) ;
   - écran protégé contre les captures (`FLAG_SECURE`, ADR 0055) ;
   - bouton désactivé dans l'état « trop d'essais ».
2. **Le rappel « Hors service » de l'écran de connexion reprend le texte de la note d'information des chauffeurs**, avec le mot « téléphone » (ADR 0058) : « Hors service, pendant les heures d'ouverture, le téléphone envoie sa position de temps en temps pour repérer un déplacement du tricycle. Seul le gestionnaire de flotte est averti, en cas de déplacement. En dehors des heures d'ouverture, rien n'est envoyé. »

## Conséquences

- **Agent `design`** : PR #305 mise à jour. Le bouton « Se connecter » reste visible sans défiler à 360 × 800 dp ; si le texte complet ne tient pas, l'agent le rapporte au titulaire avec une capture, sans couper le texte.
- **Agent `devops`** : le thème Keycloak de l'issue #294 porte la bascule « Afficher » et son retour automatique au masquage.
- **Agent `mobile` et mission 9** : l'app ne lit ni ne modifie le champ du mot de passe ; le rappel est un texte natif de `app_fr.arb`.
- **Agent `conformite`** : dans la note d'information des chauffeurs et le registre des traitements, le texte annoncé pour cet écran dit « le téléphone » à la place de « la tablette » (issue #240).
