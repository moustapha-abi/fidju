import 'dart:async';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

/// Adresse de l'écran de connexion.
const String loginLocation = '/connexion';

/// Paramètre de l'adresse de connexion qui porte la route d'origine.
const String loginReturnParameter = 'retour';

/// Route vers laquelle revenir après la connexion : un chemin interne de l'app,
/// sans paramètre (aucune donnée personnelle dans les adresses). Toute autre valeur
/// (adresse extérieure, chemin relatif, la connexion elle-même) donne l'accueil.
String safeReturnLocation(String? raw) {
  if (raw == null || raw.isEmpty) return '/';
  final Uri? uri = Uri.tryParse(raw);
  if (uri == null || uri.hasScheme || uri.hasAuthority) return '/';
  final String path = uri.path;
  if (!path.startsWith('/') || path.startsWith('//') || path.contains('\\')) return '/';
  if (path == loginLocation) return '/';
  return path;
}

/// Garde de session à appeler quand le passager touche « Commander »
/// (ADR 0061, point 3 : destination et prix se voient sans compte, la connexion
/// n'est demandée qu'à cet instant).
///
/// Vrai si une session est ouverte. Sinon ouvre l'écran de connexion, qui
/// ramène à [returnTo] une fois connecté, et renvoie faux. Aucune route n'est
/// protégée d'avance : c'est un outil, pas une redirection.
bool requireSession(
  BuildContext context,
  WidgetRef ref, {
  required String returnTo,
  VoidCallback? onLoginClosed,
}) {
  if (ref.read(sessionControllerProvider).value is SessionSignedIn) return true;
  pushLogin(context, returnTo: returnTo, onClosed: onLoginClosed);
  return false;
}

/// Ouvre l'écran de connexion, qui ramène à [returnTo] une fois connecté. Sert
/// aussi quand la session paraît ouverte mais que le cœur a refusé le jeton
/// (`401`) : le passager se reconnecte alors sans passer par [requireSession].
///
/// [onClosed] est appelé quand l'écran est fermé par un retour en arrière (pas quand la
/// connexion réussit et ramène à [returnTo]) : l'appelant vérifie alors la session.
void pushLogin(BuildContext context, {required String returnTo, VoidCallback? onClosed}) {
  final Future<void> closed = context.push<void>(loginLocationFor(returnTo));
  if (onClosed != null) unawaited(closed.then((_) => onClosed()));
}

/// Adresse de l'écran de connexion qui ramène à [returnTo] (validée par
/// [safeReturnLocation]) une fois le passager connecté.
String loginLocationFor(String returnTo) => Uri(
  path: loginLocation,
  queryParameters: <String, String>{loginReturnParameter: safeReturnLocation(returnTo)},
).toString();
