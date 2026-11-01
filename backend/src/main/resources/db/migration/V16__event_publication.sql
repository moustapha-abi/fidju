-- Registre de publications des événements de Spring Modulith (docs/conception/evenements-modules.md, section 1,
-- règles 5 et 11 ; remarque de revue de la pull request #158 sur la bascule en dispatch opérateur).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh (SELECT, INSERT, UPDATE, DELETE) : aucun GRANT
-- ici. Spring Modulith ne crée pas la table lui-même (spring.modulith.events.jdbc.schema-initialization.enabled=false) :
-- le schéma ne change que par Flyway.
--
-- Schéma repris tel quel de Spring Modulith 1.4.13, fichier schema-postgresql.sql du module spring-modulith-events-jdbc
-- (nom de table, colonnes, types et index), dans le schéma fidju (spring.modulith.events.jdbc.schema=fidju). Une montée
-- de version de Spring Modulith qui change ce schéma (la branche 2.0 ajoute des colonnes) demande une nouvelle migration.
--
-- Une ligne par livraison d'un événement à un écouteur transactionnel (@ApplicationModuleListener) : écrite dans la
-- transaction qui publie l'événement, supprimée dès que l'écouteur a terminé (spring.modulith.events.completion-mode=
-- DELETE, règle 11) ; une ligne qui reste est une livraison en échec ou en cours, reprise au redémarrage et
-- périodiquement (backend/README.md, « Registre de publications des événements »). serialized_event contient
-- l'événement en JSON : identifiants, statuts et heures seulement, jamais de donnée personnelle ni de position
-- (règles 5 et 6).

CREATE TABLE IF NOT EXISTS event_publication
(
  id               UUID NOT NULL,
  listener_id      TEXT NOT NULL,
  event_type       TEXT NOT NULL,
  serialized_event TEXT NOT NULL,
  publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
  completion_date  TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (id)
);
-- Complétion d'une livraison retrouvée par événement sérialisé et écouteur.
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON event_publication USING hash(serialized_event);
-- Recherche des livraisons incomplètes (reprise).
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON event_publication (completion_date);

COMMENT ON TABLE event_publication IS
    'Registre de publications de Spring Modulith : livraisons en attente ou en échec, supprimées une fois traitées.';
