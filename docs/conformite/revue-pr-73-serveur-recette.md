# Revue conformité — PR #73 « Serveur de recette OVHcloud, fiche L0-H6 et script de préparation »

Agent `conformite` · 26 octobre 2026 · avis préparatoire, à valider par le product owner ; il ne remplace pas la relecture humaine ni l'accord écrit du product owner titulaire (ADR 0008).

## Périmètre

- PR #73 « feat(infra): serveur de recette OVHcloud, fiche L0-H6 et script de préparation », branche `lot0/infra-serveur-recette`, labels `validation-humaine` et `lot-0`, action L0-H6 (issue #15).
- Revu au commit de tête `0d88441`, sur la base `4382bba` (`git diff origin/main...origin/lot0/infra-serveur-recette`). Le commit `0d88441` (compte nominatif obligatoire pour `--verifier`) est arrivé pendant la revue : il est pris en compte.
- Fichiers : `infra/scripts/preparer-serveur.sh`, `infra/README.md` (section « Serveur de recette »), `docs/backlog/actions/L0-H6-serveur-ovh.md`.
- Référentiels : règles communes de l'équipe (fichier racine du dépôt), consignes de Codex (`AGENTS.md`), ADR 0004, 0008 et 0017, dossier de conception (sections 8 et 10), `registre-traitements.md` (§1, §3, §4, T9, T10, T11), `dossier-cdp.md` (§3, §4, M8), revue `revue-pr-48-environnement-dev.md`, issue #53, fils de revue Codex de la PR, OWASP Top 10 (2021, A05 et A07).
- Hors périmètre : l'état réel du serveur (aucun accès ; seul le compte rendu du 25 octobre dans la PR est disponible), la pile de recette elle-même (PR #75, revue séparée `revue-pr-75-deploiement-recette.md`).
- Aucune donnée personnelle dans la PR : ni adresse IP, ni secret, ni clé. Le seul élément nominatif est le modèle `prenom@fidju-recette` du commentaire de clé.

## Suivi des fils et des preuves

| Élément | État au commit `0d88441` |
| --- | --- |
| Codex P1 « restriction aux réseaux bridge personnalisés » (fil 4372472014) | Corrigé dans `bf11482`, réponse dans le fil. Le correctif est vérifié à la lecture : `default-network-opts` ajouté, configuration validée par `dockerd --validate`, contrôle effectif par un réseau temporaire. Conforme. |
| Codex P1 « soumettre le durcissement SSH à la validation humaine » (fil 4374937686) | **Sans réponse.** Le label est posé, mais la grille de la PR coche toujours `validation-humaine` et l'avis `conformite` comme « sans objet : infrastructure, sans données ». La PR change l'authentification du serveur (méthodes SSH, connexion root, droits sudo) : elle relève bien de la validation humaine. |
| Codex P2 « compte nominatif dans le mode de vérification » (fil 4375532545) | Corrigé dans `0d88441` à la lecture (paramètre obligatoire, compte présent, actif, sudo effectif, clé valide). **Réponse dans le fil et nouvelle revue Codex sur `0d88441` encore à faire.** |
| CI sur `0d88441` | Verte (« Pile de développement »), constatée en fin de revue. |
| Preuve d'exécution sur le serveur | Le compte rendu « 17 points sur 17 » du 25 octobre (22 h 23, heure de Paris) précède `bf11482` (23 h 06) et `0d88441`. La configuration Docker effective du serveur et le nouveau contrôle du compte ne sont donc pas prouvés. |

## Constats

### Réserves à lever avant la mise en ligne de la recette (PR #75)

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C29 | `step_admin_user`, README « Compte `ubuntu` » ; `verify` (liste des autres membres de `sudo`, qui exclut `ubuntu`) | **Le compte `ubuntu` reste un accès d'administration non nominatif.** Le script reprend la clé de `ubuntu` pour le compte nominatif : la même clé ouvre alors deux comptes. Or `ubuntu` garde sa clé et le groupe `sudo`, et probablement un sudo sans mot de passe posé par cloud-init (`/etc/sudoers.d/90-cloud-init-users`, à constater sur l'image). Les actions faites par `ubuntu` ne sont attribuables à personne. L'accès de secours existe déjà : la console KVM de l'espace client OVHcloud (fiche §4). Le contrôle `--verifier` écarte `ubuntu` de la liste qu'il affiche, si bien que ce compte ouvert ne se voit nulle part. Correction : fermer `ubuntu` (`usermod --expiredate 1 ubuntu`) dès que chaque administrateur a vérifié son accès nominatif, et le faire avant le premier déploiement de la PR #75. `--verifier` doit afficher une `ATTENTION` tant que `ubuntu` peut se connecter. | Règles communes (accès nominatifs) ; registre §3 (ABI : « accès nominatifs, journalisés ») ; OWASP A07 |

