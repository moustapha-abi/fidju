# Codes promotionnels, app passager (L1-PRC-02, #818)

Maquettes (prototype, variantes du parcours 1, proposition 74 du README de design), 360 × 800 dp, densité 2, police Outfit, données fictives. Script : `docs/design/apercus/capturer-codes-promo.js`. Ce ne sont pas des captures de l’app livrée.

| Fichier | État |
| --- | --- |
| `01-ligne-code-*` | Ligne « Ajouter un code promo » |
| `02-visiteur-saisie-*`, `03-visiteur-refus-*` | Visiteur sans compte : saisie, puis invitation à se connecter (choix A) |
| `04-apres-connexion-*` | Après la connexion : réduction et nouveau montant |
| `05-verification-*` | Vérification en cours |
| `06-code-valide-*` | Code valide : prix annoncé, réduction, montant dû |
| `07-non-valable-*` | Inconnu, expiré ou hors période (choix A) |
| `08-epuise-*`, `09-deja-utilise-*` | Épuisé ; déjà utilisé par ce passager |
| `10-sans-reseau-*` | Sans réseau : non vérifié, aucune réduction |
| `11-pas-de-reponse-*` | Pas de réponse du serveur |
| `12-refus-a-la-commande-*` | Code refusé au moment de commander |
| `13-*`, `14-*` | Visiteur, variantes B et C |
| `15-*` à `17-*` | Motifs détaillés, variante B (contrat à faire évoluer) |
| `18-*` | Course gratuite, non tranché |

Suffixes : `-100`, `-130`, `-200` (taille de texte, simulée) ; `-bas` : même écran défilé jusqu’en bas.
