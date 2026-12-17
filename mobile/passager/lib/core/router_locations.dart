import 'package:go_router/go_router.dart';

/// Chemins des écrans ouverts, du plus bas au plus haut de la pile : les écrans
/// ouverts par `push` (prix, suivi, connexion) viennent en dernier. Vide tant que le
/// routeur n'a pas encore de configuration (l'app attend la lecture de la session
/// avant de monter le routeur).
///
/// Seul le chemin est rendu : jamais de paramètre ni de donnée personnelle. Pour un
/// écran ouvert par `push`, go_router donne l'adresse complète (avec ses paramètres) :
/// elle est réduite à son chemin.
List<String> openPaths(GoRouter router) => router.routerDelegate.currentConfiguration.matches
    .map<String>((match) => Uri.tryParse(match.matchedLocation)?.path ?? match.matchedLocation)
    .toList();