### À arbitrer avant la commande du serveur de production

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C30 | `FIDJU_ADMIN_SUDO_NOPASSWD=1` par défaut, `/etc/sudoers.d/90-fidju-<compte>` | **Sudo sans mot de passe : la clé SSH d'un administrateur vaut un accès root.** Le compte n'a pas de mot de passe, donc `NOPASSWD` découle du choix « clé seule ». Ce qui compense aujourd'hui : clé ed25519 protégée par une phrase de passe (fiche §2, non vérifiable côté serveur), compte nominatif, root verrouillé, mot de passe refusé en SSH, fail2ban, commandes sudo inscrites au journal système. **Acceptable en recette** : il n'y a que des données fictives, et le compte `deploy` de la PR #75, membre du groupe docker, vaut déjà root. **En production**, choix à faire avant la commande. Option A : `FIDJU_ADMIN_SUDO_NOPASSWD=0`, avec un mot de passe sudo propre à chaque administrateur, rangé dans un gestionnaire de mots de passe. Option B : clés SSH matérielles FIDO2 (`ed25519-sk`), qui exigent la présence physique de la clé. Recommandation : A au minimum, B si l'équipe a des clés de sécurité. | Dossier §8 (accès) ; OWASP A07 |
| C32 | `step_unattended_upgrades`, `step_docker` (dépôt Docker hors des origines automatiques, `Automatic-Reboot` à `false`) | **Correctifs de Docker et du noyau appliqués seulement à la main.** `containerd.io` (qui contient `runc`) et `docker-ce` viennent du dépôt Docker, absent des mises à jour automatiques. Les failles d'évasion de conteneur de `runc` ne seraient donc corrigées que par un geste. Le redémarrage automatique est coupé : un noyau corrigé reste inactif jusqu'au redémarrage manuel. Choix motivé (mise à jour de Docker volontaire), mais il demande une procédure. À décider : soit l'origine Docker dans les mises à jour automatiques en recette, soit une vérification mensuelle tracée dans le point quotidien. Politique de redémarrage : en recette, `FIDJU_AUTO_REBOOT=true` à 04:00 UTC est acceptable ; en production, une fenêtre fixée par le product owner. | Dossier §8 ; OWASP A06 |

