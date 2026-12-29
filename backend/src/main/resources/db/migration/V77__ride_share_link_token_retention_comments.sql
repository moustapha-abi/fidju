-- L1-RID-04 (issue #894) : commentaires seuls, aucun changement de schéma ni de données. Complète celui de V72, qui
-- décrit la seule table des liens : le jeton a aussi une copie temporaire dans la réponse mémorisée.
--
-- Migration V77 (V74 à V76 sont réservées par d'autres pull requests) : si V77 est appliquée avant elles, Flyway les
-- refuse sans outOfOrder (à traiter à la fusion).

COMMENT ON TABLE ride_share_links IS
    'Liens de partage du trajet : condensat du jeton, course, création et échéance. Ni jeton, ni numéro du proche. Le jeton et l''url sont aussi en clair dans ride_idempotent_requests jusqu''à l''échéance.';
COMMENT ON COLUMN ride_idempotent_requests.response_body IS
    'Réponse rendue, en JSON. Pour createRideShareLink, jeton et url en clair jusqu''à l''échéance du lien (expiresAt), puis remplacés par une valeur fixe (une passe par minute).';
