# Backlog

Un fichier par lot. Chaque story suit ce format :

```
### <ID> — <titre court>

- Module : <module>
- Agents : <agent principal>, <agents associés>
- Priorité : P0 (bloquant pour la sortie du lot) | P1 | P2
- Validation humaine : oui | non

En tant que <acteur>, je veux <action> afin de <bénéfice>.

Critères d'acceptation
- Étant donné …, quand …, alors …

Questions ouvertes
- …
```

Identifiants : `L0-xx` pour le lot 0, `L1-<MODULE>-xx` pour le lot 1. Une story devient une issue GitHub quand elle est prête (critères complets, questions ouvertes levées ou explicitement reportées).
