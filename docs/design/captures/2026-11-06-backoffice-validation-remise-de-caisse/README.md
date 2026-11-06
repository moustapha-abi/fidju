# Captures de la validation d'une remise de caisse

L1-DRV-02 (issue #208), partie 3b : validation d'une remise de caisse depuis son détail, dans la rubrique « Caisse ». Contrat : `validateCashHandover` (gestionnaire de flotte seul), avec `getCashHandover` pour la relecture après un refus. Branche `lot1/backoffice-validation-remise-de-caisse`. Captures dans la mise en page réelle (menu latéral, logo, volet de détail), à 1280 px (largeur minimale du back-office) et 1440 px, en densité 2, Chromium en français (`fr-FR`), fuseau `Africa/Dakar`. Compte gestionnaire de flotte. Le volet est défilé jusqu'au formulaire.

| Fichier | État |
| --- | --- |
| `01-formulaire-vide-*.png` | Remise à valider (1 900 FCFA attendus) : bloc « Valider la remise » avec le champ du montant remis vide ; bouton bloqué tant que le montant n'est pas saisi |
| `02-ecart-sans-commentaire-*.png` | Montant remis 1 800 FCFA : écart « Manque de 100 FCFA » affiché au fil de la saisie, commentaire obligatoire signalé en rouge, bouton bloqué avec la raison écrite dessous |
| `03-confirmation-1280.png` | Confirmation avant l'envoi : montant attendu, montant remis, écart, commentaire, effet de la validation (définitive, enregistrée au nom du gestionnaire) |
| `04-remise-validee-*.png` | Réponse du serveur : message de succès, validation enregistrée (montant remis, écart, validée par, validée le à l'heure de Ziguinchor, commentaire en texte brut) ; la remise a quitté la liste « À valider » derrière le volet |
| `05-erreur-409-deja-validee-1280.png` | Remise déjà validée depuis un autre poste (`409 CASH_HANDOVER_ALREADY_VALIDATED`) : message clair, remise relue et affichée validée avec la validation enregistrée |

## Méthode

- Back-office construit en local avec une session simulée à la place de Keycloak, dans une copie hors du dépôt. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », matricules `CH-DEMO-01` à `CH-DEMO-03`, plaques `DEMO-ZG-01` à `DEMO-ZG-03`, montants, auteurs et commentaire inventés. Le script vérifie qu'aucun numéro de téléphone n'apparaît dans la page.
- Page servie depuis `http://localhost` : la clé `Idempotency-Key` est tirée par `crypto.randomUUID`, disponible seulement dans un contexte sécurisé (HTTPS ou localhost), comme en recette.
