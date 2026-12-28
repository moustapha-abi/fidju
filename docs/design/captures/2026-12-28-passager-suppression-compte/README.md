# Suppression du compte passager, app passager (L1-ACC-03, #808)

Maquettes (prototype, parcours 10, proposition 72 du README de design), 360 × 800 dp, densité 2, police Outfit, données fictives. Script : `docs/design/apercus/capturer-suppression-compte.js`. Ce ne sont pas des captures de l’app livrée.

| Fichier | État |
| --- | --- |
| `01-compte-*.png` | Onglet « Compte » |
| `02-confirmation-*.png` | Confirmation |
| `03-envoi-en-cours-*.png` | Envoi en cours, boutons inactifs |
| `04-sans-reseau-*.png` | Sans réseau : refus (décision 111 A) |
| `05-erreur-serveur-*.png` | Erreur du serveur au premier envoi : compte actif, réessayer |
| `06-reponse-non-recue-*.png` | Réponse non reçue : non confirmée, renvoi |
| `06-reponse-non-recue-puis-erreur-*.png` | Renvoi après une réponse non reçue, puis erreur du serveur : toujours non confirmée |
| `07-refus-course-en-cours-*.png` | Refus, course en cours (décision 110 C) |
| `08-refus-course-non-payee-*.png` | Refus, course encore à payer (décision 110 C : tant qu'elle est dans « Courses non payées » et non levée) |
| `09-compte-supprime-*.png` | Résultat « Compte supprimé » |
| `10-retour-connexion-*.png` | Retour à la connexion |

Suffixes : `-100`, `-130`, `-200` (taille de texte, simulée) ; `-bas` : même écran défilé jusqu’en bas.

## Réponse non reçue : règle d'affichage

Après un envoi resté sans réponse, l'écran n'affirme plus que le compte reste actif, et le second bouton reste « Retour à mon compte », pendant le renvoi compris. Seule une réponse du serveur lève le doute : acceptation, ou refus pour une course en cours ou encore à payer. Une erreur du serveur (`p.sup.erreurDoute`), une coupure du réseau (`p.sup.incertainHl`) ou un aller-retour par « Compte » ne le lèvent pas.

## Libellés (fichier de traduction `fr`)

`{duree}` et `{delai}` sont des paramètres servis, jamais écrits en dur ; les textes entre crochets sont des emplacements provisoires, à ne pas reprendre dans l’app. `&nbsp;` : espace insécable U+00A0. Dans le fichier ARB, les clés suivent la convention de l’app (par exemple `accountDeleteTitle`).

| Clé proposée | Texte |
| --- | --- |
| `p.sup.compte.titre` | Compte |
| `p.sup.compte.numero` | Votre numéro |
| `p.sup.compte.supprimer` | Supprimer mon compte |
| `p.sup.titre` | Supprimer mon compte&nbsp;? |
| `p.sup.supprime` | Ce qui est supprimé |
| `p.sup.supprimeNumero` | Votre numéro de téléphone |
| `p.sup.supprimeNom` | Votre nom |
| `p.sup.supprimeCourses` | Le lien entre vous et vos courses |
| `p.sup.garde` | Ce qui est gardé |
| `p.sup.gardeRecus` | Les reçus et les paiements, sans votre nom ni votre numéro, pendant {duree}. |
| `p.sup.delai` | Compte fermé tout de suite. Données effacées sous {delai}. |
| `p.sup.definitif` | C’est définitif. |
| `p.sup.aFixerDuree` | [durée légale à fixer] |
| `p.sup.aFixerDelai` | [délai à fixer] |
| `p.sup.confirmer` | Supprimer définitivement |
| `p.sup.annuler` | Annuler |
| `p.sup.envoi` | Suppression en cours… |
| `p.sup.horsLigne` | Pas de réseau&nbsp;: la suppression n’est pas possible. Votre compte reste actif. |
| `p.sup.erreur` | La suppression n’a pas abouti. Votre compte reste actif. |
| `p.sup.erreurDoute` | Erreur du serveur&nbsp;: la suppression n’est pas confirmée. Votre compte est peut-être déjà fermé. Réessayez. |
| `p.sup.incertain` | Pas de réponse&nbsp;: la suppression n’est pas confirmée. Touchez «&nbsp;Réessayer la suppression&nbsp;». |
| `p.sup.incertainHl` | Pas de réseau&nbsp;: la suppression n’est pas confirmée. Réessayez au retour du réseau. |
| `p.sup.reessayer` | Réessayer la suppression |
| `p.sup.retourCompte` | Retour à mon compte |
| `p.sup.course.titre` | Vous avez une course en cours |
| `p.sup.course.texte` | Vous pourrez supprimer votre compte quand cette course sera terminée et payée. |
| `p.sup.course.voir` | Voir ma course |
| `p.sup.impaye.titre` | Une course reste à payer |
| `p.sup.impaye.texte` | La suppression est refusée tant que FIDJU vous demande de payer cette course. Après le paiement, revenez supprimer votre compte. |
| `p.sup.impaye.voir` | Payer ma course |
| `p.sup.reste` | Votre compte reste actif. |
| `p.sup.cnx.titre` | Votre numéro |
| `p.sup.cnx.texte` | Nous vous envoyons un code par SMS pour vous connecter. Le SMS arrive de «&nbsp;Fidju&nbsp;». |
| `p.sup.cnx.numero` | Numéro de téléphone |
| `p.sup.cnx.code` | Recevoir le code |
| `p.sup.fait.titre` | Compte supprimé |
| `p.sup.fait.texte` | Votre compte est fermé. Vos données seront effacées sous {delai}. |
| `p.sup.fait.garde` | Les reçus et les paiements sont gardés sans votre nom ni votre numéro. |
| `p.sup.fait.connexion` | Revenir à la connexion |