### À reporter (stories supervision et sauvegardes, registre)

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C31 | Journal système (journald, `/var/log/auth.log`), journaux Docker (`json-file`, 10 Mo × 5) | **Journaux sans durée bornée.** Les journaux SSH, sudo et fail2ban contiennent les adresses IP et les comptes des administrateurs, puis celles des exécuteurs GitHub (PR #75) : ce sont des données personnelles (T9). journald est persistant et borné en taille seulement. La rotation d'`auth.log` dure quatre semaines par défaut (à vérifier). Les journaux des conteneurs sont bornés en taille et non en durée : sur une recette peu fréquentée, 50 Mo peuvent couvrir des mois. Proposition alignée sur T9 (30 jours) : `MaxRetentionSec=30day` dans `/etc/systemd/journald.conf.d/`, ajouté à ce script ou à la story supervision ; durée des journaux des conteneurs fixée par Loki ensuite. Les sauvegardes de l'instance (R32) prolongent chaque journal de sept copies au plus. | Registre T9 (durée « à décider ») ; règles communes (journaux) |

### Remarques

| # | Emplacement | Constat |
| --- | --- | --- |
| R28 | `verify` | Le contrôle porte sur la configuration de Docker, pas sur les ports qui écoutent réellement. À ajouter : `ss -tlnH` (tout socket hors `127.0.0.1` et `::1` doit être 22, ou 80 et 443 une fois le frontal en place). Après la mise en ligne de la PR #75, faire aussi un balayage depuis un poste extérieur (`nmap -Pn -p- <adresse>`) et reporter le résultat dans la PR, sans l'adresse. Le balayage couvre IPv6 : `host_binding_ipv4` ne concerne que IPv4, et une instance Public Cloud peut recevoir une adresse IPv6 (ufw la filtre, à constater). |
| R29 | `/etc/ssh/sshd_config.d/00-fidju.conf` | Aucune liste des comptes autorisés en SSH. Un `AllowGroups` (groupe dédié qui contient les comptes nominatifs et `deploy`) fermerait SSH à tout compte créé par un paquet ou par erreur, et rendrait sans effet un `ubuntu` oublié (C29). Garder `AllowTcpForwarding` pour les administrateurs (tunnel de la console Keycloak, PR #75). |
| R30 | `step_admin_user` (contrôle des clés par `ssh-keygen -l`) | Le type et la taille des clés ne sont pas contrôlés : une clé RSA de 2048 bits passerait. Proposer de n'accepter que `ssh-ed25519`, `sk-ssh-ed25519@openssh.com`, `sk-ecdsa-sha2-nistp256@openssh.com`, ou RSA de 3072 bits au moins, comme le fait déjà `preparer-deploiement.sh` (ed25519 seul). |
| R31 | Ensemble de la PR | Points vérifiés conformes : connexion root refusée et mot de passe root verrouillé ; mot de passe et saisie interactive refusés, `AuthenticationMethods publickey`, `MaxAuthTries 3`, `LoginGraceTime 30`, `X11Forwarding no` ; garde-fou qui exige une clé valide avant de couper le mot de passe ; `sshd -t` puis retour arrière en cas d'erreur ; fichier lu en premier, devant `50-cloud-init.conf` ; clé privée refusée si on la fournit par erreur ; empreinte de la clé du dépôt Docker vérifiée, téléchargement en HTTPS (TLS 1.2 au moins) ; ports Docker sur `127.0.0.1` par défaut, sur le bridge par défaut comme sur les réseaux créés ensuite, configuration validée avant redémarrage, contrôle effectif par réseau temporaire ; ufw en refus par défaut, 22, 80 et 443 seulement, règles en trop signalées ; fail2ban ; correctifs de sécurité automatiques ; fuseau UTC (convention des dates) ; `--verifier` qui exige le compte nominatif et contrôle compte actif, sudo effectif et clé (depuis `0d88441`). Fiche : aucune adresse, aucun secret ; clé privée jamais transmise, empreinte comparée par téléphone ; transmission de l'adresse hors dépôt ; double authentification du compte client OVHcloud ; console KVM en secours. |
| R32 | Fiche, « Serveur de recette en service » : sauvegarde automatisée, 7 copies | Les copies portent sur le disque entier : système, journaux et, après la PR #75, secrets de `/opt/fidju/secrets` et base de recette. Elles ne sont pas chiffrées par nous et sont accessibles à tout compte qui a la main sur le projet Public Cloud (double authentification exigée par la fiche). À relever dans l'espace client : fréquence (quotidienne ?) et **région de stockage des copies** (Gravelines ou autre région, à vérifier), à reporter au registre (T10). Une donnée supprimée en recette reste sept copies au plus dans ces sauvegardes. |
| R33 | Fiche §8, point 2 : titulaire du compte OVHcloud de production | Recommandation de la conformité, à faire valider par un juriste : compte de production au nom du responsable de traitement, Kanuuren SUARL, comme les stores et le paiement (ADR 0017). Kanuuren SUARL accepte alors l'accord de traitement des données d'OVHcloud, et ABI administre par délégation. Si le titulaire est ABI, OVHcloud devient sous-traitant d'ABI, donc sous-traitant ultérieur du responsable de traitement : il faut alors l'autorisation écrite de celui-ci dans le contrat de sous-traitance entre ABI et l'exploitant (registre §1, à établir). La recette, au nom d'ABI, ne contient aucune donnée de passager ni de chauffeur. |
| R34 | Fiche §8, point 4 : chiffrement des disques en production | Le dossier de conception (§8) et le projet de dossier CDP annoncent un « chiffrement en transit et au repos ». Cette formule ne doit pas figurer dans la déclaration tant que le chiffrement au repos de la production n'est ni choisi ni en place. Arbitrage à faire avant la commande de production, avec l'architecte. Deux options : volume chiffré (LUKS) déverrouillé à la main à chaque redémarrage, ou offre de volume chiffré d'OVHcloud si elle existe pour la gamme retenue (à vérifier). |

## Points à reporter au registre et au dossier CDP

Mises à jour à faire par la conformité dans une PR distincte, après la fusion. Elles restent conditionnelles là où la production n'est pas commandée.

| Document | Rubrique | Contenu à porter |
| --- | --- | --- |
| Registre §1 | Lieu d'hébergement | Recette : OVHcloud Public Cloud, instance d2-8, Gravelines (région GRA11, Hauts-de-France, France), en service depuis le 25 octobre 2026. Production : Gravelines prévu, à confirmer à la commande. Remplace « de préférence Marseille ». |
| Registre §3 | Ligne OVHcloud | Localisation France (Gravelines) ; copie de sauvegarde de production prévue à Strasbourg (SBG, France), chiffrée par pgBackRest (proposition de la fiche §5, à confirmer) ; titulaire du compte de recette : ABI ; titulaire de production à trancher (R33) ; accord de traitement des données à récupérer. |
| Registre §4 | Transferts | Pays de destination : France seulement, la copie de sauvegarde restant en France. Le régime du transfert vers un pays tiers reste à vérifier. |
| Registre T9 | Journaux | Ajouter les journaux système du serveur (SSH, sudo, fail2ban) : comptes et adresses IP des administrateurs et des exécuteurs GitHub. Durée effective aujourd'hui : bornée en taille seulement (C31). |
| Registre T10 | Sauvegardes | Recette : sauvegarde automatisée de l'instance, 7 copies en rotation, lieu de stockage à relever (R32), données fictives et comptes de l'équipe. Production : pgBackRest vers Object Storage à Strasbourg, chiffré, 30 jours proposés ; sauvegarde automatisée de l'instance en complément, à étudier. |
| Registre T11 | Personnel | Ajouter les comptes d'administration du serveur (nominatifs, personnel d'ABI) et leurs clés publiques. |
| Dossier CDP §4 et M8 | Transferts, mesures de sécurité | « Région OVHcloud (#15) » : Gravelines, France, pour la recette ; production à confirmer. Description du dossier C : « [pays et région] » devient « France, Gravelines ». « Lieu de la copie de sauvegarde » : Strasbourg, France, à confirmer. « Chiffrement au repos » : formulation selon l'arbitrage R34. |
| Dossier de conception §10 | Hébergement | « de préférence Marseille » à mettre à jour (agent `architecte`). Une ADR qui consigne Gravelines et la région de sauvegarde est recommandée, puisque la déclaration à la CDP citera ce lieu (décision du product owner). |

## Questions à arbitrer par le product owner

1. **Sudo en production (C30)** : option A (mot de passe sudo par administrateur) ou option B (clés matérielles FIDO2). Recommandation : A au minimum.
2. **Titulaire du compte OVHcloud de production (R33)** : Kanuuren SUARL (recommandé, à faire valider par un juriste) ou ABI.
3. **Chiffrement au repos en production (R34)** : à trancher avant la commande, avec l'architecte.
4. **Mises à jour de Docker et redémarrages (C32)** : automatiques en recette, ou vérification mensuelle tracée.

## Conclusion

Le durcissement est solide et prudent : SSH par clé seule, root refusé, garde-fous contre la fermeture d'accès, pare-feu, fail2ban, correctifs automatiques. Le défaut le plus subtil, la publication des ports Docker hors d'atteinte d'ufw, est traité à la source et contrôlé par une mesure effective. La fiche protège bien les secrets et l'adresse du serveur. Il reste un accès non nominatif (`ubuntu`, C29) à fermer avant la mise en ligne. Le sudo sans mot de passe est acceptable en recette, à revoir pour la production (C30). Les durées des journaux et le lieu des sauvegardes sont encore à fixer et à porter au registre.

## Avis sur la fusion de la PR #73

**`conforme avec réserves`** (avis favorable avec réserves), pour la fusion de ce script et de cette fiche, et pour un serveur de recette sans donnée réelle.

**Conditions à remplir avant la fusion.** Les points 2 et 3 dépendent des corrections en cours. La CI est déjà verte sur `0d88441`, à reconfirmer si un nouveau commit arrive.

1. Corriger la grille de la PR : `validation-humaine` et l'avis `conformite` ne sont pas « sans objet ». Répondre en ce sens dans le fil Codex 4374937686, puis le résoudre.
2. Répondre au fil Codex 4375532545 en citant `0d88441`, puis relancer `@codex review` sur le commit de tête. Aucune remarque P0 ou P1 ne doit rester ouverte.
3. Preuve sur le serveur avec le script du commit de tête : `bf11482` change `daemon.json` et `0d88441` le contrôle du compte, après le compte rendu du 25 octobre. Relancer le script, puis `sudo env FIDJU_ADMIN_USER=<compte> bash preparer-serveur.sh --verifier`, pour chaque administrateur. Coller la sortie dans la PR, sans adresse IP.
4. Accord écrit du product owner titulaire (ADR 0008).

**Réserve à lever avant le premier déploiement de la PR #75** : C29 (compte `ubuntu` fermé, et signalé par `--verifier`).

**À reporter** : C30, C32, R33 et R34 avant la commande de production ; C31 avec la story supervision ; R28 à R30 recommandés, dans cette PR si l'agent `devops` le juge simple ; mises à jour du registre et du dossier CDP ci-dessus.
