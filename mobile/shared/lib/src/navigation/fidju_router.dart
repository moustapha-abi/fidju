import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show ProviderListenable;
import 'package:go_router/go_router.dart';

import 'route_guard.dart';

/// Écoute des providers qui relance l'évaluation des gardes à chaque changement.
class _ProviderRefresh extends ChangeNotifier {
  _ProviderRefresh(Ref ref, List<ProviderListenable<Object?>> providers) {
    for (final ProviderListenable<Object?> provider in providers) {
      ref.listen<Object?>(provider, (Object? previous, Object? next) => notifyListeners());
    }
  }
}

/// Fabrique du routeur commun aux deux apps (ADR 0055, décision 1).
///
/// - [routes] : les routes déclarées par l'app. Seules ces adresses existent ;
///   toute autre adresse, y compris un lien reçu de l'extérieur, ramène à
///   [initialLocation].
/// - [guards] : gardes évaluées dans l'ordre à chaque navigation ; la première
///   qui renvoie une adresse l'emporte. Aucune garde métier n'est définie ici.
/// - [refreshOn] : providers dont un changement relance les gardes (par
///   exemple l'état de la session).
/// - [acceptPlatformLinks] : faux par défaut. Faux, l'adresse de démarrage
///   donnée par le système (lien profond) est ignorée et l'app démarre sur
///   [initialLocation] ; l'app chauffeur reste à faux. L'app passager le passe
///   à vrai seulement quand elle déclare des liens, qui passent alors par les
///   mêmes [guards].
///
/// À appeler dans le corps d'un provider : le routeur et ses écouteurs sont
/// libérés avec lui.
GoRouter createFidjuRouter(
  Ref ref, {
  required List<RouteBase> routes,
  List<RouteGuard> guards = const <RouteGuard>[],
  List<ProviderListenable<Object?>> refreshOn = const <ProviderListenable<Object?>>[],
  String initialLocation = '/',
  bool acceptPlatformLinks = false,
  GlobalKey<NavigatorState>? navigatorKey,
}) {
  final _ProviderRefresh refresh = _ProviderRefresh(ref, refreshOn);
  final GoRouter router = GoRouter(
    routes: routes,
    initialLocation: initialLocation,
    overridePlatformDefaultLocation: !acceptPlatformLinks,
    navigatorKey: navigatorKey,
    refreshListenable: refresh,
    redirect: (BuildContext context, GoRouterState state) {
      for (final RouteGuard guard in guards) {
        final String? target = guard(ref, state);
        if (target != null && target != state.uri.toString()) return target;
      }
      return null;
    },
    onException: (BuildContext context, GoRouterState state, GoRouter router) =>
        router.go(initialLocation),
  );
  ref.onDispose(() {
    router.dispose();
    refresh.dispose();
  });
  return router;
}
