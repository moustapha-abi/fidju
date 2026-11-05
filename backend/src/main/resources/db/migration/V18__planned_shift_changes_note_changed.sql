-- L1-DRV-04, partie 3 (issue #147) : journal des créneaux sans le texte de la note (ADR 0038, point 3 ; contrat 3.1.0,
-- createPlannedShift). Le journal n'enregistre jamais le texte de la note : une modification qui change la note y est
-- marquée par l'indicateur « note modifiée ».
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. fidju_app n'a pas UPDATE sur
-- planned_shift_changes (afterMigrate.sql) : seule une migration peut effacer le texte déjà journalisé.

-- Indicateur « note modifiée », calculé pour les lignes existantes avant l'effacement des notes : seule une
-- modification (UPDATED) dont la note après diffère de la note avant le porte. Ajouté sans valeur par défaut, comme
-- les autres colonnes du journal : le cœur le donne à chaque écriture.
ALTER TABLE planned_shift_changes ADD COLUMN note_changed boolean;

UPDATE planned_shift_changes
SET note_changed = (action = 'UPDATED' AND before_state -> 'note' IS DISTINCT FROM after_state -> 'note');

ALTER TABLE planned_shift_changes ALTER COLUMN note_changed SET NOT NULL;

ALTER TABLE planned_shift_changes
    ADD CONSTRAINT planned_shift_changes_note_changed_ck CHECK (NOT note_changed OR action = 'UPDATED');

-- Effacement du texte des notes déjà présent dans les états avant et après.
UPDATE planned_shift_changes
SET before_state = before_state - 'note',
    after_state  = after_state - 'note';

COMMENT ON COLUMN planned_shift_changes.note_changed IS
    'Note modifiée : vrai pour une modification qui change la note. Le texte de la note n''est jamais journalisé.';
COMMENT ON COLUMN planned_shift_changes.before_state IS
    'Créneau avant l''action, sans la note ; absent pour une création.';
COMMENT ON COLUMN planned_shift_changes.after_state IS 'Créneau après l''action, sans la note.';
