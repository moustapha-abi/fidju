# 0028 — Maquettes de référence modifiables par l'agent design sur demande

- Statut : acceptée
- Date : 26 octobre 2026
- Décideur : Moustapha, product owner (réponse écrite au point du 26 octobre 2026, décision 8, issue #43)

## Contexte

`docs/conception/maquettes.md` décrit les maquettes de référence. Le fichier appartient au dossier `docs/`, tenu par les agents `product-owner` et `architecte`. La fiche de l'agent `design` le citait comme lieu de travail sans préciser à quelle condition.

Options présentées : (A) l'agent `design` peut le modifier, sur une issue qui le demande explicitement ; (B) le fichier reste au `product-owner`, qui reporte les propositions de l'agent `design`.

## Décision

- **Option A.** L'agent `design` peut modifier `docs/conception/maquettes.md`, uniquement sur une issue qui le demande explicitement.

## Conséquences

- La fiche `.claude/agents/design.md` est à préciser en conséquence (point 1 de #43).
- La règle de `CLAUDE.md` sur le dossier d'un autre agent s'applique telle quelle.
- Les maquettes de référence restent validées par le product owner titulaire.
