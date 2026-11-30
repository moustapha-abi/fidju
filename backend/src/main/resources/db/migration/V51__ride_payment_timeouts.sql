-- L1-PAY-02 (issue #268, partie 5) : marqueur d'émission du message PAYMENT_TIMEOUT (docs/api/websocket.md, sections
-- 3.2 et 3.4) à l'échéance du paiement mobile d'une course (rides.mobile_payment_deadline_at, V43).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- ride_payment_timeouts (SELECT et INSERT seulement : un marqueur ne se modifie ni ne s'efface) sont posés par le rappel
-- afterMigrate.sql.
--
-- Une ligne par course dont le message PAYMENT_TIMEOUT a été émis : la clé primaire garantit l'émission unique, même
-- après un redémarrage du cœur et avec plusieurs instances (l'insertion qui échoue sur la clé n'émet rien). Le dépassement
-- du délai ne modifie pas la course (ni statut, ni version, ni revision) : le marqueur est donc une table à part et non
-- une colonne de rides. Elle ne porte ni position, ni numéro, ni montant : un identifiant de course et une heure du
-- serveur (UTC).
--
-- Elle suit la course : supprimée avec elle (ON DELETE CASCADE).

CREATE TABLE ride_payment_timeouts (
    ride_id    uuid        NOT NULL,
    emitted_at timestamptz NOT NULL,
    CONSTRAINT ride_payment_timeouts_pk PRIMARY KEY (ride_id),
    CONSTRAINT ride_payment_timeouts_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id) ON DELETE CASCADE
);

-- Recherche des échéances atteintes (tâche planifiée) : courses terminées avec une échéance, par échéance croissante.
CREATE INDEX rides_mobile_payment_due_idx ON rides (mobile_payment_deadline_at, id)
    WHERE status = 'TERMINEE' AND mobile_payment_deadline_at IS NOT NULL;

COMMENT ON TABLE ride_payment_timeouts IS
    'Courses dont le message PAYMENT_TIMEOUT a été émis (une seule fois par course) ; emitted_at : heure du serveur.';
