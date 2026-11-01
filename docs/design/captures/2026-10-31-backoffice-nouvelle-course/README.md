# Captures de l'écran « Nouvelle course » du back-office

Story L1-RID-02, partie 3 (issue #117), branche `lot1/backoffice-nouvelle-course`. Captures à 1280 × 800, largeur minimale du back-office. Les captures 01, 02, 03 et 05 sont recadrées sur le volet de 460 px, sur toute sa hauteur ; la 06 montre la page entière.

| Fichier | État | Commit capturé |
| --- | --- | --- |
| `01-volet-vide-haut-1280x800.png` | Volet ouvert, vide, focus sur le numéro : introduction avec la phrase sur les SMS, aide du nom, aide du repère | 7965637 |
| `02-volet-rempli-haut-1280x800.png` | Volet rempli : numéro, prénom, repères de départ et de destination, lieux placés | 7965637 |
| `03-volet-rempli-bas-tarif-et-boutons-1280x800.png` | Juste après un clic sur « Afficher le tarif », sans défilement à la main : encart du prix et boutons ramenés dans la vue, focus resté sur « Créer la course » | 7965637 |
| `04-erreur-hors-zone-bas-1280x800.png` | Tarif refusé, lieu hors de la zone de service (bas du volet) | 7bda6d7, textes inchangés depuis |
| `05-erreurs-de-saisie-1280x800.png` | « Afficher le tarif » sans saisie : erreurs sous les champs, focus sur le numéro | 7965637 |
| `06-course-creee-liste-1280x800.png` | Course créée : message de la page et ligne « Opérateur » en tête du tableau, avec nom, numéro et « 500 FCFA » entier, sans défilement horizontal | 7965637 |

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`, nom « Opératrice Démo ») à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chrome) : liste des courses, estimation du tarif (500 FCFA, ADR 0007) et création de la course répondent avec des données fictives. Horloge fixée au 31 octobre 2026, 10 h 33, heure de Dakar.
- Données fictives : client « Awa Démo », numéro +221 77 000 00 00, repères suffixés « (démo) », plaques `DEMO-ZG-01` et `DEMO-ZG-02`.
- Fond de carte : les tuiles de Ziguinchor ne sont pas servies sur le poste de capture. La carte s'affiche sans les rues et l'écran montre son vrai message « Le fond de carte de Ziguinchor n'a pas pu être chargé » (capture 03). Ce n'est pas l'aspect définitif de la carte ; les lieux D et A y sont placés par des clics.
- Aucune erreur ni aucun avertissement dans la console du navigateur pendant le parcours.
