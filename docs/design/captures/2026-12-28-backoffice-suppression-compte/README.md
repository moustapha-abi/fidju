# Demandes de suppression reçues hors de l’app, back-office (L1-ACC-03, #808)

Maquettes (prototype, parcours 11, proposition 72), 1280 × 800, densité 2, données fictives. Script : `docs/design/apercus/capturer-suppression-compte.js`. Ce ne sont pas des captures du back-office Angular. Le menu latéral est celui du prototype ; le menu réel dépend du rôle.

## Libellés (`fr.json`)

`{delai}`, `{procedure}` et `{date}` sont des paramètres ; `&nbsp;` : espace insécable U+00A0. Le refus de rôle réutilise le titre « Accès refusé ».

| Clé proposée | Texte |
| --- | --- |
| `bo.sup.page` | Support |
| `bo.sup.sousTitre` | Demandes de suppression de compte |
| `bo.sup.nouvelle` | Nouvelle demande reçue par courriel |
| `bo.sup.numero` | Numéro de téléphone du compte |
| `bo.sup.rechercher` | Rechercher |
| `bo.sup.consigne` | Vérifiez que la demande vient du titulaire avant de lancer la suppression. Procédure&nbsp;: {procedure}. Répondez par courriel sous {delai}. |
| `bo.sup.aFixerProcedure` | [procédure à fixer] |
| `bo.sup.numeroInvalide` | Saisissez un numéro sénégalais à 9&nbsp;chiffres. |
| `bo.sup.aucun` | Aucun compte passager pour ce numéro. |
| `bo.sup.trouve` | Compte passager trouvé |
| `bo.sup.creeLe` | Créé le {date} |
| `bo.sup.ouvrir` | Supprimer ce compte |
| `bo.sup.volet.titre` | Supprimer ce compte passager |
| `bo.sup.volet.effet` | Le compte est désactivé tout de suite, puis les données sont effacées sous {delai}. C’est définitif. |
| `bo.sup.canal` | Canal |
| `bo.sup.canal.courriel` | Courriel |
| `bo.sup.canal.app` | Application |
| `bo.sup.reference` | Référence de la demande |
| `bo.sup.referenceAide` | Une référence seulement&nbsp;: ne copiez ni le courriel, ni l’adresse, ni le nom. |
| `bo.sup.titulaire` | J’ai vérifié que la demande vient du titulaire du compte. |
| `bo.sup.confirmer` | Supprimer définitivement |
| `bo.sup.annuler` | Ne pas supprimer |
| `bo.sup.pret` | Indiquez la référence et cochez la vérification pour continuer. |
| `bo.sup.lancee` | Suppression lancée&nbsp;: le compte est désactivé. Répondez au demandeur par courriel sous {delai}. |
| `bo.sup.courseActive` | Ce passager a une course en cours. La suppression n’est pas lancée. Réessayez après la fin ou l’annulation de la course. |
| `bo.sup.courseImpayee` | Ce passager a une course dans «&nbsp;Courses non payées&nbsp;», blocage non levé. La suppression n’est pas lancée. Réessayez après le paiement, la levée du blocage par un opérateur ou un administrateur, ou la sortie de la course de la liste. |
| `bo.sup.erreur` | La suppression n’a pas été lancée. Le compte reste actif. Réessayez. |
| `bo.sup.incertain` | La réponse n’est pas arrivée&nbsp;: la suppression n’est pas confirmée. Un nouvel essai ne l’enregistre pas deux fois. |
| `bo.sup.reessayer` | Réessayer |
| `bo.sup.liste` | Suivi des demandes |
| `bo.sup.listeAide` | Demandes reçues hors de l’application, et effacements en échec ou en retard. Le courriel n’est jamais copié ici. |
| `bo.sup.col.recue` | Enregistrée le |
| `bo.sup.col.canal` | Canal |
| `bo.sup.col.reference` | Référence |
| `bo.sup.col.numero` | Numéro |
| `bo.sup.col.etat` | État |
| `bo.sup.col.desactive` | Compte désactivé le |
| `bo.sup.col.efface` | Données effacées le |
| `bo.sup.etat.recue` | Reçue |
| `bo.sup.etat.desactive` | Compte désactivé |
| `bo.sup.etat.efface` | Données effacées |
| `bo.sup.etat.echec` | Échec de l’effacement |
| `bo.sup.repris` | Repris automatiquement |
| `bo.sup.retard` | Délai dépassé |
| `bo.sup.numeroEfface` | Effacé |
| `bo.sup.vide` | Aucune demande enregistrée. |
| `bo.sup.listeErreur` | La liste n’a pas pu être lue. |
| `bo.sup.refus` | Seuls le support client et l’administrateur traitent les demandes de suppression. Rien n’a été enregistré. |
